package com.goreecloud.apkinstaller

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipFile

/** Private, temporary structural evidence. Never an installation or trust decision. */
internal data class StagedSplitCandidate(val member: String, val file: File, val receipt: CopyReceipt)

internal class StagedSplitSet internal constructor(
    private val directory: File,
    val candidates: List<StagedSplitCandidate>
) : java.io.Closeable {
    override fun close() {
        // Delete only the generated files, never recursively delete an imported path.
        var failed = false
        for (candidate in candidates) {
            if (candidate.file.exists() && !candidate.file.delete()) failed = true
        }
        if (directory.exists() && !directory.delete()) failed = true
        if (failed) throw IOException("Could not remove owned split staging.")
    }
}

/**
 * Analysis-only staging for a caller-owned, immutable private archive and private
 * cache directory. Names from the archive are never used as output paths.
 * The caller must close the result. No manifest identity, signer, targeting,
 * installation eligibility, or process-death recovery is established here.
 */
internal fun stageSplitCandidates(
    archive: File,
    privateCache: File,
    maxCandidates: Int = 256,
    maxTotalBytes: Long = MAX_APK_BYTES,
    maxMemberBytes: Long = MAX_APK_BYTES
): StagedSplitSet {
    require(maxCandidates in 1..256 && maxTotalBytes in 1..MAX_APK_BYTES &&
        maxMemberBytes in 1..MAX_APK_BYTES)
    require(privateCache.isDirectory) { "Private cache is unavailable." }
    val inventory = inspectArchive(archive)
    require(inventory.kind in setOf(ArchiveKind.BUNDLETOOL, ArchiveKind.XAPK,
        ArchiveKind.APKM, ArchiveKind.COLLECTION)) { "Not a split archive candidate." }
    require(inventory.apkCandidates in 1..maxCandidates) { "Excessive APK candidates." }

    val staged = mutableListOf<StagedSplitCandidate>()
    val owned = mutableListOf<File>()
    val directory = Files.createTempDirectory(privateCache.toPath(), "split-analysis-").toFile()
    try {
        ZipFile(archive).use { zip ->
            val members = zip.entries().asSequence()
                .filter { !it.isDirectory && it.name.endsWith(".apk", ignoreCase = true) }
                .toList()
            require(members.size == inventory.apkCandidates) { "APK candidate count changed." }
            var declared = 0L
            for (entry in members) {
                require(entry.size in 1..minOf(maxMemberBytes, maxTotalBytes - declared) &&
                    entry.crc in 0..0xffffffffL) { "Split staging limits exceeded." }
                declared += entry.size
            }
            var actual = 0L
            for ((index, entry) in members.withIndex()) {
                val file = File(directory, "candidate-${index + 1}.apk")
                check(file.createNewFile()) { "Staging filename already exists." }
                owned.add(file)
                val crc = CRC32()
                val receipt = zip.getInputStream(entry).use { input ->
                    CheckedInputStream(input, crc).use { checked ->
                        file.outputStream().use { output ->
                            copyBounded(checked, output, minOf(entry.size, maxTotalBytes - actual))
                        }
                    }
                }
                require(receipt.size == entry.size && crc.value == entry.crc) {
                    "Split member size or CRC mismatch."
                }
                actual += receipt.size
                require(inspectArchive(file).kind == ArchiveKind.APK) { "Nested member is not an APK candidate." }
                validateApkStructure(file)
                staged.add(StagedSplitCandidate(entry.name, file, receipt))
            }
        }
        return StagedSplitSet(directory, staged.toList())
    } catch (error: Throwable) {
        // Preserve the original failure, including cancellation. Cleanup errors are visible.
        var failed = false
        for (file in owned) if (file.exists() && !file.delete()) failed = true
        if (!directory.delete()) failed = true
        if (failed) error.addSuppressed(IOException("Could not remove owned split staging."))
        throw error
    }
}
