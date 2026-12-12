package com.goreecloud.apkinstaller

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class BinaryManifestReaderTest {
    private val ns = "http://schemas.android.com/apk/res/android"
    private val names = listOf("manifest", "package", "com.example.fixture", "versionCode",
        ns, "split", "feature", "isFeatureSplit", "configForSplit", "uses-split",
        "name", "dependency", "versionCodeMajor", "config.en", "android")
    private fun idx(s: String?) = if (s == null) -1 else names.indexOf(s).also { require(it >= 0) }
    private fun bytes(size: Int, write: ByteBuffer.() -> Unit) =
        ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply(write).array()
    private fun chunk(type: Int, header: Int, extra: ByteArray) =
        bytes(8 + extra.size) { putShort(type.toShort()); putShort(header.toShort()); putInt(capacity()); put(extra) }
    private fun pool(utf8: Boolean): ByteArray {
        val text = ByteArrayOutputStream()
        val offsets = names.map { s ->
            val offset = text.size()
            if (utf8) {
                val raw = s.toByteArray(Charsets.UTF_8)
                text.write(s.length); text.write(raw.size); text.write(raw); text.write(0)
            } else {
                text.write(bytes(2) { putShort(s.length.toShort()) })
                text.write(s.toByteArray(Charsets.UTF_16LE)); text.write(0); text.write(0)
            }
            offset
        }
        while (text.size() % 4 != 0) text.write(0)
        return chunk(1, 28, bytes(20 + offsets.size * 4 + text.size()) {
            putInt(names.size); putInt(0); putInt(if (utf8) 0x100 else 0)
            putInt(28 + offsets.size * 4); putInt(0)
            offsets.forEach { putInt(it) }; put(text.toByteArray())
        })
    }
    private data class Attr(val ns: String?, val name: String, val type: Int, val value: Int)
    private fun string(name: String, value: String, namespace: String? = null) =
        Attr(namespace, name, 3, idx(value))
    private fun node(type: Int, content: ByteArray) =
        chunk(type, 16, bytes(8 + content.size) { putInt(1); putInt(-1); put(content) })
    private fun start(name: String, attrs: List<Attr>) = node(0x102,
        bytes(20 + attrs.size * 20) {
            putInt(-1); putInt(idx(name)); putShort(20); putShort(20)
            putShort(attrs.size.toShort()); putShort(0); putShort(0); putShort(0)
            attrs.forEach {
                putInt(idx(it.ns)); putInt(idx(it.name)); putInt(-1)
                putShort(8); put(0); put(it.type.toByte()); putInt(it.value)
            }
        })
    private fun end(name: String) = node(0x103, bytes(8) { putInt(-1); putInt(idx(name)) })
    private fun namespace(type: Int) = node(type, bytes(8) { putInt(idx("android")); putInt(idx(ns)) })
    private fun manifest(extra: List<Attr> = emptyList(), children: ByteArray = byteArrayOf(),
                         utf8: Boolean = true, low: Int = 42): ByteArray {
        val attrs = listOf(string("package", "com.example.fixture"), Attr(ns, "versionCode", 0x10, low))
        return chunk(3, 8, pool(utf8) + namespace(0x100) + start("manifest", attrs + extra) +
            children + end("manifest") + namespace(0x101))
    }

    @Test fun readsUtf8AndUtf16Base() {
        for (utf8 in listOf(true, false)) {
            val result = parseSplitManifest(manifest(utf8 = utf8))
            assertEquals(SplitDescriptor("com.example.fixture", 42, null, SplitRole.BASE), result)
        }
    }
    @Test fun preservesFullVersionCode() {
        val result = parseSplitManifest(manifest(listOf(Attr(ns, "versionCodeMajor", 0x10, 2)), low = -1))
        assertEquals(0x2ffffffffL, result.versionCode)
    }
    @Test fun readsFeatureDependencyAndConfigurationTarget() {
        val dep = start("uses-split", listOf(string("name", "dependency", ns))) + end("uses-split")
        val feature = parseSplitManifest(manifest(listOf(string("split", "feature"),
            Attr(ns, "isFeatureSplit", 0x12, -1)), dep))
        assertEquals(SplitRole.FEATURE, feature.role)
        assertEquals(listOf("dependency"), feature.requiredFeatures)
        val config = parseSplitManifest(manifest(listOf(string("split", "config.en"),
            string("configForSplit", "feature"))))
        assertEquals(SplitRole.CONFIGURATION, config.role)
        assertEquals("feature", config.configForSplit)
    }
    @Test fun rejectsContradictoryRolesAndDuplicateAttributes() {
        val invalid = listOf(listOf(Attr(ns, "isFeatureSplit", 0x12, 1)),
            listOf(string("split", "feature"), Attr(ns, "isFeatureSplit", 0x12, 1),
                string("configForSplit", "dependency")),
            listOf(string("package", "com.example.fixture")),
            listOf(Attr(ns, "versionCodeMajor", 0x10, -1)))
        invalid.forEach {
            assertThrows(IllegalArgumentException::class.java) { parseSplitManifest(manifest(it)) }
        }
    }
    @Test fun refusesResourceReferenceForIdentity() {
        val extra = listOf(Attr(null, "split", 1, 0x7f010001))
        assertThrows(IllegalArgumentException::class.java) { parseSplitManifest(manifest(extra)) }
    }
    @Test fun refusesMultipleUsesSplitAndBaseDependency() {
        val dep = start("uses-split", listOf(string("name", "dependency", ns))) + end("uses-split")
        assertThrows(IllegalArgumentException::class.java) { parseSplitManifest(manifest(children = dep)) }
        assertThrows(IllegalArgumentException::class.java) {
            parseSplitManifest(manifest(listOf(string("split", "feature"),
                Attr(ns, "isFeatureSplit", 0x12, 1)), dep + dep))
        }
    }
    @Test fun rejectsTruncationAndTrailingBytes() {
        val original = manifest()
        for (i in original.indices) {
            assertThrows(IllegalArgumentException::class.java) { parseSplitManifest(original.copyOf(i)) }
        }
        assertThrows(IllegalArgumentException::class.java) { parseSplitManifest(original + byteArrayOf(0)) }
    }
    @Test fun rejectsOversizedPoolAndInvalidOffset() {
        for ((offset, value) in listOf(16 to Int.MAX_VALUE, 36 to Int.MAX_VALUE)) {
            val original = manifest()
            ByteBuffer.wrap(original).order(ByteOrder.LITTLE_ENDIAN).putInt(offset, value)
            assertThrows(IllegalArgumentException::class.java) { parseSplitManifest(original) }
        }
    }
    @Test fun stagesAndReadsSelectedManifestIdentities() {
        val dir = java.nio.file.Files.createTempDirectory("manifest-set-test-").toFile()
        fun zip(vararg items: Pair<String, ByteArray>): ByteArray {
            val output = ByteArrayOutputStream()
            java.util.zip.ZipOutputStream(output).use { z ->
                for ((name, value) in items) {
                    z.putNextEntry(java.util.zip.ZipEntry(name)); z.write(value); z.closeEntry()
                }
            }
            return output.toByteArray()
        }
        fun apk(manifest: ByteArray) = zip("AndroidManifest.xml" to manifest)
        try {
            val cache = java.io.File(dir, "cache").apply { mkdir() }
            val source = java.io.File(dir, "source.zip").apply {
                writeBytes(zip("arbitrary-name.apk" to apk(manifest()),
                    "second.apk" to apk(manifest(listOf(string("split", "feature"),
                        Attr(ns, "isFeatureSplit", 0x12, 1)))),
                    "third.apk" to apk(manifest(listOf(string("split", "config.en"),
                        string("configForSplit", "feature"))))))
            }
            stageSplitCandidates(source, cache).use { staged ->
                val graph = validateSplitIdentityGraph(staged.candidates.map { readSplitManifest(it.file) })
                assertEquals("com.example.fixture", graph.packageName)
                assertEquals(listOf("feature"), graph.featuresInDependencyOrder)
                assertEquals(listOf("config.en"), graph.configurationsByTarget["feature"])
                val identities = inspectStagedSplitIdentities(staged)
                assertEquals(graph, validateSplitIdentityGraph(identities.map { it.descriptor }))
                assertEquals(staged.candidates.map { it.receipt }, identities.map { it.receipt })
                val changed = staged.candidates.last().file
                val bytes = changed.readBytes()
                bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
                changed.writeBytes(bytes)
                assertThrows(IllegalArgumentException::class.java) {
                    inspectStagedSplitIdentities(staged)
                }

            }
            assertTrue(cache.listFiles()!!.isEmpty())
            assertTrue(source.isFile)
            source.writeBytes(zip("base.apk" to apk(manifest()), "wrong.apk" to apk(manifest(
                listOf(string("split", "feature"), Attr(ns, "isFeatureSplit", 0x12, 1)), low = 43))))
            stageSplitCandidates(source, cache).use { staged ->
                assertThrows(IllegalArgumentException::class.java) {
                    validateSplitIdentityGraph(staged.candidates.map { readSplitManifest(it.file) })
                }
            }
            assertTrue(cache.listFiles()!!.isEmpty())
        } finally { dir.deleteRecursively() }
    }
}
