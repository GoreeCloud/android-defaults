package com.goreecloud.apkinstaller

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class SplitStagingTest {
    private fun zipped(vararg entries: Pair<String, ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

    private val apk = zipped("AndroidManifest.xml" to byteArrayOf(1, 2, 3))
    private fun fixture(bytes: ByteArray, block: (File, File) -> Unit) {
        val root = Files.createTempDirectory("split-test-").toFile()
        try {
            val source = File(root, "source.zip").apply { writeBytes(bytes) }
            val cache = File(root, "cache").apply { mkdir() }
            block(source, cache)
            assertTrue(cache.listFiles()!!.isEmpty())
            assertTrue(source.isFile)
        } finally { root.deleteRecursively() }
    }

    @Test fun stagesExactBytesUnderGeneratedNamesAndCleansUp() {
        fixture(zipped("toc.pb" to byteArrayOf(1), "nested/base.apk" to apk, "split.APK" to apk)) { source, cache ->
            stageSplitCandidates(source, cache).use { result ->
                assertEquals(listOf("nested/base.apk", "split.APK"), result.candidates.map { it.member })
                assertEquals(listOf("candidate-1.apk", "candidate-2.apk"), result.candidates.map { it.file.name })
                for (candidate in result.candidates) {
                    assertArrayEquals(apk, candidate.file.readBytes())
                    assertEquals(apk.size.toLong(), candidate.receipt.size)
                    assertEquals(copyBounded(apk.inputStream(), ByteArrayOutputStream()), candidate.receipt)
                }
            }
        }
    }

    @Test fun rejectsSingleApkAndAab() {
        for (bytes in listOf(apk, zipped("BundleConfig.pb" to byteArrayOf(1),
            "base/manifest/AndroidManifest.xml" to byteArrayOf(1), "base.apk" to apk))) {
            fixture(bytes) { source, cache ->
                assertThrows(IllegalArgumentException::class.java) { stageSplitCandidates(source, cache) }
            }
        }
    }

    @Test fun rejectsCountAndAggregateBudgetBeforeStaging() {
        fixture(zipped("base.apk" to apk, "feature.apk" to apk)) { source, cache ->
            assertThrows(IllegalArgumentException::class.java) { stageSplitCandidates(source, cache, maxCandidates = 1) }
            assertThrows(IllegalArgumentException::class.java) { stageSplitCandidates(source, cache, maxTotalBytes = apk.size.toLong()) }
            assertThrows(IllegalArgumentException::class.java) { stageSplitCandidates(source, cache, maxMemberBytes = apk.size.toLong() - 1) }
        }
    }

    @Test fun rejectsBadNestedMemberAndRemovesEarlierCandidate() {
        fixture(zipped("base.apk" to apk, "bad.apk" to zipped("classes.dex" to byteArrayOf(1)))) { source, cache ->
            assertThrows(IllegalArgumentException::class.java) { stageSplitCandidates(source, cache) }
        }
    }

    @Test fun rejectsUnsafeOuterAndInnerPaths() {
        for (bytes in listOf(zipped("../base.apk" to apk),
            zipped("base.apk" to zipped("AndroidManifest.xml" to byteArrayOf(1), "../escape" to byteArrayOf(2))))) {
            fixture(bytes) { source, cache ->
                assertThrows(IllegalArgumentException::class.java) { stageSplitCandidates(source, cache) }
            }
        }
    }

    @Test fun rejectsForgedCentralDirectoryCrc() {
        fixture(zipped("base.apk" to apk)) { source, cache ->
            RandomAccessFile(source, "rw").use { file ->
                file.seek(file.length() - 22 + 16)
                val centralOffset = Integer.reverseBytes(file.readInt()).toLong() and 0xffffffffL
                file.seek(centralOffset + 16)
                val crc = file.readInt()
                file.seek(centralOffset + 16)
                file.writeInt(crc xor 1)
            }
            assertThrows(IllegalArgumentException::class.java) { stageSplitCandidates(source, cache) }
        }
    }

    @Test fun closeIsIdempotentAndDoesNotTouchUnrelatedFiles() {
        fixture(zipped("base.apk" to apk)) { source, cache ->
            val unrelated = File(cache, "unrelated").apply { writeText("keep") }
            val result = stageSplitCandidates(source, cache)
            result.close()
            result.close()
            assertEquals("keep", unrelated.readText())
            assertTrue(unrelated.delete())
        }
    }
}
