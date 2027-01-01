package com.flaccuesplitter.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flaccuesplitter.app.R
import com.flaccuesplitter.app.data.SplitJobState
import com.flaccuesplitter.app.ui.components.formatDurationMs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProgressScreen(
    jobState: SplitJobState,
    onCancel: () -> Unit,
) {
    var showConfirmCancel by remember { mutableStateOf(false) }
    val percent = (jobState.overallProgress * 100f).toInt().coerceIn(0, 100)
    val etaMs = if (jobState.overallProgress > 0.05f && jobState.elapsedMs > 500L) {
        ((jobState.elapsedMs / jobState.overallProgress) - jobState.elapsedMs).toLong().coerceAtLeast(0L)
    } else {
        null
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text(stringResource(R.string.progress_title)) })
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "$percent%",
                style = MaterialTheme.typography.displayMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(modifier = Modifier.height(16.dp))
            LinearProgressIndicator(
                progress = { jobState.overallProgress.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp),
            )
            Spacer(modifier = Modifier.height(20.dp))

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (jobState.isBatch && jobState.totalAlbums > 1) {
                        Text(
                            text = stringResource(
                                R.string.progress_album_counter,
                                (jobState.currentAlbumIndex + 1).coerceAtMost(jobState.totalAlbums),
                                jobState.totalAlbums,
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (jobState.currentAlbumName.isNotBlank()) {
                        Text(
                            text = jobState.currentAlbumName,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = stringResource(
                            R.string.progress_track_counter,
                            jobState.completedTracks.coerceAtMost(jobState.totalTracks),
                            jobState.totalTracks,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (jobState.currentTrackName.isNotBlank()) {
                        Text(
                            text = jobState.currentTrackName,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.progress_elapsed, formatDurationMs(jobState.elapsedMs)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (etaMs != null) {
                        Text(
                            text = stringResource(R.string.progress_eta, formatDurationMs(etaMs)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.progress_keep_running_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(24.dp))
            OutlinedButton(
                onClick = { showConfirmCancel = true },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    }

    if (showConfirmCancel) {
        AlertDialog(
            onDismissRequest = { showConfirmCancel = false },
            title = { Text(stringResource(R.string.action_confirm_cancel_title)) },
            text = { Text(stringResource(R.string.action_confirm_cancel_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showConfirmCancel = false
                        onCancel()
                    },
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmCancel = false }) {
                    Text(stringResource(R.string.action_keep_running))
                }
            },
        )
    }
}
