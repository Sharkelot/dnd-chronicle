package com.scribegoblin.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.scribegoblin.AppContainer
import com.scribegoblin.data.PlayerNoteEntity
import com.scribegoblin.data.SegmentEntity
import com.scribegoblin.data.SessionEntity
import com.scribegoblin.data.STATUS_ERROR
import com.scribegoblin.data.STATUS_GENERATING
import com.scribegoblin.data.STATUS_RECORDING
import com.scribegoblin.data.STATUS_TRANSCRIBING
import com.scribegoblin.export.Exporter
import com.scribegoblin.notes.DndGlossary
import com.scribegoblin.record.RecordingService
import com.scribegoblin.settings.Mode
import com.scribegoblin.transcribe.TranscriptionService
import com.scribegoblin.util.formatHms
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SessionDetailScreen(container: AppContainer, sessionId: Long, nav: NavController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // null = still loading; empty Optional = session deleted (only then leave the screen).
    val sessionState by remember(sessionId) {
        container.db.sessionDao().observeById(sessionId).map { java.util.Optional.ofNullable(it) }
    }.collectAsState(initial = null)
    val session = sessionState?.orElse(null)
    val segments by container.db.segmentDao().observeBySession(sessionId).collectAsState(initial = emptyList())
    val players by container.db.playerNoteDao().observeBySession(sessionId).collectAsState(initial = emptyList())
    val settings = container.settings
    val models = container.models
    val recording by RecordingService.state.collectAsState()

    var renameOpen by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf("") }
    var deleteOpen by remember { mutableStateOf(false) }
    var modelBlock by remember { mutableStateOf<String?>(null) }
    var tab by remember { mutableStateOf(0) }
    // rememberSaveable keyed by session id: unsaved edits survive activity recreation (F-02).
    var participantsText by rememberSaveable(sessionId) { mutableStateOf("") }
    var participantsLoaded by rememberSaveable(sessionId) { mutableStateOf(false) }
    LaunchedEffect(session?.id) {
        if (!participantsLoaded && session != null) {
            participantsText = session.participants
            participantsLoaded = true
        }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        uri?.let { target ->
            // Application scope: the export survives rotation and leaving the screen (F-04).
            val appContext = context.applicationContext
            container.appScope.launch {
                runCatching {
                    Exporter.exportSession(appContext, container.db, sessionId, target, includeAudio = true)
                }.onSuccess {
                    snackbarHostState.showSnackbar("Export saved")
                }.onFailure { e ->
                    Exporter.deleteDocument(appContext, target)
                    snackbarHostState.showSnackbar("Export failed: ${e.message}")
                }
            }
        }
    }

    val current = session
    if (current == null) {
        if (sessionState != null) LaunchedEffect(Unit) { nav.popBackStack() }
        // Still loading from the DB: show progress instead of a blank frame (D-03).
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    val transcriptionReady = when (settings.transcriptionMode) {
        Mode.LOCAL -> models.voskReady
        Mode.CLOUD -> settings.cloudConfigured()
    }
    val notesReady = when (settings.notesMode) {
        Mode.LOCAL -> models.llmReady
        Mode.CLOUD -> settings.cloudConfigured()
    }
    val busy = current.status == STATUS_TRANSCRIBING || current.status == STATUS_GENERATING
    val transcribedCount = segments.count { it.transcript != null }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopBarWithActions(current.title, nav, onRename = {
                renameText = current.title
                renameOpen = true
            }, onExport = {
                exportLauncher.launch("${current.title}.zip")
            }, canDelete = !busy && current.status != STATUS_RECORDING &&
                !(recording.active && recording.sessionId == sessionId) && !TranscriptionService.isRunning,
                onDelete = { deleteOpen = true })
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(12.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(statusLabel(current.status), style = MaterialTheme.typography.titleSmall)
                if (current.status == STATUS_TRANSCRIBING && segments.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "$transcribedCount / ${segments.size} segments",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (busy) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    LinearProgressIndicator(modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = { TranscriptionService.cancel(context) }) { Text("Cancel") }
                }
            }
            if (current.status == STATUS_ERROR && !current.errorMessage.isNullOrBlank()) {
                Text(
                    current.errorMessage!!,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
                if (current.errorMessage!!.contains("Local notes could not run") ||
                    current.errorMessage!!.contains("notes model could not start")
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { TranscriptionService.start(context, sessionId) }) { Text("Retry") }
                        TextButton(onClick = { nav.navigate("models") }) { Text("Download model again") }
                        TextButton(onClick = { nav.navigate("settings") }) { Text("Switch to Cloud") }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    modifier = Modifier.testTag("transcribe"),
                    enabled = !busy,
                    onClick = {
                        if (transcriptionReady) {
                            TranscriptionService.start(context, sessionId)
                        } else {
                            modelBlock = if (settings.transcriptionMode == Mode.LOCAL) {
                                "The on-device speech model is not downloaded yet."
                            } else {
                                "Cloud transcription needs a base URL and API key in Settings."
                            }
                        }
                    },
                ) { Text("Transcribe") }
                Button(
                    modifier = Modifier.testTag("generate-notes"),
                    enabled = !busy && notesReady,
                    onClick = {
                        if (notesReady) {
                            TranscriptionService.start(context, sessionId)
                        } else {
                            modelBlock = if (settings.notesMode == Mode.LOCAL) {
                                "The on-device notes model (~1.1 GB) is not downloaded yet."
                            } else {
                                "Cloud notes need a base URL and API key in Settings."
                            }
                        }
                    },
                ) { Text("Generate notes") }
            }
            if (!transcriptionReady || !notesReady) {
                if (!notesReady) {
                    Text(
                        if (settings.notesMode == Mode.LOCAL) {
                            "Notes model is not ready. Check Models or switch Notes to Cloud in Settings."
                        } else {
                            "Cloud notes need a base URL and API key in Settings."
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                TextButton(onClick = { nav.navigate("models") }) { Text("Open Models") }
            }

            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = participantsText,
                onValueChange = { participantsText = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Participants — one \"Player: Character\" per line") },
                minLines = 2,
            )
            Button(
                enabled = participantsText != current.participants,
                onClick = {
                    scope.launch { container.db.sessionDao().setParticipants(sessionId, participantsText) }
                },
            ) { Text("Save participants") }

            Spacer(Modifier.height(8.dp))
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Notes") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Players") })
                Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("Transcript") })
            }
            Spacer(Modifier.height(8.dp))
            when (tab) {
                0 -> NotesTab(current, container, scope)
                1 -> PlayersTab(sessionId, players, container, scope)
                else -> TranscriptTab(segments, container, scope)
            }
        }
    }

    if (renameOpen) {
        AlertDialog(
            onDismissRequest = { renameOpen = false },
            title = { Text("Rename session") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    modifier = Modifier.testTag("session-rename-field"),
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    renameOpen = false
                    if (renameText.isNotBlank()) {
                        scope.launch { container.db.sessionDao().rename(sessionId, renameText.trim()) }
                    }
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renameOpen = false }) { Text("Cancel") }
            },
        )
    }

    if (deleteOpen) {
        AlertDialog(
            onDismissRequest = { deleteOpen = false },
            title = { Text("Delete session?") },
            text = {
                Text("This permanently deletes the session, its transcript, notes and audio files.")
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteOpen = false
                    scope.launch {
                        container.deleteSessionFiles(sessionId)
                        container.db.sessionDao().deleteById(sessionId)
                        withContext(Dispatchers.Main.immediate) { nav.popBackStack() }
                    }
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { deleteOpen = false }) { Text("Cancel") }
            },
        )
    }

    modelBlock?.let { message ->
        AlertDialog(
            onDismissRequest = { modelBlock = null },
            title = { Text("Model not ready") },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = {
                    modelBlock = null
                    nav.navigate("models")
                }) { Text("Go to Models") }
            },
            dismissButton = {
                TextButton(onClick = { modelBlock = null }) { Text("Cancel") }
            },
        )
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun TopBarWithActions(
    title: String,
    nav: NavController,
    onRename: () -> Unit,
    onExport: () -> Unit,
    canDelete: Boolean,
    onDelete: () -> Unit,
) {
    androidx.compose.material3.TopAppBar(
        title = { Text(title) },
        navigationIcon = {
            IconButton(onClick = { nav.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
        },
        actions = {
            IconButton(onClick = onRename) {
                Icon(Icons.Default.Edit, contentDescription = "Rename")
            }
            IconButton(onClick = onExport) {
                Icon(Icons.Default.FileDownload, contentDescription = "Export")
            }
            IconButton(onClick = onDelete, enabled = canDelete) {
                Icon(Icons.Default.Delete, contentDescription = "Delete")
            }
        },
    )
}

@Composable
private fun NotesTab(session: SessionEntity, container: AppContainer, scope: CoroutineScope) {
    var text by rememberSaveable(session.id) { mutableStateOf(session.notesMarkdown) }
    var edited by rememberSaveable(session.id) { mutableStateOf(false) }
    LaunchedEffect(session.notesMarkdown) {
        if (!edited) text = session.notesMarkdown
    }
    Column {
        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                edited = true
            },
            modifier = Modifier.fillMaxWidth().height(320.dp),
            label = { Text("Session notes (markdown)") },
        )
        Spacer(Modifier.height(4.dp))
        Button(
            enabled = edited && text != session.notesMarkdown,
            onClick = {
                scope.launch { container.db.sessionDao().setNotes(session.id, text) }
                edited = false
            },
        ) { Text("Save notes") }
    }
}

@Composable
private fun PlayersTab(
    sessionId: Long,
    players: List<PlayerNoteEntity>,
    container: AppContainer,
    scope: CoroutineScope,
) {
    if (players.isEmpty()) {
        Text(
            "No player notes yet. Set the participants above, then tap \"Generate notes\".",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(8.dp),
        )
        return
    }
    Column {
        players.forEach { player ->
            PlayerNoteCard(player, container, scope)
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun PlayerNoteCard(
    player: PlayerNoteEntity,
    container: AppContainer,
    scope: CoroutineScope,
) {
    var text by rememberSaveable(player.id) { mutableStateOf(player.markdown) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(8.dp)) {
            Text(player.playerName, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(4.dp))
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
            )
            Spacer(Modifier.height(4.dp))
            Button(
                enabled = text != player.markdown,
                onClick = {
                    scope.launch {
                        container.db.playerNoteDao().update(player.copy(markdown = text))
                    }
                },
            ) { Text("Save") }
        }
    }
}

@Composable
private fun TranscriptTab(
    segments: List<SegmentEntity>,
    container: AppContainer,
    scope: CoroutineScope,
) {
    if (segments.isEmpty()) {
        Text(
            "No audio segments recorded yet.",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(8.dp),
        )
        return
    }
    Column {
        segments.forEach { segment ->
            SegmentCard(segment, container, scope)
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun SegmentCard(
    segment: SegmentEntity,
    container: AppContainer,
    scope: CoroutineScope,
) {
    val context = LocalContext.current
    val glossary = remember { DndGlossary.load(context.assets) }
    var text by rememberSaveable(segment.id) { mutableStateOf(segment.transcript.orEmpty()) }
    var edited by rememberSaveable(segment.id) { mutableStateOf(false) }
    var suggestions by remember { mutableStateOf(emptyList<com.scribegoblin.notes.CorrectionSuggestion>()) }
    var suggestionUndo by rememberSaveable(segment.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(segment.transcript) {
        if (!edited) text = segment.transcript.orEmpty()
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(8.dp)) {
            Text(
                "Segment ${segment.index + 1} · starts at [${formatHms(segment.startOffsetMs)}]",
                style = MaterialTheme.typography.labelLarge,
            )
            Spacer(Modifier.height(4.dp))
            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    edited = true
                    suggestionUndo = null
                    suggestions = emptyList()
                },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
                label = { Text("Transcript (add speaker labels here)") },
            )
            TextButton(onClick = { suggestions = glossary.suggestions(text) }) { Text("Find D&D term suggestions") }
            suggestions.forEach { suggestion ->
                TextButton(onClick = {
                    DndGlossary.applySuggestion(text, suggestion)?.let {
                        suggestionUndo = text
                        text = it
                        edited = true
                    }
                    suggestions = suggestions - suggestion
                }) {
                    Text("Replace ‘${suggestion.recognized}’ with ‘${suggestion.term}’")
                }
            }
            suggestionUndo?.let { previous ->
                TextButton(onClick = {
                    text = previous
                    edited = text != segment.transcript
                    suggestionUndo = null
                }) { Text("Undo suggestion") }
            }
            segment.originalTranscript?.let { original ->
                TextButton(onClick = {
                    text = original
                    edited = true
                    suggestionUndo = null
                    suggestions = emptyList()
                }) { Text("Restore original transcript") }
            }
            Spacer(Modifier.height(4.dp))
            Button(
                enabled = edited && text != segment.transcript,
                onClick = {
                    scope.launch { container.db.segmentDao().setEditedTranscript(segment.id, text) }
                    edited = false
                },
            ) { Text("Save") }
        }
    }
}
