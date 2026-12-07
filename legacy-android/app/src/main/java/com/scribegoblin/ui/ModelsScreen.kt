package com.scribegoblin.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.scribegoblin.AppContainer
import com.scribegoblin.models.DownloadState
import com.scribegoblin.settings.Mode

@Composable
fun ModelsScreen(container: AppContainer, nav: NavController) {
    val voskState by container.models.voskState.collectAsState()
    val llmState by container.models.llmState.collectAsState()

    Scaffold(topBar = { ScribeGoblinTopBar("Models", nav) }) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
        ) {
            Text(
                "Scribe Goblin runs fully on-device: audio, transcripts and notes never leave " +
                    "your phone. Download the models below once (the only network traffic in " +
                    "local mode).",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(16.dp))

            ModelCard(
                title = "Speech recognition (Vosk)",
                description = "~40 MB. Used to transcribe recordings on-device.",
                ready = container.models.voskReady,
                state = voskState,
                onDownload = { container.models.startVoskDownload() },
                onCancel = { container.models.cancelVoskDownload() },
            )
            Spacer(Modifier.height(12.dp))

            ModelCard(
                title = "Notes model (Qwen2.5 1.5B)",
                description =
                    "~1.1 GB. Used to generate session and player notes on-device. " +
                        "Large download — Wi-Fi recommended.",
                ready = container.models.llmReady,
                state = llmState,
                onDownload = { container.models.startLlmDownload() },
                onCancel = { container.models.cancelLlmDownload() },
                readyLabel = "Ready ✓",
                showFailedActions = container.models.llmFileExists,
                onRetry = { container.models.retryLlmPreflight() },
                onCloud = { container.settings.notesMode = Mode.CLOUD },
            )
        }
    }
}

@Composable
private fun ModelCard(
    title: String,
    description: String,
    ready: Boolean,
    state: DownloadState,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    readyLabel: String = "Downloaded ✓",
    showFailedActions: Boolean = false,
    onRetry: (() -> Unit)? = null,
    onCloud: (() -> Unit)? = null,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(description, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(8.dp))
            when {
                ready -> Text(
                    readyLabel,
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge,
                )
                state.checking -> Text("Checking model…", style = MaterialTheme.typography.labelLarge)
                state.active -> {
                    if (state.totalBytes > 0) {
                        LinearProgressIndicator(
                            progress = { state.bytesDownloaded.toFloat() / state.totalBytes },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            "${state.bytesDownloaded / (1024.0 * 1024.0)} / " +
                                "${state.totalBytes / (1024.0 * 1024.0)} MB",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text("Starting…", style = MaterialTheme.typography.bodySmall)
                    }
                    Row {
                        TextButton(onClick = onCancel) { Text("Cancel") }
                    }
                }
                showFailedActions && onRetry != null && state.error != null -> {
                    Text("Not ready — Failed", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelLarge)
                    Text(state.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    Row {
                        TextButton(onClick = onRetry) { Text("Retry") }
                        TextButton(onClick = onDownload) { Text("Re-download") }
                        TextButton(onClick = { onCloud?.invoke() }) { Text("Switch to Cloud") }
                    }
                }
                else -> {
                    Button(onClick = onDownload) { Text("Download") }
                    state.error?.let {
                        Text(
                            "Download failed: $it",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }
}
