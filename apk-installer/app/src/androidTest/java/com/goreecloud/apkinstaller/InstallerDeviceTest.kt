package com.goreecloud.apkinstaller

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import java.io.File
import java.util.ArrayDeque
import java.util.concurrent.FutureTask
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
            if (condition()) {
                checkpoint(label)
                return
            }
            SystemClock.sleep(200)
        }
        checkpoint("Timeout lifecycle: " + lifecycleSummary())
        fail("Timed out: " + label + "; state=" + InstallController.state.value.message)
    }
    // Only fixed synthetic test-stage labels are emitted, never URI or session tokens.
    private fun checkpoint(label: String) {
        instrumentation.sendStatus(2, Bundle().apply { putString("stream", "\nGC_APK_CHECKPOINT: $label\n") })
    }

    private fun <T> main(block: () -> T): T {
        val task = FutureTask<T> { block() }
        instrumentation.runOnMainSync(task)
        return task.get()
    }

    // Observe all installer activity instances, rather than binding the multi-activity
    // workflow to the original ActivityScenario. Queries must run on the main thread.
    private fun activities(stage: Stage): List<MainActivity> =
        ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(stage).filterIsInstance<MainActivity>()

    private fun resumed(): Boolean = main {
        activities(Stage.RESUMED).any { !it.isFinishing && !it.isDestroyed }
    }

    private val power: PowerManager get() = context.getSystemService(PowerManager::class.java)
    private val keyguard: KeyguardManager get() = context.getSystemService(KeyguardManager::class.java)

    // Prepare the fresh, unsecured disposable CI emulator before starting any
    // package session. Never dismiss a credential-protected lock or a consent UI.
    private fun prepareInteractiveDisplay() {
        requireDisposable()
        assertFalse("CI must not use a credential-protected device", keyguard.isDeviceSecure)
        assertTrue("No install sessions during display setup", context.packageManager.packageInstaller.mySessions.isEmpty())
        checkpoint("Initial display interactive=" + power.isInteractive + "; keyguardLocked=" + keyguard.isKeyguardLocked)
        shell("svc power stayon true")
        if (!power.isInteractive) shell("input keyevent KEYCODE_WAKEUP")
        await("Disposable display interactive") { power.isInteractive }
        if (keyguard.isKeyguardLocked) {
            assertFalse("Refusing secure keyguard dismissal", keyguard.isDeviceSecure)
            shell("wm dismiss-keyguard")
        }
        await("Disposable keyguard not showing") { !keyguard.isKeyguardLocked && power.isInteractive }
    }

    // WindowManager's focused window is independent of accessibility's active
    // root. These diagnostics are restricted to synthetic disposable fixtures.
    private fun focusedWindowTitle(): String? {
        requireDisposable()
        val lines = shell("dumpsys window windows").lineSequence()
            .filter { it.trimStart().startsWith("mCurrentFocus=") }.take(2).toList()
        if (lines.size != 1) return null
        val title = Regex("mCurrentFocus=Window\\{[0-9a-fA-F]+ u[0-9]+ ([^}]+)\\}")
            .find(lines.single())?.groupValues?.get(1) ?: return null
        return title.takeIf { it.length in 1..160 && it.all { c ->
            c.isLetterOrDigit() || c in " ._/-:$"
        } }
    }

    // Collapse only a positively identified notification shade on the fresh
    // disposable device before an install session. Never interact with an
    // unknown system window, keyguard, permission dialog or native confirmation.
    private fun collapseVerifiedNotificationShade() {
        requireDisposable()
        if (keyguard.isKeyguardLocked || keyguard.isDeviceSecure || !power.isInteractive) return
        if (InstallController.state.value.active ||
            context.packageManager.packageInstaller.mySessions.isNotEmpty()) return
        val focused = instrumentation.uiAutomation.windows.filter { it.isFocused }
        if (focused.size != 1 || focused.single().type != AccessibilityWindowInfo.TYPE_SYSTEM ||
            focused.single().root?.packageName?.toString() != "com.android.systemui") return
        if (focusedWindowTitle() != "NotificationShade") return
        checkpoint("Verified SystemUI notification shade before submission; collapsing shade only")
        shell("cmd statusbar collapse")
        await("Notification shade no longer focused", 10000L) {
            focusedWindowTitle() != null && focusedWindowTitle() != "NotificationShade"
        }
    }

    // Diagnostics only: never use these labels to click, dismiss or authorize.
    private fun displayFocusEvidence(): String {
        requireDisposable()
        return runCatching {
            ParcelFileDescriptor.AutoCloseInputStream(
                instrumentation.uiAutomation.executeShellCommand("dumpsys window displays")
            ).use { input ->
                val data = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (n == 0 || data.size() + n > 524288) return@use "unavailable"
                    data.write(buffer, 0, n)
                }
                FocusDiagnostics.dump(data.toString("UTF-8"))
            }
        }.getOrDefault("unavailable")
    }

    private fun focusedSystemEvidence(): String {
        requireDisposable()
        return runCatching {
            val windows = instrumentation.uiAutomation.windows.filter { it.isFocused }
            val window = windows.singleOrNull() ?: return@runCatching "unavailable"
            val root = window.root ?: return@runCatching "unavailable"
            if (window.type != AccessibilityWindowInfo.TYPE_SYSTEM ||
                root.packageName?.toString() !in setOf("android", "com.android.systemui")) {
                return@runCatching "not-system"
            }
            val labels = sortedSetOf<String>()
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            var count = 0
            while (queue.isNotEmpty() && count < 128) {
                val node = queue.removeFirst()
                count++
                if (node.packageName?.toString() !in setOf("android", "com.android.systemui")) continue
                FocusDiagnostics.label(node.text?.toString())?.let(labels::add)
                FocusDiagnostics.label(node.contentDescription?.toString())?.let(labels::add)
                for (i in 0 until node.childCount) {
                    if (count + queue.size >= 128) break
                    node.getChild(i)?.let(queue::addLast)
                }
            }
            "title=" + FocusDiagnostics.title(window.title?.toString()) +
                ":labels=" + labels.joinToString(",")
        }.getOrDefault("unavailable")
    }

    private fun lifecycleSummary(): String {
        requireDisposable()
        val counts = main {
            Stage.values().joinToString(",") { stage -> stage.name + "=" + activities(stage).size }
        }
        val owner = instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString()
        val category = when {
            owner == context.packageName -> "installer"
            owner in systemInstallers -> "android-installer"
            owner == null -> "unavailable"
            else -> "other"
        }
        val focusedActivity = main { activities(Stage.RESUMED).any { !it.isFinishing && !it.isDestroyed && it.hasWindowFocus() } }
        val windows = instrumentation.uiAutomation.windows.take(32).joinToString(",") { window ->
            val kind = when (window.root?.packageName?.toString()) {
                context.packageName -> "installer"
                in systemInstallers -> "android-installer"
                null -> "unavailable"
                else -> "other"
            }
            val packageName = window.root?.packageName?.toString()?.takeIf {
                it.length <= 160 && it.matches(Regex("[A-Za-z0-9_.]+"))
            } ?: "unavailable"
            kind + ":package=" + packageName + ":type=" + window.type +
                ":focused=" + window.isFocused + ":active=" + window.isActive
        }
        return counts + "; foreground=" + category + "; activityFocus=" + focusedActivity +
            "; interactive=" + power.isInteractive + "; keyguardLocked=" + keyguard.isKeyguardLocked +
            "; wmFocus=" + FocusDiagnostics.title(focusedWindowTitle()) + "; displayFocus=" + displayFocusEvidence() +
            "; systemEvidence=" + focusedSystemEvidence() + "; windows=" + windows
    }

    private fun awaitResumed() {
        await("Installer activity resumed") { resumed() }
    }

    // Accessibility's active window may track the most recently touched overlay,
    // not the focused application window. Require a unique focused application
    // window AND actual Activity window focus; never substitute an arbitrary root.
    private fun focusedInstallerRoot(): AccessibilityNodeInfo? {
        val windows = instrumentation.uiAutomation.windows
        if (windows.size > 32) return null
        val focused = windows.filter { it.isFocused }
        if (focused.size != 1 || focused.single().type != AccessibilityWindowInfo.TYPE_APPLICATION) return null
        return focused.single().root?.takeIf { it.packageName?.toString() == context.packageName }
    }

    private fun installerFocused(): Boolean =
        main { activities(Stage.RESUMED).any { !it.isFinishing && !it.isDestroyed && it.hasWindowFocus() } } &&
            focusedInstallerRoot() != null

    // Model a normal launcher selection on the disposable emulator only. No task
    // clearing, permission grant, system dialog dismissal or consent automation here.
    private fun ensureFocusedInstaller(reason: String) {
        requireDisposable()
        assertTrue("Display must remain interactive", power.isInteractive)
        assertFalse("Keyguard must not cover the installer", keyguard.isKeyguardLocked)
        val deadline = SystemClock.elapsedRealtime() + 5000L
        while (!installerFocused() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(200)
        if (!installerFocused()) {
            checkpoint("Before explicit installer launcher return: " + lifecycleSummary())
            collapseVerifiedNotificationShade()
            val result = shell("am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n " +
                context.packageName + "/.MainActivity")
            assertFalse("Explicit launcher return failed", result.contains("Error:", ignoreCase = true))
            checkpoint("After explicit installer launcher return: " + lifecycleSummary())
        }
        await(reason) { installerFocused() }
    }

    private fun continueFromFocusedInstaller() {
        assertTrue("A genuine pending ticket is required", InstallController.state.value.pending)
        ensureFocusedInstaller("Installer window focused before confirmation")
        assertTrue("Pending ticket must survive launcher return", InstallController.state.value.pending)
        onResumedActivity {
            assertTrue("Confirmation must originate from a focused installer", it.hasWindowFocus())
            assertTrue(InstallController.continueConfirmation(it))
        }
    }

    // Compose virtual nodes may not implement platform text search. Traverse the
    // bounded live accessibility tree instead; require visible exact UI text.
    private fun visibleStatus(label: String): Boolean {
        if (!installerFocused()) return false
        val root = focusedInstallerRoot() ?: return false
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 512) {
            val node = queue.removeFirst()
            visited++
            if (node.packageName?.toString() != context.packageName) continue
            if (node.isVisibleToUser && (node.text?.toString() == label ||
                    node.contentDescription?.toString() == label)) return true
            for (i in 0 until node.childCount) {
                if (visited + queue.size >= 512) break
                node.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return false
    }

    private fun onResumedActivity(block: (MainActivity) -> Unit) {
        awaitResumed()
        main {
            val current = activities(Stage.RESUMED).filter { !it.isFinishing && !it.isDestroyed }
            assertEquals("Exactly one resumed installer activity required", 1, current.size)
            block(current.single())
        }
    }

    // All MainActivity instances are owned by this fresh disposable test; never
    // finish Android's installer UI or another application.
    private fun finishTestActivities() {
        requireDisposable()
        main {
            Stage.values().filter { it != Stage.DESTROYED }.flatMap { activities(it) }
                .distinct().filter { !it.isFinishing && !it.isDestroyed }.forEach { it.finish() }
        }
        await("Installer activity teardown") {
            main { Stage.values().filter { it != Stage.DESTROYED }.all { activities(it).isEmpty() } }
        }
    }

    // Only after the real callback and package-manager proof: observe natural return
    // or model a normal launcher selection. No task clearing or forced foreground
    // behavior in production. Require the real foreground UI and persistent result.
    // Only operate the explicit Open action in the focused installer window.
    private fun clickOpenAction(): Boolean {
        if (!installerFocused()) return false
        val root = focusedInstallerRoot() ?: return false
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited++ < 512) {
            val node = queue.removeFirst()
            if (node.packageName?.toString() != context.packageName) continue
            if (node.isVisibleToUser && node.text?.toString() == "Open") {
                var parent: AccessibilityNodeInfo? = node
                repeat(8) {
                    val current = parent ?: return false
                    if (current.packageName?.toString() != context.packageName) return false
                    if (current.isEnabled && current.isClickable && current.isVisibleToUser) {
                        return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    }
                    parent = current.parent
                }
                return false
            }
            for (i in 0 until node.childCount) {
                if (visited + queue.size >= 512) break
                node.getChild(i)?.let(queue::addLast)
            }
        }
        return false
    }

    private fun qualifyOpenAction(file: File, uri: Uri) {
        requireDisposable()
        val launchFixture = "com.goreecloud.apkinstaller.launchfixture"
        assertFalse(shell("pm path " + launchFixture).contains("package:"))
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
            "cat /data/local/tmp/gc-apk-installer-launch-fixture.apk")).use { input ->
            file.outputStream().use { output -> copyBounded(input, output, 2L * 1024 * 1024) }
        }
        val view = Intent(Intent.ACTION_VIEW).setClass(context, MainActivity::class.java)
            .setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        onResumedActivity { it.startActivity(view) }
        await("Launchable fixture inspected") { InstallController.state.value.preview?.packageName == launchFixture }
        assertTrue(context.packageManager.packageInstaller.mySessions.isEmpty())
        ensureFocusedInstaller("Installer focused before launch fixture submission")
        onResumedActivity { InstallController.install(context) }
        await("Launch fixture native confirmation ticket") { InstallController.state.value.pending }
        continueFromFocusedInstaller()
        clickSystemButton("Install")
        await("Launch fixture Android success callback") {
            val state = InstallController.state.value
            completedPackageForLaunch(state) == launchFixture
        }
        assertTrue(shell("pm path " + launchFixture).contains("package:"))
        // Do not click Android's Open; use Done or an ordinary launcher return.
        val deadline = SystemClock.elapsedRealtime() + 5000L
        var dismissed = false
        while (!resumed() && SystemClock.elapsedRealtime() < deadline) {
            if (!dismissed) dismissed = tryClickSystemButton("Done")
            SystemClock.sleep(200)
        }
        ensureFocusedInstaller("Installer focused before explicit Open")
        await("Open and alternative intake visible") {
            visibleStatus("Open") && visibleStatus("Choose another package")
        }
        assertTrue("No outstanding session before Open", context.packageManager.packageInstaller.mySessions.isEmpty())
        assertTrue("Explicit installer Open action", clickOpenAction())
        await("Newly installed fixture visibly launched") {
            val root = instrumentation.uiAutomation.rootInActiveWindow
            root?.packageName?.toString() == launchFixture &&
                root.findAccessibilityNodeInfosByText("GoreeCloud launch fixture opened")
                    .any { it.isVisibleToUser && it.packageName?.toString() == launchFixture &&
                        it.text?.toString() == "GoreeCloud launch fixture opened" }
        }
        assertEquals(launchFixture, completedPackageForLaunch(InstallController.state.value))
        ensureFocusedInstaller("Installer returned with successful launch result")
        await("Open remains visible after return") { visibleStatus("Open") }
        onResumedActivity { InstallController.clear(context) }
        assertNull(completedPackageForLaunch(InstallController.state.value))
        checkpoint("Open action launched exact newly installed fixture and retained completion")
    }

    private fun returnAfterSuccess() {
        requireDisposable()
        val deadline = SystemClock.elapsedRealtime() + 5000L
        var dismissed = false
        while (!resumed() && SystemClock.elapsedRealtime() < deadline) {
            if (!dismissed) dismissed = tryClickSystemButton("Done")
            SystemClock.sleep(200)
        }
        if (resumed()) {
            checkpoint(if (dismissed) "Returned after system Done" else "Returned automatically")
        } else {
            checkpoint("Before launcher return: " + lifecycleSummary())
            val result = shell("am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n " +
                context.packageName + "/.MainActivity")
            assertFalse("Explicit launcher return failed", result.contains("Error:", ignoreCase = true))
            checkpoint("After launcher return: " + lifecycleSummary())
            awaitResumed()
        }
        ensureFocusedInstaller("Installer window focused after success")
        onResumedActivity { assertFalse("Returned activity must not be finishing", it.isFinishing) }
        val success = "Android reported successful installation."
        await("No outstanding installer sessions after return") { context.packageManager.packageInstaller.mySessions.isEmpty() }
        val state = InstallController.state.value
        assertEquals(success, state.message)
        assertFalse(state.active || state.busy || state.pending)
        assertNull(state.preview)
        assertEquals(fixture, state.subject?.packageName)
        assertEquals("APK Installer QA Fixture", state.subject?.label)
        assertEquals("1.0", state.subject?.version)
        assertEquals(1L, state.subject?.versionCode)
        val prefs = context.getSharedPreferences("install_session", Context.MODE_PRIVATE)
        assertEquals(success, prefs.getString("status", null))
        assertEquals(fixture, prefs.getString("submitted_package", null))
        assertEquals("1.0", prefs.getString("submitted_version", null))
        assertEquals(1L, prefs.getLong("submitted_code", -1L))
        assertFalse(prefs.contains("id") || prefs.contains("token") || prefs.contains("awaiting_confirmation"))
        assertTrue(shell("pm path " + fixture).contains("package:"))
        await("Success message visible in installer") { visibleStatus(success) }
        await("Compact completion heading visible") { visibleStatus("Installation complete") }
        // The existing signed fixture is data-only and has no launch activity.
        assertEquals(fixture, completedPackageForLaunch(state))
        assertNull(installedAppLaunchIntent(context, fixture))
        assertFalse("Non-launchable fixture must not offer Open", visibleStatus("Open"))
        assertTrue("Choose package remains available", visibleStatus("Choose package"))
        checkpoint("Non-launchable installed fixture has no Open action")

    }
    private fun requireDisposable() {
        assertEquals("true", InstrumentationRegistry.getArguments().getString("disposableEmulator"))
        assertTrue("Disposable emulator only", Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish"))
        assertEquals("com.goreecloud.apkinstaller", context.packageName)
    }

    @Test fun inboundIntentsAcceptOneGrantedContentUriOnly() {
        val subject = requireNotNull(SubmissionSubject.from(fixture, "Fixture", "1.0", 1))
        val success = ScreenState(message = "Android reported successful installation.", subject = subject)
        assertEquals(fixture, completedPackageForLaunch(success))
        assertNull(completedPackageForLaunch(success.copy(active = true)))
        assertNull(completedPackageForLaunch(success.copy(busy = true)))
        assertNull(completedPackageForLaunch(success.copy(pending = true)))
        assertNull(completedPackageForLaunch(success.copy(subject = null)))
        assertNull(completedPackageForLaunch(success.copy(message = "Android reported installation failure or cancellation (status 3).")))
        // Platform positive resolver control using the installer's own known launcher.
        assertEquals(context.packageName, installedAppLaunchIntent(context, context.packageName)?.component?.packageName)
        assertNull(installedAppLaunchIntent(context, "com.goreecloud.apkinstaller.absentfixture"))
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
        var primaryFailure: Throwable? = null
        val automation = instrumentation.uiAutomation
        val originalFlags = automation.serviceInfo.flags
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = originalFlags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            prepareInteractiveDisplay()
            assertFalse("Fresh test must not have a resumed installer", resumed())
            context.startActivity(view)
            awaitResumed()
            await("Open-with import") { InstallController.state.value.preview?.packageName == fixture }
            assertTrue(InstallController.state.value.preview!!.receipt.size > 0L)
            val inspected = InstallController.state.value.preview!!
            assertEquals(emptyList<String>(), inspected.incomingPermissions)
            assertNull("Uninstalled fixture has no installed snapshot", inspected.installedPermissions)
            assertNull(comparePermissionRequests(inspected.incomingPermissions, inspected.installedPermissions))
            checkpoint("Inert fixture reports no requests and unavailable installed snapshot")

            ensureFocusedInstaller("Installer focused before permission-denial test")
            await("installation source denied") { !context.packageManager.canRequestPackageInstalls() }
            onResumedActivity { InstallController.install(context) }
            assertTrue(InstallController.state.value.message.contains("Allow APK Installer"))
            assertTrue(context.packageManager.packageInstaller.mySessions.isEmpty())
            checkpoint("Denied source created no session")
            shell("appops set --user 0 " + context.packageName + " REQUEST_INSTALL_PACKAGES allow")
            await("installation source allowed") { context.packageManager.canRequestPackageInstalls() }
            val previewAfterDenial = InstallController.state.value.preview
            onResumedActivity { InstallController.refreshInstallPermission(context) }
            assertTrue(InstallController.state.value.message.startsWith("Installation source allowed."))
            assertEquals(previewAfterDenial, InstallController.state.value.preview)
            assertFalse(InstallController.state.value.active || InstallController.state.value.busy)
            assertTrue(context.packageManager.packageInstaller.mySessions.isEmpty())
            checkpoint("Permission refresh preserved preview and created no session")

            ensureFocusedInstaller("Installer focused before first submission")
            onResumedActivity { InstallController.install(context) }
            await("first native confirmation ticket") { InstallController.state.value.pending }
            continueFromFocusedInstaller()
            clickSystemButton("Cancel")
            await("Android cancellation callback") { !InstallController.state.value.active && !InstallController.state.value.busy &&
                InstallController.state.value.message.contains("failure or cancellation") }
            assertFalse(shell("pm path " + fixture).contains("package:"))
            assertEquals(fixture, InstallController.state.value.subject?.packageName)
            checkpoint("Cancellation corroborated by package manager")
            awaitResumed()

            // A share import is still inspection-only and does not create an install session.
            val send = Intent(Intent.ACTION_SEND).setClass(context, MainActivity::class.java).setType(mime)
                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            onResumedActivity { it.startActivity(send) }
            await("share import") { InstallController.state.value.preview?.packageName == fixture }
            assertTrue(context.packageManager.packageInstaller.mySessions.isEmpty())
            checkpoint("Share import created no session")
            ensureFocusedInstaller("Installer focused before second submission")
            onResumedActivity { InstallController.install(context) }
            await("second native confirmation ticket") { InstallController.state.value.pending }
            continueFromFocusedInstaller()
            clickSystemButton("Install")
            await("Android success callback") {
                val state = InstallController.state.value
                !state.active && !state.busy && state.message.contains("successful installation")
            }
            assertTrue(shell("pm path " + fixture).contains("package:"))
            checkpoint("Success corroborated by package manager")
            returnAfterSuccess()
            // Exercise dismissal while the actual successful submission is still present.
            assertEquals(fixture, InstallController.state.value.subject?.packageName)
            onResumedActivity { InstallController.clear(context) }
            assertNull(InstallController.state.value.subject)
            val cleared = context.getSharedPreferences("install_session", Context.MODE_PRIVATE)
            assertFalse(listOf("submitted_package", "submitted_label", "submitted_version", "submitted_code").any(cleared::contains))
            assertFalse(cleared.contains("status"))
            checkpoint("Successful submission record dismissed and removed")
            qualifyOpenAction(file, uri)
            checkpoint("Ready for activity teardown")
        } catch (failure: Throwable) {
            primaryFailure = failure
            checkpoint("Functional test failed: " + failure.javaClass.simpleName)
            throw failure
        } finally {
            try {
                // On a failed test only, abandon the disposable test's own sessions.
                // Keep the original failure; do not manufacture a success callback.
                if (primaryFailure != null && InstallController.state.value.active) {
                    requireDisposable()
                    main { InstallController.requestCancellation(context) }
                    await("Failed-test owned session cleanup") { context.packageManager.packageInstaller.mySessions.isEmpty() }
                }
            } catch (cleanup: Throwable) {
                val primary = primaryFailure
                if (primary != null) primary.addSuppressed(cleanup) else throw cleanup
            }
            try {
                finishTestActivities()
            } catch (cleanup: Throwable) {
                val primary = primaryFailure
                if (primary != null) primary.addSuppressed(cleanup) else throw cleanup
            } finally {
                try {
                    automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
                } finally {
                    file.delete()
                }
            }
        }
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
                assertNull(InstallController.state.value.subject)
                val p = context.getSharedPreferences("install_session", Context.MODE_PRIVATE)
                assertFalse(listOf("submitted_package", "submitted_label", "submitted_version", "submitted_code").any(p::contains))
            }
        } finally { file.delete() }
    }

    private fun clickSystemButton(label: String) {
        await("Android system " + label + " button") { tryClickSystemButton(label) }
    }

    private val systemInstallers = setOf("com.android.packageinstaller", "com.google.android.packageinstaller",
        "com.android.permissioncontroller", "com.google.android.permissioncontroller")

    private fun tryClickSystemButton(label: String): Boolean {
        val root = instrumentation.uiAutomation.rootInActiveWindow ?: return false
        if (root.packageName?.toString() !in systemInstallers) return false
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
