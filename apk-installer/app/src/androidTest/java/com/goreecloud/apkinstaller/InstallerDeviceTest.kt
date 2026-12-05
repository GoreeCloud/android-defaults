package com.goreecloud.apkinstaller

import android.app.PendingIntent
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InstallerDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val fixture = "com.goreecloud.apkinstaller.fixture"
    private val mime = IncomingPackage.APK_MIME

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .bufferedReader().use { it.readText() }

    private fun await(label: String, timeout: Long = 45000L, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + timeout
        while (SystemClock.elapsedRealtime() < end) {
            if (condition()) {
                checkpoint(label)
                return
            }
            SystemClock.sleep(200)
        }
        fail("Timed out: " + label + "; state=" + InstallController.state.value.message)
    }
    // Only fixed synthetic test-stage labels are emitted, never URI or session tokens.
    private fun checkpoint(label: String) {
        instrumentation.sendStatus(2, Bundle().apply { putString("stream", "\nGC_APK_CHECKPOINT: $label\n") })
    }

    private fun awaitResumed(scenario: ActivityScenario<MainActivity>) {
        await("Installer activity resumed") { scenario.state == Lifecycle.State.RESUMED }
    }

    // Android owns the completion screen. Automatic resumption is not guaranteed.
    // Model a user's explicit return through the launcher only after the real success
    // callback and package-manager corroboration, never to grant installation consent.
    private fun returnAfterSuccess(scenario: ActivityScenario<MainActivity>, originalTask: Int) {
        requireDisposable()
        val deadline = SystemClock.elapsedRealtime() + 5000L
        var dismissed = false
        while (scenario.state != Lifecycle.State.RESUMED && SystemClock.elapsedRealtime() < deadline) {
            if (!dismissed) dismissed = tryClickSystemButton("Done")
            SystemClock.sleep(200)
        }
        if (scenario.state == Lifecycle.State.RESUMED) {
            checkpoint(if (dismissed) "Returned after system Done" else "Returned automatically")
        } else {
            // Bring only our existing task/activity forward; no data URI, install
            // action, force-stop, task clearing, or manipulation of the system installer.
            val flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP
            val result = shell("am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f " +
                flags + " -n " + context.packageName + "/.MainActivity")
            assertFalse("Explicit launcher return failed", result.contains("Error:", ignoreCase = true))
            checkpoint("Explicit launcher return requested")
            awaitResumed(scenario)
        }
        scenario.onActivity {
            assertEquals("Return must retain the original installer task", originalTask, it.taskId)
            assertFalse("Returned activity must not be finishing", it.isFinishing)
        }
        val success = "Android reported successful installation."
        await("No outstanding installer sessions after return") { context.packageManager.packageInstaller.mySessions.isEmpty() }
        val state = InstallController.state.value
        assertEquals(success, state.message)
        assertFalse(state.active || state.busy || state.pending)
        assertNull(state.preview)
        val prefs = context.getSharedPreferences("install_session", Context.MODE_PRIVATE)
        assertEquals(success, prefs.getString("status", null))
        assertFalse(prefs.contains("id") || prefs.contains("token") || prefs.contains("awaiting_confirmation"))
        assertTrue(shell("pm path " + fixture).contains("package:"))
        await("Success message visible in installer") {
            val root = instrumentation.uiAutomation.rootInActiveWindow ?: return@await false
            root.packageName?.toString() == context.packageName &&
                root.findAccessibilityNodeInfosByText(success).any { it.text?.toString() == success && it.isVisibleToUser }
        }
    }
    private fun requireDisposable() {
        assertEquals("true", InstrumentationRegistry.getArguments().getString("disposableEmulator"))
        assertTrue("Disposable emulator only", Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish"))
        assertEquals("com.goreecloud.apkinstaller", context.packageName)
    }

    @Test fun inboundIntentsAcceptOneGrantedContentUriOnly() {
        val uri = Uri.parse("content://fixture.test/package.apk")
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        assertEquals(uri, IncomingPackage.read(view))
        assertNull(IncomingPackage.read(Intent(view).setDataAndType(Uri.parse("file:///tmp/package.apk"), mime)))
        assertNull(IncomingPackage.read(Intent(view).setDataAndType(uri, "application/octet-stream")))
        assertNull(IncomingPackage.read(Intent(view).setFlags(0)))
        val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        assertEquals(uri, IncomingPackage.read(send))
        val clip = ClipData.newRawUri("fixture", uri).apply { addItem(ClipData.Item(uri)) }
        assertNull(IncomingPackage.read(Intent(send).apply { clipData = clip }))
        assertNull(IncomingPackage.read(Intent(send).setAction(Intent.ACTION_SEND_MULTIPLE)))
    }

    @Test fun systemHeldConfirmationTicketCanBeFoundAndCancelled() {
        val id = 60124
        val token = "fixture-" + SystemClock.elapsedRealtime()
        val next = Intent(context, MainActivity::class.java)
        val first = ConfirmationTicket.create(context, id, token, next)
        try {
            assertEquals(first, ConfirmationTicket.find(context, id, token))
            assertNull(ConfirmationTicket.find(context, id, token + "-different"))
        } finally { ConfirmationTicket.cancel(context, id, token) }
        assertNull(ConfirmationTicket.find(context, id, token))
        // This test does not send a fake confirmation or alter a real installation session.
    }

    @Test fun syntheticApkPermissionDenialCancelAndInstall() {
        requireDisposable()
        assertFalse("Fixture must not be installed initially", shell("pm path " + fixture).contains("package:"))
        val dir = File(context.cacheDir, "test-import").apply { mkdirs() }
        val file = File(dir, "fixture.apk")
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("cat /data/local/tmp/gc-apk-installer-fixture.apk")).use { input ->
            file.outputStream().use { output -> copyBounded(input, output, 2L * 1024 * 1024) }
        }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".test-fixture", file)
        val view = Intent(Intent.ACTION_VIEW).setClass(context, MainActivity::class.java)
            .setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            ActivityScenario.launch<MainActivity>(view).use { scenario ->
                try {
                    var originalTask = -1
                    scenario.onActivity { originalTask = it.taskId }
                    await("Open-with import") { InstallController.state.value.preview?.packageName == fixture }
                    assertTrue(InstallController.state.value.preview!!.receipt.size > 0L)
                    await("installation source denied") { !context.packageManager.canRequestPackageInstalls() }
                    scenario.onActivity { InstallController.install(context) }
                    assertTrue(InstallController.state.value.message.contains("Allow APK Installer"))
                    assertTrue(context.packageManager.packageInstaller.mySessions.isEmpty())
                    checkpoint("Denied source created no session")
                    shell("appops set --user 0 " + context.packageName + " REQUEST_INSTALL_PACKAGES allow")
                    await("installation source allowed") { context.packageManager.canRequestPackageInstalls() }

                    scenario.onActivity { InstallController.install(context) }
                    await("first native confirmation ticket") { InstallController.state.value.pending }
                    scenario.onActivity { assertTrue(InstallController.continueConfirmation(context)) }
                    clickSystemButton("Cancel")
                    await("Android cancellation callback") { !InstallController.state.value.active && !InstallController.state.value.busy &&
                        InstallController.state.value.message.contains("failure or cancellation") }
                    assertFalse(shell("pm path " + fixture).contains("package:"))
                    checkpoint("Cancellation corroborated by package manager")
                    awaitResumed(scenario)

                    // A share import is still inspection-only and does not create an install session.
                    val send = Intent(Intent.ACTION_SEND).setClass(context, MainActivity::class.java).setType(mime)
                        .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    scenario.onActivity { it.startActivity(send) }
                    await("share import") { InstallController.state.value.preview?.packageName == fixture }
                    assertTrue(context.packageManager.packageInstaller.mySessions.isEmpty())
                    checkpoint("Share import created no session")
                    scenario.onActivity { InstallController.install(context) }
                    await("second native confirmation ticket") { InstallController.state.value.pending }
                    scenario.onActivity { assertTrue(InstallController.continueConfirmation(context)) }
                    clickSystemButton("Install")
                    await("Android success callback") {
                        val state = InstallController.state.value
                        !state.active && !state.busy && state.message.contains("successful installation")
                    }
                    assertTrue(shell("pm path " + fixture).contains("package:"))
                    checkpoint("Success corroborated by package manager")
                    returnAfterSuccess(scenario, originalTask)
                    checkpoint("Ready for activity teardown")
                } catch (failure: Throwable) {
                    // Preserve evidence of a functional failure even if scenario.close also fails.
                    checkpoint("Functional test failed: " + failure.javaClass.simpleName)
                    throw failure
                }
            }
            checkpoint("Activity teardown completed")
        } finally {
            file.delete()
        }
    }

    private fun clickSystemButton(label: String) {
        await("Android system " + label + " button") { tryClickSystemButton(label) }
    }

    private fun tryClickSystemButton(label: String): Boolean {
        val allowed = setOf("com.android.packageinstaller", "com.google.android.packageinstaller",
            "com.android.permissioncontroller", "com.google.android.permissioncontroller")
        val root = instrumentation.uiAutomation.rootInActiveWindow ?: return false
        if (root.packageName?.toString() !in allowed) return false
        val matches = root.findAccessibilityNodeInfosByText(label)
        for (node in matches) {
            if (!node.text?.toString().equals(label, ignoreCase = true)) continue
            var current: AccessibilityNodeInfo? = node
            while (current != null) {
                if (current.isEnabled && current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true
                }
                current = current.parent
            }
        }
        return false
    }
}
