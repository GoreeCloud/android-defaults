package com.goreecloud.apkinstaller

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CodingErrorAction
import java.util.zip.CRC32
import java.util.zip.ZipFile

private const val MANIFEST_LIMIT = 4 * 1024 * 1024
private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

/** Structural evidence only. Not Android's package parser, signer proof or eligibility. */
internal fun readSplitManifest(apk: File): SplitDescriptor {
    require(inspectArchive(apk).kind == ArchiveKind.APK)
    validateApkStructure(apk)
    val bytes = ZipFile(apk).use { zip ->
        val entry = requireNotNull(zip.getEntry("AndroidManifest.xml"))
        require(entry.size in 1..MANIFEST_LIMIT.toLong())
        val out = ByteArray(entry.size.toInt())
        zip.getInputStream(entry).use { input ->
            var offset = 0
            while (offset < out.size) {
                val n = input.read(out, offset, out.size - offset)
                require(n > 0) { "Truncated manifest." }
                offset += n
            }
            require(input.read() == -1) { "Manifest size mismatch." }
        }
        require(CRC32().apply { update(out) }.value == entry.crc) { "Manifest CRC mismatch." }
        out
    }
    return parseSplitManifest(bytes)
}

internal fun parseSplitManifest(bytes: ByteArray): SplitDescriptor = BinaryManifest(bytes).parse()

private class BinaryManifest(private val data: ByteArray) {
    private val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
    private fun u16(p: Int) = b.getShort(p).toInt() and 0xffff
    private fun u32(p: Int) = b.getInt(p).toLong() and 0xffffffffL
    private fun index(p: Int) = b.getInt(p)
    private fun ensure(ok: Boolean) = require(ok) { "Unsupported or malformed binary manifest." }
    private data class Chunk(val type: Int, val header: Int, val start: Int, val end: Int)
    private fun chunk(p: Int, limit: Int): Chunk {
        ensure(p >= 0 && p <= limit - 8)
        val header = u16(p + 2)
        val size = u32(p + 4)
        ensure(header >= 8 && size >= header && size <= limit - p && size % 4 == 0L)
        return Chunk(u16(p), header, p, p + size.toInt())
    }
    private lateinit var strings: List<String>
    private fun str(i: Int): String {
        ensure(i in strings.indices)
        return strings[i]
    }
    private fun optional(i: Int): String? = if (i == -1) null else str(i)

    private fun pool(c: Chunk): List<String> {
        ensure(c.header == 28)
        val count = u32(c.start + 8)
        val styles = u32(c.start + 12)
        val flags = u32(c.start + 16)
        val offset = u32(c.start + 20)
        ensure(count in 1..16384 && styles == 0L && u32(c.start + 24) == 0L &&
            flags and 0x101L == flags && offset >= 28 + count * 4 && offset < c.end - c.start)
        val start = c.start + offset.toInt()
        val utf8 = flags and 0x100L != 0L
        var totalChars = 0
        val decoded = HashMap<Int, String>()
        return List(count.toInt()) { n ->
            val relative = u32(c.start + 28 + n * 4)
            ensure(relative < c.end - start)
            val pos = start + relative.toInt()
            decoded.getOrPut(pos) {
                var p = pos
                fun len8(): Int {
                    ensure(p < c.end)
                    val first = data[p++].toInt() and 255
                    if (first < 128) return first
                    ensure(p < c.end)
                    return ((first and 127) shl 8) or (data[p++].toInt() and 255)
                }
                fun len16(): Int {
                    ensure(p <= c.end - 2)
                    val first = u16(p); p += 2
                    if (first < 32768) return first
                    ensure(p <= c.end - 2)
                    val second = u16(p); p += 2
                    return ((first and 32767) shl 16) or second
                }
                val chars = if (utf8) len8() else len16()
                ensure(chars in 0..16384)
                val length = if (utf8) len8() else chars * 2
                val terminator = if (utf8) 1 else 2
                ensure(length >= 0 && length <= c.end - p - terminator)
                ensure(data[p + length] == 0.toByte() && (utf8 || data[p + length + 1] == 0.toByte()))
                val charset = if (utf8) Charsets.UTF_8 else Charsets.UTF_16LE
                val value = charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(data, p, length)).toString()
                ensure(value.length == chars && '\u0000' !in value)
                totalChars += chars
                ensure(totalChars <= 2 * 1024 * 1024)
                value
            }
        }
    }
    private data class Key(val ns: String?, val name: String)
    private data class Value(val raw: String?, val type: Int, val number: Long)
    private fun attributes(c: Chunk): Pair<Key, Map<Key, Value>> {
        val p = c.start + c.header
        ensure(c.header == 16 && p <= c.end - 20)
        val key = Key(optional(index(p)), str(index(p + 4)))
        val start = u16(p + 8)
        val width = u16(p + 10)
        val count = u16(p + 12)
        ensure(start == 20 && width == 20 && count <= 256 &&
            p + start + count * width == c.end)
        val attrs = linkedMapOf<Key, Value>()
        for (i in 0 until count) {
            val a = p + start + i * width
            val k = Key(optional(index(a)), str(index(a + 4)))
            val raw = optional(index(a + 8))
            ensure(u16(a + 12) == 8 && data[a + 14] == 0.toByte())
            val v = Value(raw, data[a + 15].toInt() and 255, u32(a + 16))
            ensure(attrs.put(k, v) == null)
        }
        return key to attrs
    }
    private fun Value.literal(): String {
        ensure(type == 3 && number <= Int.MAX_VALUE)
        val value = str(number.toInt())
        ensure(raw == null || raw == value)
        return value
    }
    private fun Value.integer(): Long {
        ensure(type == 0x10 || type == 0x11)
        // Compiled typed value is authoritative; reject contradictory raw text.
        if (raw != null) {
            val parsed = if (raw.startsWith("0x", true)) raw.drop(2).toLongOrNull(16) else raw.toLongOrNull()
            ensure(parsed == number)
        }
        return number
    }
    private fun Value.boolean(): Boolean {
        ensure(type == 0x12 && number in setOf(0L, 1L, 0xffffffffL))
        val value = number != 0L
        ensure(raw == null || raw == value.toString())
        return value
    }

    fun parse(): SplitDescriptor {
        ensure(data.size in 8..MANIFEST_LIMIT)
        val root = chunk(0, data.size)
        ensure(root.type == 3 && root.header == 8 && root.end == data.size)
        var p = 8
        val sp = chunk(p, root.end)
        ensure(sp.type == 1)
        strings = pool(sp)
        p = sp.end
        val stack = ArrayDeque<Key>()
        val namespaces = ArrayDeque<Pair<String?, String>>()
        var manifest: Map<Key, Value>? = null
        var closed = false
        var chunks = 0
        var resourceMapSeen = false
        val dependencies = mutableListOf<String>()
        while (p < root.end) {
            ensure(++chunks <= 20000)
            val c = chunk(p, root.end)
            val a = c.start + c.header
            when (c.type) {
                0x180 -> {
                    ensure(!resourceMapSeen && manifest == null && namespaces.isEmpty() &&
                        c.header == 8 && (c.end - a) / 4 <= strings.size)
                    resourceMapSeen = true
                }
                0x100, 0x101 -> {
                    ensure(c.header == 16 && c.end - a == 8)
                    val pair = optional(index(a)) to str(index(a + 4))
                    if (c.type == 0x100) {
                        ensure(!closed && namespaces.size < 64)
                        namespaces.addLast(pair)
                    } else {
                        ensure(namespaces.isNotEmpty() && namespaces.removeLast() == pair)
                    }
                }
                0x102 -> {
                    ensure(!closed && stack.size < 64)
                    val (key, attrs) = attributes(c)
                    if (stack.isEmpty()) {
                        ensure(manifest == null && key == Key(null, "manifest"))
                        manifest = attrs
                    } else if (stack.size == 1 && key == Key(null, "uses-split")) {
                        // Android's lightweight parser supports a single uses-split.
                        ensure(dependencies.isEmpty())
                        dependencies.add(requireNotNull(attrs[Key(ANDROID_NS, "name")]).literal())
                    }
                    stack.addLast(key)
                }
                0x103 -> {
                    ensure(c.header == 16 && c.end - a == 8 && stack.isNotEmpty())
                    ensure(stack.removeLast() == Key(optional(index(a)), str(index(a + 4))))
                    if (stack.isEmpty()) closed = true
                }
                else -> ensure(false)
            }
            p = c.end
        }
        ensure(closed && stack.isEmpty() && namespaces.isEmpty())
        val attrs = requireNotNull(manifest)
        fun get(name: String, ns: String? = null) = attrs[Key(ns, name)]
        val pkg = requireNotNull(get("package")).literal()
        val split = get("split")?.literal()
        val config = get("configForSplit")?.literal()
        val feature = get("isFeatureSplit", ANDROID_NS)?.boolean() ?: false
        val low = requireNotNull(get("versionCode", ANDROID_NS)).integer()
        val high = get("versionCodeMajor", ANDROID_NS)?.integer() ?: 0L
        ensure(high <= Int.MAX_VALUE && low <= 0xffffffffL)
        val role = when {
            split == null -> SplitRole.BASE
            feature -> SplitRole.FEATURE
            else -> SplitRole.CONFIGURATION
        }
        ensure((role != SplitRole.BASE || !feature && config == null && dependencies.isEmpty()) &&
            (role != SplitRole.FEATURE || config == null) &&
            (role != SplitRole.CONFIGURATION || dependencies.isEmpty()))
        ensure(pkg.length in 1..255 && split?.length?.let { it in 1..160 } != false &&
            config?.length?.let { it in 1..160 } != false && dependencies.all { it.length in 1..160 })
        return SplitDescriptor(pkg, (high shl 32) or low, split, role, dependencies.toList(), config)
    }
}
