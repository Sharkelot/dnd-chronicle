package com.scribegoblin.ui

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.scribegoblin.AppContainer
import com.scribegoblin.export.Exporter
import com.scribegoblin.notes.DndGlossary
import com.scribegoblin.settings.Mode
import com.scribegoblin.settings.SettingsStore
import kotlinx.coroutines.launch
import android.app.ActivityManager
import android.app.Activity
import android.content.Intent
import java.security.KeyStore
import androidx.security.crypto.MasterKey

@Composable
fun SettingsScreen(container: AppContainer, nav: NavController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = container.settings
    val licenseNotice = remember { DndGlossary.load(context.assets).licenseNotice }

    var transcriptionMode by remember { mutableStateOf(settings.transcriptionMode) }
    var notesMode by remember { mutableStateOf(settings.notesMode) }
    var baseUrl by remember { mutableStateOf(settings.cloudBaseUrl) }
    var apiKey by remember { mutableStateOf(settings.cloudApiKey) }
    var transcribeModel by remember { mutableStateOf(settings.cloudTranscribeModel) }
    var chatModel by remember { mutableStateOf(settings.cloudChatModel) }
    var wipeOpen by remember { mutableStateOf(false) }
    var wipeResult by remember { mutableStateOf<String?>(null) }
    var restartAfterWipe by remember { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        uri?.let { target ->
            // Application scope: the export survives rotation and leaving the screen (F-04).
            val appContext = context.applicationContext
            container.appScope.launch {
                runCatching {
                    Exporter.exportLibrary(appContext, container.db, target)
                }.onSuccess {
                    snackbarHostState.showSnackbar("Library export saved")
                }.onFailure { e ->
                    Exporter.deleteDocument(appContext, target)
                    snackbarHostState.showSnackbar("Export failed: ${e.message}")
                }
            }
        }
    }

    fun saveCloud() {
        settings.cloudBaseUrl = baseUrl
        settings.cloudApiKey = apiKey
        settings.cloudTranscribeModel = transcribeModel
        settings.cloudChatModel = chatModel
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }, topBar = { ScribeGoblinTopBar("Settings", nav) }) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text("Transcription", style = MaterialTheme.typography.titleMedium)
            ModeSelector(
                selected = transcriptionMode,
                onSelect = {
                    transcriptionMode = it
                    settings.transcriptionMode = it
                },
            )
            Spacer(Modifier.height(12.dp))

            Text("Notes generation", style = MaterialTheme.typography.titleMedium)
            ModeSelector(
                selected = notesMode,
                onSelect = {
                    notesMode = it
                    settings.notesMode = it
                },
            )
            Text(
                "Local mode needs no API keys and never sends your data anywhere. " +
                    "Cloud mode sends audio/notes to the server you specify below.",
                style = MaterialTheme.typography.bodySmall,
            )

            Spacer(Modifier.height(16.dp))
            Text("Cloud / higher quality (optional)", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = baseUrl,
                onValueChange = { baseUrl = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Base URL (e.g. http://192.168.1.10:8080/v1)") },
                singleLine = true,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("API key") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = transcribeModel,
                onValueChange = { transcribeModel = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Transcription model (default whisper-1)") },
                singleLine = true,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = chatModel,
                onValueChange = { chatModel = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Chat model (default gpt-4o-mini)") },
                singleLine = true,
            )
            Spacer(Modifier.height(8.dp))
            Button(onClick = { saveCloud() }) { Text("Save cloud settings") }

            Spacer(Modifier.height(16.dp))
            Text("On-device models", style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { nav.navigate("models") }) { Text("Open Models screen") }

            Spacer(Modifier.height(16.dp))
            Text("Data", style = MaterialTheme.typography.titleMedium)
            Button(onClick = { exportLauncher.launch("scribe-goblin-library.zip") }) {
                Text("Export library (.zip)")
            }
            Spacer(Modifier.height(8.dp))
            Button(modifier = Modifier.testTag("wipe-all-data"), onClick = { wipeOpen = true }) { Text("Wipe all data") }

            Spacer(Modifier.height(16.dp))
            Text("About / licenses", style = MaterialTheme.typography.titleMedium)
            Text(licenseNotice, modifier = Modifier.testTag("srd-license-notice"), style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
            Text("Scribe Goblin source is licensed under PolyForm Noncommercial 1.0.0. Build your own, do not copy ours.", style = MaterialTheme.typography.bodySmall)
        }
    }

    if (wipeOpen) {
        AlertDialog(
            onDismissRequest = { wipeOpen = false },
            title = { Text("Wipe all data?") },
            text = {
                Text(
                    "This deletes every session, transcript, note, audio file, downloaded " +
                        "model and your cloud settings. This cannot be undone."
                )
            },
            confirmButton = {
                TextButton(modifier = Modifier.testTag("wipe-confirm"), onClick = {
                    wipeOpen = false
                    scope.launch {
                        val cleared = runCatching {
                            container.clearAppDataOverride?.invoke()
                                ?: context.getSystemService(ActivityManager::class.java).clearApplicationUserData()
                        }.getOrDefault(false)
                        if (!cleared) {
                            val failures = mutableListOf<String>()
                            fun wipe(label: String, action: () -> Unit) {
                                runCatching(action).onFailure { failures += "$label (${it.javaClass.simpleName})" }
                            }
                            wipe("database close") { com.scribegoblin.data.ScribeGoblinDatabase.closeForWipe() }
                            wipe("database files") { check(context.deleteDatabase("scribe-goblin.db")) }
                            wipe("encrypted settings") { check(context.deleteSharedPreferences("scribe-goblin-settings")) }
                            wipe("Keystore key") {
                                KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(MasterKey.DEFAULT_MASTER_KEY_ALIAS) }
                            }
                            wipe("files") { check(context.filesDir.deleteRecursively()) }
                            wipe("cache") { check(context.cacheDir.deleteRecursively()) }
                            wipe("no-backup files") { check(context.noBackupFilesDir.deleteRecursively()) }
                            restartAfterWipe = true
                            wipeResult = if (failures.isEmpty()) "Wiped. Restarting the app will finish clearing its state."
                                else "Partially wiped: ${failures.joinToString(", ")}. Restart the app to continue."
                        }
                    }
                }) { Text("Wipe") }
            },
            dismissButton = {
                TextButton(onClick = { wipeOpen = false }) { Text("Cancel") }
            },
        )
    }

    wipeResult?.let { message ->
        AlertDialog(
            onDismissRequest = { wipeResult = null },
            title = { Text("Wipe all data") },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = {
                    wipeResult = null
                    if (restartAfterWipe) {
                        val activity = context as? Activity
                        activity?.packageManager?.getLaunchIntentForPackage(activity.packageName)?.let { launch ->
                            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                            activity.finishAffinity()
                            activity.startActivity(launch)
                        }
                        // The container still holds the closed DB: end this process so the relaunch starts clean.
                        android.os.Process.killProcess(android.os.Process.myPid())
                    }
                }) { Text("OK") }
            },
        )
    }
}

@Composable
private fun ModeSelector(selected: Mode, onSelect: (Mode) -> Unit) {
    Row {
        FilterChip(
            selected = selected == Mode.LOCAL,
            onClick = { onSelect(Mode.LOCAL) },
            label = { Text("Local (on-device)") },
        )
        Spacer(Modifier.width(8.dp))
        FilterChip(
            selected = selected == Mode.CLOUD,
            onClick = { onSelect(Mode.CLOUD) },
            label = { Text("Cloud / higher quality") },
        )
    }
}
