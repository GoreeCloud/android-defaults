package com.goreecloud.apkinstaller
import java.io.*
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class ArchiveTest {
    @Test fun boundedCopyAndKnownDigest() {
        val bytes = "abc".toByteArray()
        val out = ByteArrayOutputStream()
        val result = copyBounded(bytes.inputStream(), out, 3)
        assertEquals(3L, result.size)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", result.sha256)
        assertArrayEquals(bytes, out.toByteArray())
    }
    @Test fun oversizeAndEmptyRejected() {
        assertThrows(IllegalArgumentException::class.java) { copyBounded(byteArrayOf(1,2).inputStream(), ByteArrayOutputStream(), 1) }
        assertThrows(IllegalArgumentException::class.java) { copyBounded(byteArrayOf().inputStream(), ByteArrayOutputStream(), 1) }
    }
    private fun archive(vararg names: String, block: (File) -> Unit) {
        val f = File.createTempFile("fixture", ".apk")
        try {
            ZipOutputStream(f.outputStream()).use { zip ->
                names.forEach { zip.putNextEntry(ZipEntry(it)); zip.write(byteArrayOf(1)); zip.closeEntry() }
            }
            block(f)
        } finally { f.delete() }
    }
    @Test fun manifestRequired() {
        archive("AndroidManifest.xml", "classes.dex") { validateApkStructure(it) }
        archive("base.apk") { assertThrows(IllegalArgumentException::class.java) { validateApkStructure(it) } }
    }
    @Test fun traversalRejected() {
        archive("AndroidManifest.xml", "../escape") { assertThrows(IllegalArgumentException::class.java) { validateApkStructure(it) } }
        archive("AndroidManifest.xml", "x\\y") { assertThrows(IllegalArgumentException::class.java) { validateApkStructure(it) } }
    }
}
