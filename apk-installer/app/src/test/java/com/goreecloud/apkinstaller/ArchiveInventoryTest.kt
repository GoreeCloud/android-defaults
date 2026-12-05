package com.goreecloud.apkinstaller

import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class ArchiveInventoryTest {
    private fun zip(vararg names: String, block: (File) -> Unit) {
        val file = File.createTempFile("inventory", ".zip")
        try {
            ZipOutputStream(file.outputStream()).use { out ->
                names.forEach { name ->
                    out.putNextEntry(ZipEntry(name))
                    if (!name.endsWith("/")) out.write(byteArrayOf(1, 2, 3))
                    out.closeEntry()
                }
            }
            block(file)
        } finally { file.delete() }
    }

    @Test fun apkCandidateFromRootManifest() {
        zip("AndroidManifest.xml", "assets/embedded.apk") {
            assertEquals(ArchiveKind.APK, inspectArchive(it).kind)
        }
    }
    @Test fun apkArchitectureHintsReuseBoundedInventory() {
        zip("AndroidManifest.xml", "lib/arm64-v8a/libone.so", "lib/x86_64/libtwo.so", "lib/arm64-v8a/libthree.so") {
            val inventory = inspectArchive(it)
            assertEquals(ArchiveKind.APK, inventory.kind)
            assertEquals(listOf("arm64-v8a", "x86_64"), inventory.nativeAbis)
        }
    }
    @Test fun unknownNativeLayoutDoesNotInventCompatibility() {
        zip("AndroidManifest.xml", "lib/arm64-v8a/libone.so", "lib/future/libtwo.so") {
            assertNull(inspectArchive(it).nativeAbis)
        }
        zip("AndroidManifest.xml", "assets/native.so") {
            assertEquals(emptyList<String>(), inspectArchive(it).nativeAbis)
        }
    }
    @Test fun archiveDoesNotClaimNestedApkArchitecture() {
        zip("toc.pb", "base.apk", "lib/arm64-v8a/libhint.so") {
            assertNull(inspectArchive(it).nativeAbis)
        }
    }
    @Test fun bundletoolMarkerAndApks() {
        zip("toc.pb", "splits/base-master.apk", "splits/base-arm64_v8a.apk") {
            val inventory = inspectArchive(it)
            assertEquals(ArchiveKind.BUNDLETOOL, inventory.kind)
            assertEquals(2, inventory.apkCandidates)
            assertEquals(3, inventory.fileCount)
            assertEquals(9L, inventory.declaredExpandedBytes)
        }
    }
    @Test fun vendorMarkersOnlyHints() {
        zip("manifest.json", "base.apk") { assertEquals(ArchiveKind.XAPK, inspectArchive(it).kind) }
        zip("info.json", "base.apk") { assertEquals(ArchiveKind.APKM, inspectArchive(it).kind) }
    }
    @Test fun aabRequiresBothMarkers() {
        zip("BundleConfig.pb", "base/manifest/AndroidManifest.xml") { assertEquals(ArchiveKind.AAB, inspectArchive(it).kind) }
        zip("BundleConfig.pb") { assertEquals(ArchiveKind.UNKNOWN, inspectArchive(it).kind) }
    }
    @Test fun plainZipIsNotAnInstallableApk() {
        zip("nested/base.APK", "metadata.txt") { assertEquals(ArchiveKind.COLLECTION, inspectArchive(it).kind) }
        zip("notes.txt") { assertEquals(ArchiveKind.UNKNOWN, inspectArchive(it).kind) }
    }
    @Test fun incompleteSetIsUnknown() {
        zip("toc.pb", "notes.txt") { assertEquals(ArchiveKind.UNKNOWN, inspectArchive(it).kind) }
    }
    @Test fun mixedMarkersRejected() {
        zip("toc.pb", "manifest.json", "base.apk") {
            assertThrows(IllegalArgumentException::class.java) { inspectArchive(it) }
        }
        zip("AndroidManifest.xml", "toc.pb", "base.apk") {
            assertThrows(IllegalArgumentException::class.java) { inspectArchive(it) }
        }
    }
    @Test fun unsafeNamesRejected() {
        for (name in listOf("../base.apk", "/base.apk", "a\\base.apk", "C:/base.apk", "a//base.apk")) {
            zip(name) { assertThrows(IllegalArgumentException::class.java) { inspectArchive(it) } }
        }
    }
    @Test fun fileDirectoryConflictRejected() {
        zip("base", "base/split.apk") { assertThrows(IllegalArgumentException::class.java) { inspectArchive(it) } }
        zip("base/", "base") { assertThrows(IllegalArgumentException::class.java) { inspectArchive(it) } }
    }
    @Test fun explicitDirectoryAndChildrenAccepted() {
        zip("splits/", "splits/base.apk") { assertEquals(ArchiveKind.COLLECTION, inspectArchive(it).kind) }
    }
    @Test fun truncatedOrTrailingArchiveRejected() {
        zip("base.apk") {
            RandomAccessFile(it, "rw").use { f -> f.setLength(f.length() - 1) }
            assertThrows(IllegalArgumentException::class.java) { inspectArchive(it) }
        }
        zip("base.apk") {
            it.appendBytes(byteArrayOf(0))
            assertThrows(IllegalArgumentException::class.java) { inspectArchive(it) }
        }
    }
    @Test fun excessivePathDepthRejected() {
        zip((1..34).joinToString("/") { "d" } + "/base.apk") {
            assertThrows(IllegalArgumentException::class.java) { inspectArchive(it) }
        }
    }
    @Test fun excessiveCentralDirectoryRejectedBeforeZipOpen() {
        zip("base.apk") {
            RandomAccessFile(it, "rw").use { f ->
                f.seek(f.length() - 22 + 12)
                f.write(byteArrayOf(1, 0, 0, 2))
            }
            assertThrows(IllegalArgumentException::class.java) { inspectArchive(it) }
        }
    }
    @Test fun forgedEntryCountRejectedBeforeZipOpen() {
        zip("base.apk") {
            RandomAccessFile(it, "rw").use { f ->
                f.seek(f.length() - 22 + 8)
                f.write(byteArrayOf(0xff.toByte(), 0xff.toByte(), 0xff.toByte(), 0xff.toByte()))
            }
            assertThrows(IllegalArgumentException::class.java) { inspectArchive(it) }
        }
    }
}
