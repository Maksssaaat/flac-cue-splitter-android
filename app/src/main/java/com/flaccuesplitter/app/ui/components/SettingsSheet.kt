package com.flaccuesplitter.app.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.flaccuesplitter.app.R
import com.flaccuesplitter.app.data.SplitterSettings
import com.flaccuesplitter.app.data.ThemeMode
import com.flaccuesplitter.cue.ConflictStrategy
import com.flaccuesplitter.cue.CueSheet
import com.flaccuesplitter.cue.CueTrack
import com.flaccuesplitter.cue.OutputFileNameFormatter
import com.flaccuesplitter.cue.TrackSplitPlan
import kotlin.math.roundToInt

private val TEMPLATE_PRESETS = listOf(
    "{track:02} - {title}.flac",
    "{track:02} {artist} - {title}.flac",
    "{disc}-{track:02} - {title}.flac",
    "{album} - {track:02} - {title}.flac",
)

private val SAMPLE_PREVIEW_PLAN = TrackSplitPlan(
    trackNumber = 1,
    isHtoa = false,
    sourceFileName = "album.flac",
    startSample = 0L,
    endSample = 44100L,
    sampleRate = 44100,
    totalSamples = 44100L,
    channels = 2,
    bitsPerSample = 16,
    track = CueTrack(number = 1, title = "Opening", performer = "Artist"),
    album = CueSheet(title = "Album", performer = "Artist", rem = mapOf("DATE" to "2024", "DISC" to "1")),
    hasPregapIncluded = false,
    totalAudioTracks = 10,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsBottomSheet(
    settings: SplitterSettings,
    onUpdate: ((SplitterSettings) -> SplitterSettings) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.settings_title),
                    style = MaterialTheme.typography.titleLarge,
                )
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_close))
                }
            }

            // Filename template
            OutlinedTextField(
                value = settings.fileNameTemplate,
                onValueChange = { value -> onUpdate { it.copy(fileNameTemplate = value) } },
                label = { Text(stringResource(R.string.setting_template)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                supportingText = {
                    val preview = OutputFileNameFormatter.format(settings.fileNameTemplate, SAMPLE_PREVIEW_PLAN)
                    Text(stringResource(R.string.setting_template_preview, preview))
                },
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TEMPLATE_PRESETS.forEach { preset ->
                    FilterChip(
                        selected = settings.fileNameTemplate == preset,
                        onClick = { onUpdate { it.copy(fileNameTemplate = preset) } },
                        label = { Text(preset, maxLines = 1) },
                    )
                }
            }

            HorizontalDivider()

            // Compression level slider (0-8, default 5)
            Column {
                Text(
                    text = stringResource(R.string.setting_compression, settings.compressionLevel),
                    style = MaterialTheme.typography.titleSmall,
                )
                Slider(
                    value = settings.compressionLevel.toFloat(),
                    onValueChange = { v -> onUpdate { it.copy(compressionLevel = v.roundToInt().coerceIn(0, 8)) } },
                    valueRange = 0f..8f,
                    steps = 7,
                )
                Text(
                    text = stringResource(R.string.setting_compression_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            HorizontalDivider()

            // INDEX 00 switch
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = stringResource(R.string.setting_include_pregap),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        text = stringResource(R.string.setting_include_pregap_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.includePregapInPrevious,
                    onCheckedChange = { checked -> onUpdate { it.copy(includePregapInPrevious = checked) } },
                )
            }

            // HTOA switch
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = stringResource(R.string.setting_preserve_htoa),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        text = stringResource(R.string.setting_preserve_htoa_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.preserveHtoa,
                    onCheckedChange = { checked -> onUpdate { it.copy(preserveHtoa = checked) } },
                )
            }

            HorizontalDivider()

            // Conflict strategy
            Text(
                text = stringResource(R.string.setting_conflict),
                style = MaterialTheme.typography.titleSmall,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val options = listOf(
                    ConflictStrategy.RENAME to stringResource(R.string.conflict_rename),
                    ConflictStrategy.SKIP to stringResource(R.string.conflict_skip),
                    ConflictStrategy.OVERWRITE to stringResource(R.string.conflict_overwrite),
                )
                options.forEach { (strategy, label) ->
                    FilterChip(
                        selected = settings.conflictStrategy == strategy,
                        onClick = { onUpdate { it.copy(conflictStrategy = strategy) } },
                        label = { Text(label) },
                    )
                }
            }

            HorizontalDivider()

            // Theme selector
            Text(
                text = stringResource(R.string.setting_theme),
                style = MaterialTheme.typography.titleSmall,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val themes = listOf(
                    ThemeMode.SYSTEM to stringResource(R.string.theme_system),
                    ThemeMode.LIGHT to stringResource(R.string.theme_light),
                    ThemeMode.DARK to stringResource(R.string.theme_dark),
                )
                themes.forEach { (mode, label) ->
                    FilterChip(
                        selected = settings.themeMode == mode,
                        onClick = { onUpdate { it.copy(themeMode = mode) } },
                        label = { Text(label) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}
