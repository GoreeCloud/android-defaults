package com.goreecloud.apkinstaller

import android.content.Intent
import android.net.Uri
import android.os.Build

/** External entry points request inspection only; never start an installation. */
internal object IncomingPackage {
    const val APK_MIME = "application/vnd.android.package-archive"
    fun read(intent: Intent): Uri? {
        if (intent.type != APK_MIME || intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION == 0) return null
        val candidate = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                val extra = if (Build.VERSION.SDK_INT >= 33)
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                val clip = intent.clipData
                if (clip != null && (clip.itemCount != 1 || clip.getItemAt(0).uri != extra)) return null
                extra
            }
            else -> null
        }
        return candidate?.takeIf { it.scheme == "content" && !it.authority.isNullOrBlank() }
    }
}
