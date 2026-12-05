package com.goreecloud.apkinstaller

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipFile

internal const val MAX_APK_BYTES = 512L * 1024 * 1024
internal data class CopyReceipt(val size: Long, val sha256: String)

internal fun copyBounded(input: InputStream, output: OutputStream, limit: Long = MAX_APK_BYTES): CopyReceipt {
    require(limit > 0)
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    var size = 0L
    while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        if (n == 0) continue
        require(n.toLong() <= limit - size) { "Package exceeds import limit." }
        output.write(buffer, 0, n)
        digest.update(buffer, 0, n)
        size += n
    }
    require(size > 0) { "Empty package." }
    return CopyReceipt(size, digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) })
}

// No archive member is extracted. Android remains the installation authority.
internal fun validateApkStructure(file: File) {
    ZipFile(file).use { zip ->
        val names = HashSet<String>()
        var total = 0L
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val e = entries.nextElement()
            val name = e.name.removeSuffix("/")
            require(name.isNotBlank() && !name.startsWith("/") && !name.contains('\\') &&
                !name.contains('\u0000') && name.split('/').none { it == ".." || it == "." || it.isEmpty() }) {
                "Unsafe archive member."
            }
            require(names.add(name) && names.size <= 20000) { "Duplicate or excessive archive entries." }
            require(e.size >= 0 && e.size <= 1024L * 1024 * 1024 - total) { "Archive exceeds inspection limit." }
            total += e.size
        }
        val manifest = zip.getEntry("AndroidManifest.xml")
        require(manifest != null && !manifest.isDirectory && manifest.size in 1..(4L * 1024 * 1024)) {
            "A single APK with a valid manifest is required."
        }
    }
}
