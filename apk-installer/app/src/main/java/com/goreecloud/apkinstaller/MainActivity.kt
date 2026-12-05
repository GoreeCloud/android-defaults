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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.goreecloud.ui.material3.GoreeAccent
import com.goreecloud.ui.material3.GoreeCloudExpressiveTheme

class MainActivity : ComponentActivity() {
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
                                SectionLabel(if (state.active) "INSTALLATION STATUS" else if (state.busy) "INSPECTING" else "PACKAGE REVIEW")
                                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                                Text(state.message, style = MaterialTheme.typography.bodyLarge)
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
                                    DetailLine("Version", p.version)
                                    DetailLine("File size", Formatter.formatFileSize(this@MainActivity, p.receipt.size))
                                    DetailLine("Minimum Android API", p.minSdk.toString())
                                    DetailLine("Target API", p.targetSdk.toString())
                                    HorizontalDivider()
                                    Fingerprint(p.receipt.sha256)
                                    Text("Hash identifies the imported bytes, not publisher trust or malware safety.",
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
                                    OutlinedButton(onClick = { InstallController.checkUnresolved(applicationContext) },
                                        modifier = Modifier.fillMaxWidth()) { Text("Check session status") }
                                    TextButton(onClick = { cancelDialog = true }) { Text("Request cancellation") }
                                }
                                if (idle && state.preview == null && state.archive == null && state.message != "Choose an APK or package archive to inspect.") {
                                    TextButton(onClick = { InstallController.clear(applicationContext) }) { Text("Dismiss status") }
                                }
                                HorizontalDivider()
                                Text("Development preview · Single APK installation only. Archive inventory is read-only; split selection, signature analysis, history and advanced modes are not implemented.",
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
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SelectionContainer { Text(value, style = MaterialTheme.typography.bodyLarge) }
    }
}

@Composable
private fun Fingerprint(hash: String) {
    SectionLabel("SHA-256 FINGERPRINT")
    SelectionContainer { Text(hash, style = MaterialTheme.typography.bodySmall) }
}
