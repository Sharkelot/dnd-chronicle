package com.scribegoblin.ui

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.navigation.NavController
import com.scribegoblin.data.STATUS_DONE
import com.scribegoblin.data.STATUS_ERROR
import com.scribegoblin.data.STATUS_GENERATING
import com.scribegoblin.data.STATUS_PAUSED
import com.scribegoblin.data.STATUS_RECORDING
import com.scribegoblin.data.STATUS_RECORDED
import com.scribegoblin.data.STATUS_TRANSCRIBED
import com.scribegoblin.data.STATUS_TRANSCRIBING

fun statusLabel(status: String): String = when (status) {
    STATUS_RECORDING -> "Recording"
    STATUS_PAUSED -> "Paused"
    STATUS_RECORDED -> "Recorded"
    STATUS_TRANSCRIBING -> "Transcribing…"
    STATUS_TRANSCRIBED -> "Transcribed"
    STATUS_GENERATING -> "Generating notes…"
    STATUS_DONE -> "Done"
    STATUS_ERROR -> "Error"
    else -> status
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScribeGoblinTopBar(
    title: String,
    nav: NavController? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    TopAppBar(
        title = { Text(title) },
        navigationIcon = {
            if (nav != null) {
                IconButton(onClick = { nav.popBackStack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            }
        },
        actions = actions,
    )
}