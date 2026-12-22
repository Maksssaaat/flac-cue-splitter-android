package com.flaccuesplitter.app.data

import android.net.Uri
import com.flaccuesplitter.cue.ConflictStrategy
import com.flaccuesplitter.cue.CueEncoding
import com.flaccuesplitter.cue.CueSheet
import com.flaccuesplitter.cue.CueWarning
import com.flaccuesplitter.cue.OutputFileNameFormatter
import com.flaccuesplitter.cue.SplitPlanResult
import com.flaccuesplitter.cue.TrackSplitPlan
import com.flaccuesplitter.flac.FlacErrorCode
import com.flaccuesplitter.flac.FlacFileMetadata
import com.flaccuesplitter.flac.FlacPictureData

data class SplitterSettings(
    val fileNameTemplate: String = OutputFileNameFormatter.DEFAULT_TEMPLATE,
    val compressionLevel: Int = 5,
    val includePregapInPrevious: Boolean = true,
    val preserveHtoa: Boolean = true,
    val conflictStrategy: ConflictStrategy = ConflictStrategy.RENAME,
    val defaultEncoding: CueEncoding = CueEncoding.AUTO,
    val lastFolderUri: String? = null,
    val outputFolderUri: String? = null,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
)

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

data class SafEntry(
    val uri: Uri,
    val documentId: String,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    val isDirectory: Boolean,
)

data class SafAudioFile(
    val uri: Uri,
    val name: String,
    val sizeBytes: Long,
    val metadata: FlacFileMetadata,
)

data class TrackEdit(
    val title: String,
    val artist: String,
    val isrc: String,
)

data class AlbumEdit(
    val title: String,
    val albumArtist: String,
    val date: String,
    val genre: String,
    val discNumber: String,
    val discTotal: String,
    val catalog: String,
)

data class LoadedAlbum(
    val id: String,
    val folderUri: Uri,
    val folderName: String,
    val cueUri: Uri?,
    val cueFileName: String,
    val cueRawBytes: ByteArray?,
    val cueSheet: CueSheet,
    val audioFiles: Map<String, SafAudioFile>,
    val coverBytes: ByteArray?,
    val coverPicture: FlacPictureData?,
    val coverSourceName: String?,
    val warnings: List<CueWarning>,
    val planResult: SplitPlanResult,
    val selectedTrackIndices: Set<Int>,
    val trackEdits: Map<Int, TrackEdit>,
    val albumEdit: AlbumEdit,
    val encodingOverride: CueEncoding,
    val detectedEncoding: CueEncoding,
    val isFromEmbeddedCue: Boolean,
    val estimatedOutputBytes: Long,
    val freeSpaceBytes: Long?,
) {
    val plans: List<TrackSplitPlan> get() = planResult.plans

    fun applyEditsToPlan(index: Int): TrackSplitPlan {
        val base = plans[index]
        val tEdit = trackEdits[index]
        val updatedRem = base.album.rem.toMutableMap().apply {
            if (albumEdit.date.isNotBlank()) put("DATE", albumEdit.date.trim()) else remove("DATE")
            if (albumEdit.genre.isNotBlank()) put("GENRE", albumEdit.genre.trim()) else remove("GENRE")
            if (albumEdit.discNumber.isNotBlank()) put("DISCNUMBER", albumEdit.discNumber.trim()) else remove("DISCNUMBER")
            if (albumEdit.discTotal.isNotBlank()) put("DISCTOTAL", albumEdit.discTotal.trim()) else remove("DISCTOTAL")
        }
        val updatedAlbum = base.album.copy(
            title = albumEdit.title.trim().ifEmpty { null },
            performer = albumEdit.albumArtist.trim().ifEmpty { null },
            catalog = albumEdit.catalog.trim().ifEmpty { null },
            rem = updatedRem,
        )
        val updatedTrack = if (tEdit != null) {
            base.track.copy(
                title = tEdit.title.trim().ifEmpty { null },
                performer = tEdit.artist.trim().ifEmpty { null },
                isrc = tEdit.isrc.trim().ifEmpty { null },
            )
        } else {
            base.track
        }
        return base.copy(track = updatedTrack, album = updatedAlbum)
    }
}

enum class TrackResultStatus {
    SUCCEEDED,
    SKIPPED,
    FAILED,
    CANCELLED,
}

data class SplitTrackResult(
    val albumId: String,
    val albumName: String,
    val trackIndex: Int,
    val trackNumber: Int,
    val trackTitle: String,
    val outputFileName: String,
    val status: TrackResultStatus,
    val errorCode: FlacErrorCode = FlacErrorCode.OK,
    val errorMessage: String = "",
    val bytesWritten: Long = 0L,
)

enum class SplitJobPhase {
    IDLE,
    RUNNING,
    FINISHED,
    CANCELLED,
    FAILED,
}

data class SplitJobState(
    val phase: SplitJobPhase = SplitJobPhase.IDLE,
    val isBatch: Boolean = false,
    val totalAlbums: Int = 0,
    val currentAlbumIndex: Int = 0,
    val currentAlbumName: String = "",
    val totalTracks: Int = 0,
    val completedTracks: Int = 0,
    val currentTrackName: String = "",
    val overallProgress: Float = 0f,
    val elapsedMs: Long = 0L,
    val outputFolderName: String = "",
    val outputFolderUri: String? = null,
    val results: List<SplitTrackResult> = emptyList(),
    val errorMessage: String? = null,
) {
    val succeededCount: Int get() = results.count { it.status == TrackResultStatus.SUCCEEDED }
    val skippedCount: Int get() = results.count { it.status == TrackResultStatus.SKIPPED }
    val failedCount: Int get() = results.count { it.status == TrackResultStatus.FAILED }
    val cancelledCount: Int get() = results.count { it.status == TrackResultStatus.CANCELLED }
    val totalBytesWritten: Long get() = results.sumOf { it.bytesWritten }
}
