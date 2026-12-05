package com.goreecloud.apkinstaller

import android.app.PendingIntent
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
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
            if (condition()) return
            SystemClock.sleep(200)
        }
        fail("Timed out: " + label + "; state=" + InstallController.state.value.message)
    }
    private fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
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
        ActivityScenario.launch<MainActivity>(view).use { scenario ->
            await("Open-with import") { InstallController.state.value.preview?.packageName == fixture }
            assertTrue(InstallController.state.value.preview!!.receipt.size > 0L)
            await("installation source denied") { !context.packageManager.canRequestPackageInstalls() }
            scenario.onActivity { InstallController.install(context) }
            assertTrue(InstallController.state.value.message.contains("Allow APK Installer"))
            assertTrue(context.packageManager.packageInstaller.mySessions.isEmpty())
            shell("appops set --user 0 " + context.packageName + " REQUEST_INSTALL_PACKAGES allow")
            await("installation source allowed") { context.packageManager.canRequestPackageInstalls() }

            scenario.onActivity { InstallController.install(context) }
            await("first native confirmation ticket") { InstallController.state.value.pending }
            scenario.onActivity { assertTrue(InstallController.continueConfirmation(context)) }
            clickSystemButton("Cancel")
            await("Android cancellation callback") { !InstallController.state.value.active && !InstallController.state.value.busy &&
                InstallController.state.value.message.contains("failure or cancellation") }
            assertFalse(shell("pm path " + fixture).contains("package:"))

            // A share import is still inspection-only and does not create an install session.
            val send = Intent(Intent.ACTION_SEND).setClass(context, MainActivity::class.java).setType(mime)
                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            scenario.onActivity { it.startActivity(send) }
            await("share import") { InstallController.state.value.preview?.packageName == fixture }
            assertTrue(context.packageManager.packageInstaller.mySessions.isEmpty())
            scenario.onActivity { InstallController.install(context) }
            await("second native confirmation ticket") { InstallController.state.value.pending }
            scenario.onActivity { assertTrue(InstallController.continueConfirmation(context)) }
            clickSystemButton("Install")
            await("Android success callback") { InstallController.state.value.message.contains("successful installation") }
            assertTrue(shell("pm path " + fixture).contains("package:"))
        }
        file.delete()
    }

    @Test fun archiveInventoryNeverCreatesInstallSession() {
        requireDisposable()
        val dir = File(context.cacheDir, "test-import").apply { mkdirs() }
        val file = File(dir, "inventory.zip")
        try {
            ZipOutputStream(file.outputStream()).use { out ->
                for (name in listOf("toc.pb", "splits/base.apk", "splits/config.apk")) {
                    out.putNextEntry(ZipEntry(name))
                    out.write(byteArrayOf(1, 2, 3))
                    out.closeEntry()
                }
            }
            val uri = FileProvider.getUriForFile(context, context.packageName + ".test-fixture", file)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { InstallController.import(context, uri) }
                await("read-only archive inventory") { InstallController.state.value.archive != null }
                val inventory = InstallController.state.value.archive!!.inventory
                assertEquals(ArchiveKind.BUNDLETOOL, inventory.kind)
                assertEquals(2, inventory.apkCandidates)
                assertNull(InstallController.state.value.preview)
                assertTrue(context.packageManager.packageInstaller.mySessions.isEmpty())
                assertTrue(File(context.cacheDir, "apk-stage").listFiles().orEmpty().isEmpty())
                // Even a direct controller install request cannot use an inventory-only import.
                scenario.onActivity { InstallController.install(context) }
                assertTrue(context.packageManager.packageInstaller.mySessions.isEmpty())
                scenario.onActivity { InstallController.clear(context) }
            }
        } finally { file.delete() }
    }

    private fun clickSystemButton(label: String) {
        val allowed = setOf("com.android.packageinstaller", "com.google.android.packageinstaller",
            "com.android.permissioncontroller", "com.google.android.permissioncontroller")
        var clicked = false
        await("Android system " + label + " button") {
            val root = instrumentation.uiAutomation.rootInActiveWindow ?: return@await false
            if (root.packageName?.toString() !in allowed) return@await false
            val matches = root.findAccessibilityNodeInfosByText(label)
            for (node in matches) {
                if (!node.text?.toString().equals(label, ignoreCase = true)) continue
                var current: AccessibilityNodeInfo? = node
                while (current != null) {
                    if (current.isEnabled && current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        clicked = true
                        break
                    }
                    current = current.parent
                }
                if (clicked) break
            }
            clicked
        }
    }
}
