package com.goreecloud.apkinstaller

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class PackagePreview(val file: File, val packageName: String, val version: String,
    val minSdk: Int, val targetSdk: Int, val receipt: CopyReceipt)
internal data class ScreenState(val busy: Boolean = false, val preview: PackagePreview? = null,
    val message: String = "Choose one APK to inspect.", val pending: Boolean = false, val active: Boolean = false)

// Single-process controller. Persist only session identity/status; never persist an external URI.
internal object InstallController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutable = MutableStateFlow(ScreenState())
    val state = mutable.asStateFlow()
    private var initialized = false
    private var confirmation: Intent? = null
    private fun prefs(c: Context) = c.getSharedPreferences("install_session", Context.MODE_PRIVATE)
    fun initialize(c: Context) {
        if (initialized) return
        initialized = true
        val p = prefs(c)
        val id = p.getInt("id", -1)
        val saved = p.getString("status", null)
        if (id >= 0) {
            val exists = runCatching { c.packageManager.packageInstaller.getSessionInfo(id) != null }.getOrDefault(true)
            if (exists) mutable.value = ScreenState(active = true, message = "An earlier installation is unresolved. Android must finish or cancel it; no automatic retry.")
            else {
                // Retain identity until explicit dismissal: a terminal callback may still arrive.
                p.edit().putString("status", "Earlier installation outcome unavailable. Check Android app settings.").commit()
                mutable.value = ScreenState(message = "Earlier installation outcome unavailable. Check Android app settings.")
            }
        } else if (saved != null) mutable.value = ScreenState(message = saved)
        // Private, fixed staging directory; no imported URI remains after process recreation.
        File(c.cacheDir, "apk-stage").listFiles()?.filter { it.isFile }?.forEach { it.delete() }
    }
    fun import(c: Context, uri: Uri) {
        if (mutable.value.busy || mutable.value.active) return
        mutable.value.preview?.file?.delete()
        mutable.value = ScreenState(busy = true, message = "Inspecting package…")
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    require(uri.scheme == "content") { "Select a file using Android's file picker." }
                    val dir = File(c.cacheDir, "apk-stage").apply { mkdirs() }
                    val file = File.createTempFile("import-", ".apk", dir)
                    try {
                        val receipt = c.contentResolver.openInputStream(uri)?.use { input ->
                            file.outputStream().use { copyBounded(input, it) }
                        } ?: error("Cannot open selected file.")
                        validateApkStructure(file)
                        @Suppress("DEPRECATION")
                        val info = c.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
                            ?: error("Android could not parse this APK.")
                        val app = info.applicationInfo ?: error("Missing application metadata.")
                        require(app.minSdkVersion <= Build.VERSION.SDK_INT) { "This APK needs a newer Android version." }
                        PackagePreview(file, info.packageName, info.versionName ?: "Unknown",
                            app.minSdkVersion, app.targetSdkVersion, receipt)
                    } catch (e: Exception) { file.delete(); throw e }
                }
            }
            mutable.value = result.fold(
                onSuccess = { ScreenState(preview = it, message = "Ready for Android installation review. Signature trust has not been established.") },
                onFailure = { ScreenState(message = "Cannot inspect this file. " + (it as? IllegalArgumentException)?.message.orEmpty()) }
            )
        }
    }
    fun install(c: Context) {
        val prior = mutable.value
        val preview = prior.preview ?: return
        if (prior.busy || prior.active) return
        if (!c.packageManager.canRequestPackageInstalls()) {
            mutable.value = prior.copy(message = "Allow APK Installer as an installation source in Android settings, then explicitly select Install again.")
            return
        }
        mutable.value = prior.copy(busy = true, message = "Preparing Android installation…")
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val installer = c.packageManager.packageInstaller
                    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                    params.setAppPackageName(preview.packageName)
                    params.setSize(preview.receipt.size)
                    if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
                    val id = installer.createSession(params)
                    val token = UUID.randomUUID().toString()
                    try {
                        installer.openSession(id).use { session ->
                            val receipt = preview.file.inputStream().use { input ->
                                session.openWrite("base.apk", 0, preview.receipt.size).use { output ->
                                    val r = copyBounded(input, output)
                                    session.fsync(output)
                                    r
                                }
                            }
                            require(receipt == preview.receipt) { "Staged package changed." }
                            val callback = Intent(c, InstallResultReceiver::class.java)
                                .setAction("com.goreecloud.apkinstaller.INSTALL_RESULT")
                                .setData(Uri.parse("apkinstaller://session/$id/$token"))
                            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                            val pi = PendingIntent.getBroadcast(c, id, callback, flags)
                            check(prefs(c).edit().putInt("id", id).putString("token", token)
                                .putString("status", "Installation submitted to Android.").commit())
                            session.commit(pi.intentSender)
                        }
                        preview.file.delete()
                    } catch (e: Exception) {
                        runCatching { installer.abandonSession(id) }
                        prefs(c).edit().remove("id").remove("token").putString("status", "Submission failed.").commit()
                        throw e
                    }
                }
            }
            // The callback may arrive before commit returns. Do not overwrite it.
            if (mutable.value.busy) mutable.value = result.fold(
                onSuccess = { ScreenState(active = true, message = "Waiting for Android installation review…") },
                onFailure = { prior.copy(busy = false, message = "Android rejected the installation submission. No automatic retry.") }
            )
        }
    }
    fun onResult(c: Context, intent: Intent) {
        initialize(c)
        if (intent.action != "com.goreecloud.apkinstaller.INSTALL_RESULT") return
        val p = prefs(c)
        val id = p.getInt("id", -1)
        val token = p.getString("token", null) ?: return
        if (id < 0 || intent.dataString != "apkinstaller://session/$id/$token" ||
            intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1) != id ||
            !intent.hasExtra(PackageInstaller.EXTRA_STATUS)) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val next = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
            confirmation = next
            val message = if (next != null) "Android requires confirmation. Continue to the system dialog." else "Android confirmation unavailable. No automatic retry."
            p.edit().putString("status", message).commit()
            mutable.value = ScreenState(active = true, pending = next != null, message = message)
        } else {
            confirmation = null
            val message = if (status == PackageInstaller.STATUS_SUCCESS) "Android reported successful installation."
                else "Android reported installation failure or cancellation (status $status)."
            p.edit().remove("id").remove("token").putString("status", message).commit()
            mutable.value = ScreenState(message = message)
        }
    }
    fun takeConfirmation(): Intent? = confirmation
    fun checkUnresolved(c: Context) {
        if (!mutable.value.active || mutable.value.pending) return
        val id = prefs(c).getInt("id", -1)
        val present = runCatching { id >= 0 && c.packageManager.packageInstaller.getSessionInfo(id) != null }.getOrDefault(true)
        if (!present) mutable.value = ScreenState(message = "Earlier installation outcome unavailable. Check Android app settings.")
    }
    fun clear(c: Context) {
        val old = mutable.value
        if (old.busy || old.active) return
        old.preview?.file?.delete()
        prefs(c).edit().remove("status").remove("id").remove("token").apply()
        mutable.value = ScreenState()
    }
}
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        InstallController.onResult(context.applicationContext, intent)
    }
}
