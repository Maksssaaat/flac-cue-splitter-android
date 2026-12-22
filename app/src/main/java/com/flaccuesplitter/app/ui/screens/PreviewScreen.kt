package com.flaccuesplitter.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flaccuesplitter.app.R
import com.flaccuesplitter.app.data.AlbumEdit
import com.flaccuesplitter.app.data.LoadedAlbum
import com.flaccuesplitter.app.data.SplitterSettings
import com.flaccuesplitter.app.data.TrackEdit
import com.flaccuesplitter.app.ui.components.formatBytes
import com.flaccuesplitter.app.ui.components.rememberDecodedCover
import com.flaccuesplitter.cue.CueEncoding
import com.flaccuesplitter.cue.CueWarningSeverity
import com.flaccuesplitter.cue.OutputFileNameFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PreviewScreen(
    album: LoadedAlbum,
    settings: SplitterSettings,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onEncodingChange: (CueEncoding) -> Unit,
    onToggleTrack: (Int) -> Unit,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onUpdateTrackEdit: (Int, TrackEdit) -> Unit,
    onUpdateAlbumEdit: (AlbumEdit) -> Unit,
    onStartSplit: () -> Unit,
) {
    var editingTrackIndex by remember { mutableStateOf<Int?>(null) }
    var editingAlbum by remember { mutableStateOf(false) }
    var warningsExpanded by remember { mutableStateOf(false) }
    var encodingMenuExpanded by remember { mutableStateOf(false) }

    val coverBitmap = rememberDecodedCover(album.coverBytes)
    val firstAudioMeta = album.audioFiles.values.firstOrNull()?.metadata
    val lowSpace = album.freeSpaceBytes != null &&
        album.estimatedOutputBytes > 0L &&
        album.freeSpaceBytes < album.estimatedOutputBytes

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = album.albumEdit.title.ifBlank { album.folderName },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            imageVector = Icons.Outlined.Settings,
                            contentDescription = stringResource(R.string.action_settings),
                        )
                    }
                },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 4.dp) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Button(
                        onClick = onStartSplit,
                        enabled = album.selectedTrackIndices.isNotEmpty(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                    ) {
                        Icon(Icons.Outlined.ContentCut, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.action_split_now, album.selectedTrackIndices.size))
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Album header card
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(84.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (coverBitmap != null) {
                                Image(
                                    bitmap = coverBitmap,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Outlined.Album,
                                    contentDescription = null,
                                    modifier = Modifier.size(40.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(14.dp))

                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = album.albumEdit.title.ifBlank { album.folderName },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (album.albumEdit.albumArtist.isNotBlank()) {
                                Text(
                                    text = album.albumEdit.albumArtist,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            val metaLine = listOfNotNull(
                                album.albumEdit.date.ifBlank { null },
                                album.albumEdit.genre.ifBlank { null },
                            ).joinToString(" • ")
                            if (metaLine.isNotBlank()) {
                                Text(
                                    text = metaLine,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (firstAudioMeta != null) {
                                Text(
                                    text = stringResource(
                                        R.string.label_audio_format,
                                        firstAudioMeta.bitsPerSample,
                                        firstAudioMeta.sampleRate / 1000.0,
                                        firstAudioMeta.channels,
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Text(
                                text = when (album.coverSourceName) {
                                    "embedded" -> stringResource(R.string.label_cover_embedded)
                                    null -> stringResource(R.string.label_cover_none)
                                    else -> stringResource(R.string.label_cover_file, album.coverSourceName)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        IconButton(onClick = { editingAlbum = true }) {
                            Icon(
                                imageVector = Icons.Outlined.Edit,
                                contentDescription = stringResource(R.string.action_edit_album),
                            )
                        }
                    }
                }
            }

            // Encoding selector / embedded CUESHEET badge
            item {
                if (album.isFromEmbeddedCue) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Outlined.Album, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "${stringResource(R.string.label_embedded_cue)} — ${album.cueFileName}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                } else {
                    ExposedDropdownMenuBox(
                        expanded = encodingMenuExpanded,
                        onExpandedChange = { encodingMenuExpanded = !encodingMenuExpanded },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        OutlinedTextField(
                            value = if (album.encodingOverride == CueEncoding.AUTO) {
                                "${CueEncoding.AUTO.displayName} (${album.detectedEncoding.displayName})"
                            } else {
                                album.encodingOverride.displayName
                            },
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(stringResource(R.string.label_encoding)) },
                            trailingIcon = {
                                ExposedDropdownMenuDefaults.TrailingIcon(expanded = encodingMenuExpanded)
                            },
                            supportingText = {
                                Text(stringResource(R.string.label_detected, album.detectedEncoding.displayName))
                            },
                            modifier = Modifier
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                .fillMaxWidth(),
                        )
                        ExposedDropdownMenu(
                            expanded = encodingMenuExpanded,
                            onDismissRequest = { encodingMenuExpanded = false },
                        ) {
                            CueEncoding.entries.forEach { enc ->
                                DropdownMenuItem(
                                    text = { Text(enc.displayName) },
                                    onClick = {
                                        encodingMenuExpanded = false
                                        onEncodingChange(enc)
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // Low disk space warning
            if (lowSpace) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Outlined.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(
                                    R.string.label_free_space_warning,
                                    formatBytes(album.estimatedOutputBytes),
                                    formatBytes(album.freeSpaceBytes ?: 0L),
                                ),
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }

            // Collapsible warnings banner
            if (album.warnings.isNotEmpty()) {
                item {
                    val hasError = album.warnings.any { it.severity == CueWarningSeverity.ERROR }
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = if (hasError) {
                                MaterialTheme.colorScheme.errorContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                        ),
                        onClick = { warningsExpanded = !warningsExpanded },
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Outlined.WarningAmber, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = stringResource(R.string.label_warnings, album.warnings.size),
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                }
                                Icon(
                                    imageVector = if (warningsExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                    contentDescription = null,
                                )
                            }
                            AnimatedVisibility(visible = warningsExpanded) {
                                Column(
                                    modifier = Modifier.padding(top = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    album.warnings.forEach { w ->
                                        val prefix = if (w.lineNumber != null) "L${w.lineNumber}: " else ""
                                        Text(
                                            text = "• $prefix${w.message}",
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Selection header
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(
                            R.string.label_tracks_selected,
                            album.selectedTrackIndices.size,
                            album.plans.size,
                        ),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Row {
                        TextButton(onClick = onSelectAll) {
                            Text(stringResource(R.string.action_select_all))
                        }
                        TextButton(onClick = onClearSelection) {
                            Text(stringResource(R.string.action_select_none))
                        }
                    }
                }
            }

            // Track list
            itemsIndexed(album.plans) { index, plan ->
                val checked = index in album.selectedTrackIndices
                val editedPlan = album.applyEditsToPlan(index)
                val previewFileName = OutputFileNameFormatter.format(settings.fileNameTemplate, editedPlan)

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { onToggleTrack(index) },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { onToggleTrack(index) },
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "%02d".format(editedPlan.trackNumber),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontFamily = FontFamily.Monospace,
                                )
                                Text(
                                    text = editedPlan.displayTitle,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (plan.isHtoa) {
                                    SmallBadge(stringResource(R.string.label_htoa_badge))
                                }
                                if (plan.hasPregapIncluded) {
                                    SmallBadge(stringResource(R.string.label_pregap_badge))
                                }
                            }
                            if (!editedPlan.displayArtist.isNullOrBlank()) {
                                Text(
                                    text = editedPlan.displayArtist.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = previewFileName,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = plan.durationFormatted,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        IconButton(onClick = { editingTrackIndex = index }) {
                            Icon(
                                imageVector = Icons.Outlined.Edit,
                                contentDescription = stringResource(R.string.label_track_title),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(8.dp)) }
        }
    }

    editingTrackIndex?.let { idx ->
        val existing = album.trackEdits[idx] ?: TrackEdit(
            title = album.plans[idx].displayTitle,
            artist = album.plans[idx].displayArtist.orEmpty(),
            isrc = album.plans[idx].track.isrc.orEmpty(),
        )
        EditTrackDialog(
            trackNumber = album.plans[idx].trackNumber,
            initial = existing,
            onDismiss = { editingTrackIndex = null },
            onSave = { updated ->
                onUpdateTrackEdit(idx, updated)
                editingTrackIndex = null
            },
        )
    }

    if (editingAlbum) {
        EditAlbumDialog(
            initial = album.albumEdit,
            onDismiss = { editingAlbum = false },
            onSave = { updated ->
                onUpdateAlbumEdit(updated)
                editingAlbum = false
            },
        )
    }
}

@Composable
private fun SmallBadge(text: String) {
    Surface(
        shape = RoundedCornerShape(4.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
        )
    }
}

@Composable
private fun EditTrackDialog(
    trackNumber: Int,
    initial: TrackEdit,
    onDismiss: () -> Unit,
    onSave: (TrackEdit) -> Unit,
) {
    var title by remember { mutableStateOf(initial.title) }
    var artist by remember { mutableStateOf(initial.artist) }
    var isrc by remember { mutableStateOf(initial.isrc) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.edit_track_dialog_title, trackNumber)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(R.string.label_track_title)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = artist,
                    onValueChange = { artist = it },
                    label = { Text(stringResource(R.string.label_track_artist)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = isrc,
                    onValueChange = { isrc = it },
                    label = { Text(stringResource(R.string.label_isrc)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(TrackEdit(title, artist, isrc)) }) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun EditAlbumDialog(
    initial: AlbumEdit,
    onDismiss: () -> Unit,
    onSave: (AlbumEdit) -> Unit,
) {
    var title by remember { mutableStateOf(initial.title) }
    var albumArtist by remember { mutableStateOf(initial.albumArtist) }
    var date by remember { mutableStateOf(initial.date) }
    var genre by remember { mutableStateOf(initial.genre) }
    var disc by remember { mutableStateOf(initial.discNumber) }
    var discTotal by remember { mutableStateOf(initial.discTotal) }
    var catalog by remember { mutableStateOf(initial.catalog) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.action_edit_album)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text(stringResource(R.string.label_album_title)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = albumArtist, onValueChange = { albumArtist = it }, label = { Text(stringResource(R.string.label_album_artist)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = date, onValueChange = { date = it }, label = { Text(stringResource(R.string.label_date)) }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = genre, onValueChange = { genre = it }, label = { Text(stringResource(R.string.label_genre)) }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = disc, onValueChange = { disc = it }, label = { Text(stringResource(R.string.label_disc)) }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = discTotal, onValueChange = { discTotal = it }, label = { Text(stringResource(R.string.label_disc_total)) }, singleLine = true, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(value = catalog, onValueChange = { catalog = it }, label = { Text(stringResource(R.string.label_catalog)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(AlbumEdit(title, albumArtist, date, genre, disc, discTotal, catalog)) }) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
