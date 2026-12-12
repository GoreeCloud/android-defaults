package com.goreecloud.apkinstaller

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.goreecloud.ui.material3.GoreeAccent
import com.goreecloud.ui.material3.GoreeCloudExpressiveTheme

class MainActivity : ComponentActivity() {
    private var launchRefresh by mutableIntStateOf(0)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        InstallController.initialize(applicationContext)
        if (savedInstanceState == null) receivePackage(intent)
        setContent {
            GoreeCloudExpressiveTheme(accent = GoreeAccent.Moss) {
                val state by InstallController.state.collectAsState()
                val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) InstallController.import(applicationContext, uri)
                }
                val choosePackage = { picker.launch(arrayOf("*/*")) }
                var launchError by remember { mutableStateOf(false) }
                var cancelDialog by remember { mutableStateOf(false) }
                val idle = !state.busy && !state.active
                val emptyReview = idle && state.preview == null && state.archive == null &&
                    state.message == "Choose an APK or package archive to inspect."
                val terminalResult = idle && state.preview == null && state.archive == null &&
                    (state.message == "Android reported successful installation." ||
                        state.message.startsWith("Android reported installation failure or cancellation"))
                val completedPackage = completedPackageForLaunch(state)
                var openError by remember(completedPackage) { mutableStateOf(false) }
                val canOpen = remember(completedPackage, launchRefresh) {
                    completedPackage?.let { installedAppLaunchIntent(this@MainActivity, it) != null } == true
                }
                val install = {
                    launchError = false
                    if (!packageManager.canRequestPackageInstalls()) {
                        InstallController.install(applicationContext)
                        launchError = runCatching { startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + packageName))) }.isFailure
                    } else InstallController.install(applicationContext)
                }
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().fillMaxHeight()) {
                            Column(Modifier.weight(1f).fillMaxWidth()
                                .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("APK Installer", modifier = Modifier.semantics { heading() },
                                    style = MaterialTheme.typography.headlineMedium)
                                Text("Inspect first. Install on your terms.", style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                HorizontalDivider()
                                SectionLabel(when {
                                    state.active -> "INSTALLATION STATUS"
                                    state.busy -> "INSPECTING"
                                    terminalResult -> "INSTALLATION RESULT"
                                    else -> "PACKAGE REVIEW"
                                })
                                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                                if (terminalResult && state.message == "Android reported successful installation.") {
                                    SuccessfulInstallation(state.message)
                                    if (openError) {
                                        Text("Cannot open this app. It may have been removed, disabled, or restricted by Android.",
                                            color = MaterialTheme.colorScheme.error)
                                    } else if (completedPackage != null && !canOpen) {
                                        Text("No launchable app is available to APK Installer.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                } else {
                                    Text(state.message, style = if (terminalResult) MaterialTheme.typography.titleLarge
                                        else MaterialTheme.typography.bodyLarge,
                                        modifier = if (terminalResult) Modifier.semantics { heading() } else Modifier)
                                }
                                state.subject?.let { submitted ->
                                    HorizontalDivider()
                                    SectionLabel("SUBMITTED PACKAGE")
                                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(submitted.label, style = MaterialTheme.typography.headlineSmall,
                                            modifier = Modifier.semantics { heading() })
                                        SelectionContainer {
                                            Text(submitted.packageName, style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        DetailLine("Requested version", submitted.version)
                                        submitted.versionCode?.let { DetailLine("Requested version code", it.toString()) }
                                        Text("Submitted APK metadata; installed version and signature are not rechecked.",
                                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                if (emptyReview) {
                                    Spacer(Modifier.height(8.dp))
                                    Text("Review before you install", style = MaterialTheme.typography.headlineSmall,
                                        modifier = Modifier.semantics { heading() })
                                    ReviewStep("01", "Choose a package", "Browse device files or a connected document provider.")
                                    ReviewStep("02", "Inspect its details", "Review the package ID, version, size and fingerprint.")
                                    ReviewStep("03", "Decide in Android", "Installation requires your explicit confirmation.")
                                    Text("Inspection runs locally. A file fingerprint does not establish publisher trust.",
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (terminalResult && state.message == "Android reported installation failure or cancellation (status 3).") {
                                    Text("Installation stopped before completion. Choose the package again if you want to retry.",
                                        style = MaterialTheme.typography.bodyMedium)
                                }
                                if (launchError) Text("Cannot open the Android confirmation or settings screen.",
                                    color = MaterialTheme.colorScheme.error)
                                state.preview?.let { p ->
                                    HorizontalDivider()
                                    SectionLabel("IMPORTED PACKAGE")
                                    Text(p.label, modifier = Modifier.semantics { heading() },
                                        style = MaterialTheme.typography.headlineSmall)
                                    SelectionContainer {
                                        Text(p.packageName, style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Text("Application name is supplied by the APK, not verified publisher identity.",
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    DetailLine("Incoming version", p.version)
                                    DetailLine("Incoming version code", p.incomingVersionCode?.toString() ?: "Unavailable")
                                    DetailLine("Installed version", p.installedVersionName ?: "Unavailable")
                                    p.installedVersionCode?.let { DetailLine("Installed version code", it.toString()) }
                                    val relationship = comparePackageVersions(p.incomingVersionCode, p.installedVersionCode)
                                    Text(when (relationship) {
                                        VersionRelationship.NEWER -> "Incoming version code is newer."
                                        VersionRelationship.SAME -> "Version codes match; package contents may differ."
                                        VersionRelationship.OLDER -> "Incoming version code is older. Android may refuse a downgrade."
                                        VersionRelationship.UNAVAILABLE -> "Installed version unavailable at import. The app may be absent or hidden by Android package visibility."
                                    }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("Snapshot at import. Version comparison does not verify signatures or authorize replacement.",
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    DetailLine("File size", Formatter.formatFileSize(this@MainActivity, p.receipt.size))
                                    DeviceMatchReview(p)
                                    HorizontalDivider()
                                    Fingerprint(p.receipt.sha256)
                                    Text("Hash identifies the imported bytes, not publisher trust or malware safety.",
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    PermissionReview(p)
                                    SectionLabel("ANDROID SECURITY CHECKS")
                                    Text("Android may require additional checks before installation. On devices with Google Play Protect, choosing a scan can send app details to Google for security evaluation.",
                                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("APK Installer does not submit the package for an external scan. Review any system prompt and make your own decision. Keep device protections enabled.",
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    TextButton(onClick = { InstallController.clear(applicationContext) },
                                        enabled = idle) { Text("Clear package") }
                                    TextButton(onClick = choosePackage, enabled = idle) { Text("Choose another APK") }
                                }
                        state.archive?.let { a ->
                            SectionLabel("ARCHIVE INVENTORY · READ ONLY")
                            Text(a.inventory.kind.label, style = MaterialTheme.typography.headlineSmall)
                            DetailLine("Files", a.inventory.fileCount.toString())
                            DetailLine("APK candidates", a.inventory.apkCandidates.toString())
                            DetailLine("Archive size", Formatter.formatFileSize(this@MainActivity, a.receipt.size))
                            DetailLine("Declared expansion", Formatter.formatFileSize(this@MainActivity, a.inventory.declaredExpandedBytes))
                            DetailLine("Format markers", a.inventory.markers.joinToString().ifEmpty { "None recognized" })
                            HorizontalDivider()
                            Fingerprint(a.receipt.sha256)
                            Text("Markers are hints only. Nested packages, actual expanded sizes, signatures and device targeting have not been verified. Nothing was extracted or installed.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(onClick = { InstallController.clear(applicationContext) }) { Text("Clear inventory") }
                        }

                                if (state.active) {
                                    Text(if (state.pending) "Your decision is required" else "Waiting for Android",
                                        style = MaterialTheme.typography.titleLarge,
                                        modifier = Modifier.semantics { heading() })
                                    Text(if (state.pending) "Continue to Android, then choose Install or Cancel in the system dialog."
                                        else "Android controls the outcome, including any additional security checks. No second installation is started automatically.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("If a system security prompt appears, review it on your device. APK Installer cannot determine whether a scan is running or has passed.",
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    OutlinedButton(onClick = { InstallController.checkUnresolved(applicationContext) },
                                        modifier = Modifier.fillMaxWidth()) { Text("Check session status") }
                                    TextButton(onClick = { cancelDialog = true }) { Text("Request cancellation") }
                                }
                                if (idle && state.preview == null && state.archive == null && state.message != "Choose an APK or package archive to inspect.") {
                                    TextButton(onClick = { InstallController.clear(applicationContext) }) { Text("Dismiss status") }
                                }
                                HorizontalDivider()
                                if (terminalResult) PreviewLimitations()
                                else Text("Development preview · Single APK installation only. Archive inventory is read-only; split selection, signature analysis, history and advanced modes are not implemented.",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            // One primary action stays reachable without scrolling through the fingerprint.
                            HorizontalDivider()
                            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) {
                                when {
                                    state.pending -> Button(onClick = {
                                        launchError = !InstallController.continueConfirmation(this@MainActivity)
                                    }, modifier = Modifier.fillMaxWidth()) { Text("Continue to Android confirmation") }
                                    state.preview != null && idle -> Button(onClick = install,
                                        modifier = Modifier.fillMaxWidth()) { Text("Install") }
                                    state.active || state.busy -> Text(
                                        if (state.active) "Another package can be chosen after this session ends."
                                        else "Package inspection in progress",
                                        modifier = Modifier.fillMaxWidth(),
                                        textAlign = TextAlign.Center,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    completedPackage != null && canOpen -> {
                                        Button(onClick = {
                                            openError = !openCompletedApp(this@MainActivity, completedPackage)
                                            if (openError) launchRefresh++
                                        }, modifier = Modifier.fillMaxWidth()) { Text("Open") }
                                        OutlinedButton(onClick = choosePackage,
                                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("Choose another package") }
                                    }
                                    else -> Button(onClick = choosePackage, enabled = idle,
                                        modifier = Modifier.fillMaxWidth()) { Text("Choose package") }
                                }
                            }
                        }
                    }
                }
                if (cancelDialog) AlertDialog(onDismissRequest = { cancelDialog = false },
                    title = { Text("Request cancellation?") },
                    text = { Text("Only sessions owned by APK Installer are affected. Android determines whether cancellation is possible.") },
                    confirmButton = { TextButton(onClick = {
                        cancelDialog = false
                        InstallController.requestCancellation(applicationContext)
                    }) { Text("Request cancellation") } },
                    dismissButton = { TextButton(onClick = { cancelDialog = false }) { Text("Keep waiting") } })
            }
        }
    }

    override fun onResume() {
        super.onResume()
        launchRefresh++
        InstallController.refreshInstallPermission(applicationContext)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receivePackage(intent)
    }

    private fun receivePackage(intent: Intent) {
        val uri = runCatching { IncomingPackage.read(intent) }.getOrNull() ?: return
        InstallController.import(applicationContext, uri)
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, modifier = Modifier.semantics { heading() }, style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun DetailLine(name: String, value: String) {
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 280.dp && fontScale <= 1.3f) {
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                Text(name, modifier = Modifier.weight(0.48f),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SelectionContainer(Modifier.weight(0.52f)) {
                    Text(value, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.End,
                        style = MaterialTheme.typography.bodyLarge)
                }
            }
        } else {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SelectionContainer { Text(value, style = MaterialTheme.typography.bodyLarge) }
            }
        }
    }
}

@Composable
private fun ReviewStep(number: String, title: String, description: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.Top) {
        Text(number, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(description, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Fingerprint(hash: String) {
    SectionLabel("SHA-256 FINGERPRINT")
    SelectionContainer { Text(hash, style = MaterialTheme.typography.bodySmall) }
}

@Composable
private fun PermissionReview(preview: PackagePreview) {
    // Expansion is tied to the selected preview; long lists are shown in bounded pages.
    var expanded by remember(preview) { mutableStateOf(false) }
    var limit by remember(preview) { mutableIntStateOf(20) }
    val incoming = preview.incomingPermissions
    val changes = comparePermissionRequests(incoming, preview.installedPermissions)
    HorizontalDivider()
    SectionLabel("REQUESTED PERMISSIONS")
    DetailLine("Incoming requests", incoming?.size?.toString() ?: "Unavailable")
    if (changes == null) {
        Text("Comparison unavailable: installed package visibility or complete permission metadata is missing.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        DetailLine("Added requests", changes.added.size.toString())
        DetailLine("Removed requests", changes.removed.size.toString())
    }
    Text("Android-reported requests at import, not runtime grants, actual behavior or a safety verdict.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (incoming != null) {
        val rows = remember(preview) {
            val added = changes?.added?.toSet().orEmpty()
            incoming.map { name -> (if (name in added) "Added request" else "Requested") to name } +
                changes?.removed.orEmpty().map { "Removed request" to it }
        }
        if (rows.isNotEmpty()) {
            TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "Hide permission names" else "Review permission names")
            }
            if (expanded) {
                rows.take(limit).forEach { (kind, name) ->
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(kind, style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        SelectionContainer { Text(name, style = MaterialTheme.typography.bodyMedium) }
                    }
                }
                if (limit < rows.size) {
                    TextButton(onClick = { limit += 20 }) { Text("Show more permission names") }
                }
            }
        }
    }
}

@Composable
private fun DeviceMatchReview(preview: PackagePreview) {
    val sdk = android.os.Build.VERSION.SDK_INT
    val abis = android.os.Build.SUPPORTED_ABIS.toList()
    HorizontalDivider()
    SectionLabel("DEVICE COMPATIBILITY")
    DetailLine("Device Android API", sdk.toString())
    DetailLine("Minimum Android API", preview.minSdk.toString())
    DetailLine("Target API", preview.targetSdk.toString())
    Text(if (preview.minSdk <= sdk) "Minimum Android API requirement met." else "Minimum Android API requirement not met.",
        style = MaterialTheme.typography.bodySmall)
    DetailLine("Device architectures", abis.joinToString().ifEmpty { "Unavailable" })
    DetailLine("APK architecture hints", preview.nativeAbis?.joinToString()?.ifEmpty { "None in standard library paths" } ?: "Unavailable")
    Text(when (compareDeviceAbis(preview.nativeAbis, abis)) {
        AbiMatch.NO_STANDARD_LIBRARIES -> "No standard native libraries found; other native code may exist."
        AbiMatch.OVERLAP -> "At least one standard library architecture matches this device."
        AbiMatch.NO_OVERLAP -> "No matching standard library architecture found. Android may reject installation."
        AbiMatch.UNAVAILABLE -> "Architecture comparison unavailable."
    }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text("Path-based hints only. Native binaries, required features, splits, signatures and Android policy are not verified here.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** The visual mark reflects the recorded Android callback only, not app trust. */
@Composable
private fun SuccessfulInstallation(message: String) {
    val ink = MaterialTheme.colorScheme.onPrimaryContainer
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.Top) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(48.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(26.dp)) {
                    val stroke = 2.5.dp.toPx()
                    val mid = Offset(size.width * 0.42f, size.height * 0.70f)
                    drawLine(ink, Offset(size.width * 0.19f, size.height * 0.48f), mid,
                        strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(ink, mid, Offset(size.width * 0.82f, size.height * 0.28f),
                        strokeWidth = stroke, cap = StrokeCap.Round)
                }
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Installation complete", style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() }, color = MaterialTheme.colorScheme.primary)
            Text(message, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PreviewLimitations() {
    var expanded by remember { mutableStateOf(false) }
    Text("Development preview · Single APK installation only.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    TextButton(onClick = { expanded = !expanded }) {
        Text(if (expanded) "Hide preview limitations" else "View preview limitations")
    }
    if (expanded) {
        Text("Archive inventory is read-only; split selection, signature analysis, history and advanced modes are not implemented.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
