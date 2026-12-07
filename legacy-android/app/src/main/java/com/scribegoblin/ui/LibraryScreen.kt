package com.scribegoblin.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.navigation.NavController
import com.scribegoblin.AppContainer
import com.scribegoblin.data.SessionEntity
import com.scribegoblin.data.STATUS_RECORDING
import com.scribegoblin.record.RecordingService
import com.scribegoblin.util.formatDuration
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun LibraryScreen(container: AppContainer, nav: NavController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val recording by RecordingService.state.collectAsState()
    // null = the DB flow has not emitted yet: loading, distinct from an empty library (D-05).
    val sessions by container.db.sessionDao().observeAll().collectAsState(initial = null)
    var query by rememberSaveable { mutableStateOf("") }
    var firstRunChecked by remember { mutableStateOf(false) }

    // First launch with nothing set up: point the user at the Models screen.
    LaunchedEffect(sessions, firstRunChecked) {
        val list = sessions
        if (!firstRunChecked && list != null && list.isEmpty() &&
            !container.models.voskReady && !container.models.llmReady
        ) {
            firstRunChecked = true
            nav.navigate("models")
        }
    }

    fun createSession() {
        scope.launch {
            val title = "Session " +
                SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
            val id = container.db.sessionDao().insert(
                SessionEntity(
                    title = title,
                    createdAt = System.currentTimeMillis(),
                    status = STATUS_RECORDING,
                ),
            )
            withContext(Dispatchers.Main.immediate) {
                RecordingService.start(context, id)
                nav.navigate("record/$id")
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        if (result[Manifest.permission.RECORD_AUDIO] == true) {
            createSession()
        } else {
            scope.launch {
                snackbarHostState.showSnackbar(
                    "Microphone access is needed to record. Grant it in the permission " +
                        "dialog, or in app settings if you denied it permanently.",
                )
            }
        }
    }

    val filtered = sessions.orEmpty().filter { session ->
        query.isBlank() ||
            session.title.contains(query, ignoreCase = true) ||
            session.notesMarkdown.contains(query, ignoreCase = true)
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            ScribeGoblinTopBar(
                title = "Scribe Goblin",
                actions = {
                    IconButton(onClick = { nav.navigate("models") }) {
                        Icon(Icons.Default.Download, contentDescription = "Models")
                    }
                    IconButton(onClick = { nav.navigate("settings") }) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(modifier = Modifier.testTag("new-session"), onClick = {
                if (recording.active) {
                    nav.navigate("record/${recording.sessionId}")
                    return@FloatingActionButton
                }
                val granted = ContextCompat.checkSelfPermission(
                    context, Manifest.permission.RECORD_AUDIO,
                ) == PackageManager.PERMISSION_GRANTED
                if (granted) {
                    createSession()
                } else {
                    permissionLauncher.launch(
                        arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS),
                    )
                }
            }) {
                Icon(Icons.Default.Add, contentDescription = "New session")
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                label = { Text("Search sessions") },
                placeholder = { Text("Search title or notes") },
                singleLine = true,
            )
            val loaded = sessions
            if (loaded == null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                if (filtered.isEmpty()) {
                    Text(
                        if (loaded.isEmpty()) {
                            "No sessions yet.\nTap + to start recording your first D&D session."
                        } else {
                            "No sessions match \"$query\"."
                        },
                        modifier = Modifier.padding(24.dp),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(filtered, key = { it.id }) { session ->
                        SessionRow(session) { nav.navigate("session/${session.id}") }
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionRow(session: SessionEntity, onClick: () -> Unit) {
    // Clickable M3 card: carries button semantics/role for TalkBack (A-02).
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            Text(session.title, style = MaterialTheme.typography.titleMedium)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(session.createdAt)),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    formatDuration(session.durationMs),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(
                statusLabel(session.status),
                style = MaterialTheme.typography.labelMedium,
                color = if (session.status == "ERROR") {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                },
            )
        }
    }
}
