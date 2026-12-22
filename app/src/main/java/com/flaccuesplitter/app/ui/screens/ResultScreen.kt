package com.flaccuesplitter.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flaccuesplitter.app.R
import com.flaccuesplitter.app.data.SplitJobPhase
import com.flaccuesplitter.app.data.SplitJobState
import com.flaccuesplitter.app.data.TrackResultStatus
import com.flaccuesplitter.app.ui.components.formatBytes
import com.flaccuesplitter.app.ui.components.formatDurationMs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResultScreen(
    jobState: SplitJobState,
    canRetryFailed: Boolean,
    onRetryFailed: () -> Unit,
    onDone: () -> Unit,
) {
    val headerTitle = when (jobState.phase) {
        SplitJobPhase.FINISHED -> stringResource(R.string.result_title_finished)
        SplitJobPhase.CANCELLED -> stringResource(R.string.result_title_cancelled)
        else -> stringResource(R.string.result_title_failed)
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text(headerTitle) })
        },
        bottomBar = {
            Surface(tonalElevation = 4.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (canRetryFailed) {
                        OutlinedButton(
                            onClick = onRetryFailed,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.action_retry_failed))
                        }
                    }
                    Button(
                        onClick = onDone,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.action_new_album))
                    }
                }
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = when (jobState.phase) {
                            SplitJobPhase.FINISHED -> MaterialTheme.colorScheme.primaryContainer
                            SplitJobPhase.CANCELLED -> MaterialTheme.colorScheme.surfaceVariant
                            else -> MaterialTheme.colorScheme.errorContainer
                        },
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                        ) {
                            StatPill(stringResource(R.string.result_stat_ok), jobState.succeededCount)
                            StatPill(stringResource(R.string.result_stat_skipped), jobState.skippedCount)
                            StatPill(stringResource(R.string.result_stat_failed), jobState.failedCount)
                            if (jobState.cancelledCount > 0) {
                                StatPill(stringResource(R.string.result_stat_cancelled), jobState.cancelledCount)
                            }
                        }
                        if (jobState.outputFolderName.isNotBlank()) {
                            Text(
                                text = stringResource(R.string.result_output_folder, jobState.outputFolderName),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Text(
                                text = stringResource(R.string.result_total_size, formatBytes(jobState.totalBytesWritten)),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                text = stringResource(R.string.result_elapsed, formatDurationMs(jobState.elapsedMs)),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        if (!jobState.errorMessage.isNullOrBlank()) {
                            Text(
                                text = jobState.errorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }

            items(jobState.results) { item ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val (icon, tint) = when (item.status) {
                            TrackResultStatus.SUCCEEDED -> Icons.Outlined.CheckCircle to MaterialTheme.colorScheme.primary
                            TrackResultStatus.SKIPPED -> Icons.Outlined.SkipNext to MaterialTheme.colorScheme.secondary
                            TrackResultStatus.FAILED -> Icons.Outlined.ErrorOutline to MaterialTheme.colorScheme.error
                            TrackResultStatus.CANCELLED -> Icons.Outlined.Cancel to MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            if (jobState.isBatch) {
                                Text(
                                    text = item.albumName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = "%02d — %s".format(item.trackNumber, item.trackTitle),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = item.outputFileName,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (item.status == TrackResultStatus.FAILED && item.errorMessage.isNotBlank()) {
                                Text(
                                    text = item.errorMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                        if (item.bytesWritten > 0L) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = formatBytes(item.bytesWritten),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(8.dp)) }
        }
    }
}

@Composable
private fun StatPill(label: String, count: Int) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
        )
    }
}
