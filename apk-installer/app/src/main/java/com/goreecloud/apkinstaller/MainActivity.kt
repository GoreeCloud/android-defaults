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
import androidx.compose.ui.Modifier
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
                var launchError by remember { mutableStateOf(false) }
                var cancelDialog by remember { mutableStateOf(false) }
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.safeDrawingPadding().fillMaxSize().verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text("APK Installer", style = MaterialTheme.typography.headlineLarge)
                        Text("Inspect first. Install on your terms.", style = MaterialTheme.typography.bodyLarge)
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("Install a package", style = MaterialTheme.typography.titleLarge)
                                Text("APK installation · Read-only archive inventory · Local processing")
                                Button(onClick = { picker.launch(arrayOf("*/*")) },
                                    enabled = !state.busy && !state.active, modifier = Modifier.fillMaxWidth()) { Text("Choose package") }
                            }
                        }
                        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(state.message, style = MaterialTheme.typography.bodyLarge)
                        if (launchError) Text("Cannot open the Android confirmation or settings screen.", color = MaterialTheme.colorScheme.error)
                        state.preview?.let { p ->
                            Card {
                                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text("Package details", style = MaterialTheme.typography.titleLarge)
                                    SelectionContainer {
                                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(p.packageName, style = MaterialTheme.typography.titleMedium)
                                            Text("Version: " + p.version)
                                            Text("Minimum API: " + p.minSdk + " · Target API: " + p.targetSdk)
                                            Text("Size: " + Formatter.formatFileSize(this@MainActivity, p.receipt.size))
                                            Text("SHA-256", style = MaterialTheme.typography.labelLarge)
                                            Text(p.receipt.sha256, style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                    Text("Hash identifies the imported bytes, not publisher trust or malware safety.")
                                    Button(onClick = {
                                        launchError = false
                                        if (!packageManager.canRequestPackageInstalls()) {
                                            InstallController.install(applicationContext)
                                            launchError = runCatching { startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                                Uri.parse("package:" + packageName))) }.isFailure
                                        } else InstallController.install(applicationContext)
                                    }, enabled = !state.busy && !state.active, modifier = Modifier.fillMaxWidth()) { Text("Install") }
                                    OutlinedButton(onClick = { InstallController.clear(applicationContext) },
                                        enabled = !state.busy && !state.active, modifier = Modifier.fillMaxWidth()) { Text("Clear package") }
                                }
                            }
                        }
                        state.archive?.let { a ->
                            Card {
                                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text("Archive inventory", style = MaterialTheme.typography.titleLarge)
                                    Text(a.inventory.kind.label, style = MaterialTheme.typography.titleMedium)
                                    Text("Files: " + a.inventory.fileCount + " · APK candidates: " + a.inventory.apkCandidates)
                                    Text("Archive size: " + Formatter.formatFileSize(this@MainActivity, a.receipt.size))
                                    Text("Declared expanded size: " + Formatter.formatFileSize(this@MainActivity, a.inventory.declaredExpandedBytes))
                                    Text("Format markers: " + a.inventory.markers.joinToString().ifEmpty { "None recognized" })
                                    Text("SHA-256", style = MaterialTheme.typography.labelLarge)
                                    SelectionContainer { Text(a.receipt.sha256, style = MaterialTheme.typography.bodySmall) }
                                    Text("Markers are hints only. Nested packages, actual expanded sizes, signatures and device targeting have not been verified. Nothing was extracted or installed.")
                                    OutlinedButton(onClick = { InstallController.clear(applicationContext) },
                                        modifier = Modifier.fillMaxWidth()) { Text("Clear inventory") }
                                }
                            }
                        }
                        if (state.active) {
                            OutlinedButton(onClick = { InstallController.checkUnresolved(applicationContext) }) { Text("Check session status") }
                            OutlinedButton(onClick = { cancelDialog = true }) { Text("Request cancellation") }
                        }
                        if (cancelDialog) AlertDialog(onDismissRequest = { cancelDialog = false },
                            title = { Text("Request cancellation?") },
                            text = { Text("Only sessions owned by APK Installer are affected. Android determines whether cancellation is possible.") },
                            confirmButton = { TextButton(onClick = { cancelDialog = false; InstallController.requestCancellation(applicationContext) }) { Text("Request cancellation") } },
                            dismissButton = { TextButton(onClick = { cancelDialog = false }) { Text("Keep waiting") } })
                        if (state.pending) Button(onClick = {
                            launchError = !InstallController.continueConfirmation(applicationContext)
                        }, modifier = Modifier.fillMaxWidth()) { Text("Continue to Android confirmation") }
                        if (!state.active && !state.busy && state.preview == null && state.archive == null && state.message != "Choose an APK or package archive to inspect.")
                            OutlinedButton(onClick = { InstallController.clear(applicationContext) }) { Text("Dismiss status") }
                        HorizontalDivider()
                        Text("Development preview · Only single APKs can request installation. Archive inventory is read-only; split selection, full signature analysis, history and advanced modes are not implemented.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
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
