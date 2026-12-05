package com.goreecloud.apkinstaller

import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipFile

/** Structural hints only. No nested entry is extracted, opened, or trusted. */
internal enum class ArchiveKind(val label: String) {
    APK("APK candidate"),
    BUNDLETOOL("Bundletool APK set candidate"),
    XAPK("XAPK candidate"),
    APKM("APKM candidate"),
    AAB("Android App Bundle candidate"),
    COLLECTION("ZIP with APK candidates"),
    UNKNOWN("Unrecognized archive")
}

internal data class ArchiveInventory(
    val kind: ArchiveKind,
    val fileCount: Int,
    val apkCandidates: Int,
    val declaredExpandedBytes: Long,
    val markers: List<String>,
    val nativeAbis: List<String>? = null
)

private const val MAX_ENTRIES = 20_000
private const val MAX_DIRECTORY_BYTES = 16L * 1024 * 1024
private const val MAX_EXPANDED_BYTES = 1024L * 1024 * 1024

private fun ByteArray.u16(at: Int): Int =
    (this[at].toInt() and 255) or ((this[at + 1].toInt() and 255) shl 8)
private fun ByteArray.u32(at: Int): Long =
    u16(at).toLong() or (u16(at + 2).toLong() shl 16)

/**
 * Bound the ordinary ZIP central directory before constructing ZipFile.
 * ZIP64, multi-disk, trailing data and noncontiguous directory layouts are not
 * supported by this conservative preview. An APK signing block can precede it.
 */
private fun directoryEntryCount(file: File): Int {
    require(file.length() in 22..MAX_APK_BYTES) { "Archive size is outside inspection limits." }
    RandomAccessFile(file, "r").use { input ->
        val size = input.length()
        val length = minOf(size, 22L + 65535L).toInt()
        val tail = ByteArray(length)
        input.seek(size - length)
        input.readFully(tail)
        for (i in length - 22 downTo 0) {
            if (tail.u32(i) != 0x06054b50L || i + 22 + tail.u16(i + 20) != length) continue
            val count = tail.u16(i + 10)
            val bytes = tail.u32(i + 12)
            val start = tail.u32(i + 16)
            val end = size - length + i
            require(tail.u16(i + 4) == 0 && tail.u16(i + 6) == 0 &&
                tail.u16(i + 8) == count) { "Multi-disk ZIP is unsupported." }
            require(count in 1..MAX_ENTRIES && bytes in 46L..MAX_DIRECTORY_BYTES &&
                start + bytes == end && bytes >= 46L * count) {
                "Unsupported or excessive ZIP directory."
            }
            return count
        }
    }
    throw IllegalArgumentException("ZIP end record is missing or malformed.")
}

internal fun inspectArchive(file: File): ArchiveInventory {
    val expected = directoryEntryCount(file)
    val files = HashSet<String>()
    val paths = HashSet<String>()
    val archiveBytes = file.length()
    var declared = 0L
    var compressed = 0L
    var apks = 0
    val markers = linkedSetOf<String>()
    val native = NativeAbiInventory()
    ZipFile(file).use { zip ->
        require(zip.size() == expected) { "ZIP entry count mismatch." }
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val e = entries.nextElement()
            val name = e.name.removeSuffix("/")
            require(name.isNotBlank() && name.length <= 4096 && name.count { it == '/' } <= 32 &&
                !name.startsWith("/") && !name.contains('\\') && !name.contains(':') &&
                name.none { it.code < 32 || it.code == 127 } &&
                name.split('/').none { it.isEmpty() || it == "." || it == ".." }) {
                "Unsafe archive member."
            }
            require(paths.add(name) && paths.size <= MAX_ENTRIES) { "Duplicate or excessive archive entries." }
            require(e.size in 0..(MAX_EXPANDED_BYTES - declared) &&
                e.compressedSize in 0..(archiveBytes - compressed)) {
                "Archive exceeds declared size limits."
            }
            declared += e.size
            compressed += e.compressedSize
            if (e.isDirectory) {
                require(e.size == 0L) { "Invalid directory entry." }
            } else {
                files.add(name)
                native.observe(name, e.size)
                if (name.endsWith(".apk", ignoreCase = true)) {
                    require(e.size > 0) { "Empty APK candidate." }
                    apks++
                }
                if (name in setOf("AndroidManifest.xml", "toc.pb", "toc.json", "manifest.json",
                        "info.json", "BundleConfig.pb", "base/manifest/AndroidManifest.xml")) {
                    require(e.size > 0) { "Empty package format marker." }
                    markers.add(name)
                }
            }
        }
    }
    require(paths.size == expected) { "ZIP entry count mismatch." }
    // Check ancestors without allocating and retaining every implicit directory.
    for (name in paths) {
        var parent = name.substringBeforeLast('/', "")
        while (parent.isNotEmpty()) {
            require(parent !in files) { "Conflicting archive paths." }
            parent = parent.substringBeforeLast('/', "")
        }
    }
    val rootApk = "AndroidManifest.xml" in markers
    val bundletool = "toc.pb" in markers || "toc.json" in markers
    val xapk = "manifest.json" in markers
    val apkm = "info.json" in markers
    val aab = "BundleConfig.pb" in markers || "base/manifest/AndroidManifest.xml" in markers
    val formats = listOf(rootApk, bundletool, xapk && apks > 0, apkm && apks > 0, aab)
    require(formats.count { it } <= 1) { "Conflicting package format markers." }
    val kind = when {
        rootApk -> ArchiveKind.APK
        bundletool && apks > 0 -> ArchiveKind.BUNDLETOOL
        xapk && apks > 0 -> ArchiveKind.XAPK
        apkm && apks > 0 -> ArchiveKind.APKM
        aab && "BundleConfig.pb" in markers && "base/manifest/AndroidManifest.xml" in markers -> ArchiveKind.AAB
        bundletool || aab -> ArchiveKind.UNKNOWN
        apks > 0 -> ArchiveKind.COLLECTION
        else -> ArchiveKind.UNKNOWN
    }
    return ArchiveInventory(kind, files.size, apks, declared, markers.sorted(),
        if (kind == ArchiveKind.APK) native.snapshot() else null)
}
