package com.goreecloud.apkinstaller

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle

/** Immutable, single-use capability: no serialized Intent or parcel on disk.
 * OS lookup after process death is best-effort; cancellation/status remain available. */
internal object ConfirmationTicket {
    private const val ACTION = "com.goreecloud.apkinstaller.CONFIRM_SESSION"
    private const val EXTRA_CONFIRMATION = "system_confirmation"
    private fun identity(c: Context, id: Int, token: String) =
        Intent(c, ConfirmationActivity::class.java).setAction(ACTION)
            .setData(Uri.parse("apkinstaller://confirmation/$id/$token"))

    fun create(c: Context, id: Int, token: String, next: Intent): PendingIntent =
        PendingIntent.getActivity(c, id, identity(c, id, token).putExtra(EXTRA_CONFIRMATION, next),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_UPDATE_CURRENT)

    fun find(c: Context, id: Int, token: String): PendingIntent? =
        PendingIntent.getActivity(c, id, identity(c, id, token),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_NO_CREATE)

    fun cancel(c: Context, id: Int, token: String) = find(c, id, token)?.cancel()

    fun unwrap(c: Context, incoming: Intent): Intent? {
        val prefs = c.getSharedPreferences("install_session", Context.MODE_PRIVATE)
        val id = prefs.getInt("id", -1)
        val token = prefs.getString("token", null) ?: return null
        if (id < 0 || incoming.action != ACTION || incoming.data != identity(c, id, token).data ||
            !prefs.getBoolean("awaiting_confirmation", false)) return null
        // Only a non-exported activity reached through our immutable PendingIntent can carry this.
        @Suppress("DEPRECATION")
        return if (Build.VERSION.SDK_INT >= 33)
            incoming.getParcelableExtra(EXTRA_CONFIRMATION, Intent::class.java)
        else incoming.getParcelableExtra<Intent>(EXTRA_CONFIRMATION)
    }
}

class ConfirmationActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            ConfirmationTicket.unwrap(this, intent)?.let { next ->
                val p = getSharedPreferences("install_session", MODE_PRIVATE)
                if (p.edit().putBoolean("awaiting_confirmation", false).commit())
                    runCatching { startActivity(next) }
            }
        }
        finish()
    }
}
