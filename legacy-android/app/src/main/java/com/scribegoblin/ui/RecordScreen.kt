package com.scribegoblin.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.app.ActivityCompat
import androidx.navigation.NavController
import com.scribegoblin.AppContainer
import com.scribegoblin.record.RecordingService
import com.scribegoblin.util.formatDuration

@Composable
fun RecordScreen(container: AppContainer, sessionId: Long, nav: NavController) {
    val context = LocalContext.current
    val activity = context as? android.app.Activity
    val state by RecordingService.state.collectAsState()
    val active = state.active && state.sessionId == sessionId
    val session by container.db.sessionDao().observeById(sessionId).collectAsState(initial = null)

    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    // True once the user permanently denied the mic: the system ignores further requests,
    // so the only way forward is the app settings screen.
    var deniedPermanently by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        granted = result[Manifest.permission.RECORD_AUDIO] == true
        // We just asked, so a false rationale now means the user permanently denied it.
        deniedPermanently = !granted &&
            (activity?.let {
                !ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.RECORD_AUDIO)
            } ?: false)
    }
    LaunchedEffect(Unit) {
        if (!granted) {
            permissionLauncher.launch(
                arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS),
            )
        }
    }

    Scaffold(topBar = { ScribeGoblinTopBar(session?.title ?: "Record", nav) }) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                formatDuration(if (active) state.elapsedMs else session?.durationMs ?: 0),
                style = MaterialTheme.typography.displayMedium,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                when {
                    !granted -> "Permission required"
                    active && state.paused -> "Paused"
                    active -> "Recording"
                    else -> "Not recording"
                },
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(24.dp))
            if (!granted) {
                Text(
                    "Microphone permission is required to record. Your audio stays on this device.",
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(12.dp))
                if (deniedPermanently) {
                    Button(onClick = {
                        context.startActivity(
                            Intent(
                                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                android.net.Uri.fromParts("package", context.packageName, null),
                            ),
                        )
                    }) {
                        Text("Open app settings")
                    }
                } else {
                    Button(onClick = {
                        permissionLauncher.launch(
                            arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS),
                        )
                    }) {
                        Text("Grant permission")
                    }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (!active) {
                        Button(modifier = Modifier.testTag("record-start"), onClick = { RecordingService.start(context, sessionId) }) {
                            Text("Start")
                        }
                    } else {
                        Button(modifier = Modifier.testTag("record-pause-resume"), onClick = {
                            RecordingService.sendAction(
                                context,
                                if (state.paused) RecordingService.ACTION_RESUME
                                else RecordingService.ACTION_PAUSE,
                            )
                        }) {
                            Text(if (state.paused) "Resume" else "Pause")
                        }
                    }
                    if (active) {
                        Button(modifier = Modifier.testTag("record-stop"), onClick = {
                            RecordingService.sendAction(context, RecordingService.ACTION_STOP)
                            nav.popBackStack()
                        }) {
                            Text("Stop")
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
            Text(
                "Recording is saved in 10-minute segments; an interruption loses at most the " +
                    "current segment. Everything stays on this device.",
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
            )
        }
    }
}
