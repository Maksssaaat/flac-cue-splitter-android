package com.flaccuesplitter.app.service

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import com.flaccuesplitter.app.data.LoadedAlbum
import com.flaccuesplitter.app.data.SafAlbumRepository
import com.flaccuesplitter.app.data.SplitJobPhase
import com.flaccuesplitter.app.data.SplitJobState
import com.flaccuesplitter.app.data.SplitTrackResult
import com.flaccuesplitter.app.data.SplitterSettings
import com.flaccuesplitter.app.data.TrackResultStatus
import com.flaccuesplitter.cue.ConflictStrategy
import com.flaccuesplitter.cue.OutputFileNameFormatter
import com.flaccuesplitter.flac.FlacEngine
import com.flaccuesplitter.flac.FlacErrorCode
import com.flaccuesplitter.flac.FlacTrackRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

data class QueuedAlbumJob(
    val album: LoadedAlbum,
    val selectedTrackIndices: List<Int>,
)

class SplitJobController(
    private val context: Context,
    private val repository: SafAlbumRepository,
) {
    private val _state = MutableStateFlow(SplitJobState())
    val state: StateFlow<SplitJobState> = _state.asStateFlow()

    private val cancelRequested = AtomicBoolean(false)

    @Volatile
    private var lastJobs: List<QueuedAlbumJob> = emptyList()

    @Volatile
    private var lastSettings: SplitterSettings = SplitterSettings()

    @Volatile
    private var lastOutputTreeUri: Uri? = null

    @Volatile
    private var pendingJobs: List<QueuedAlbumJob> = emptyList()

    @Volatile
    private var pendingSettings: SplitterSettings = SplitterSettings()

    @Volatile
    private var pendingOutputTreeUri: Uri? = null

    @Volatile
    private var pendingIsBatch: Boolean = false

    fun enqueueAndStart(
        albums: List<LoadedAlbum>,
        settings: SplitterSettings,
        outputTreeUri: Uri?,
        isBatch: Boolean,
    ) {
        val jobs = albums.mapNotNull { album ->
            val selected = album.selectedTrackIndices.filter { it in album.plans.indices }.sorted()
            if (selected.isEmpty()) null else QueuedAlbumJob(album, selected)
        }
        if (jobs.isEmpty()) return

        cancelRequested.set(false)
        pendingJobs = jobs
        pendingSettings = settings
        pendingOutputTreeUri = outputTreeUri
        pendingIsBatch = isBatch
        lastJobs = jobs
        lastSettings = settings
        lastOutputTreeUri = outputTreeUri

        val totalTracks = jobs.sumOf { it.selectedTrackIndices.size }
        _state.value = SplitJobState(
            phase = SplitJobPhase.RUNNING,
            isBatch = isBatch,
            totalAlbums = jobs.size,
            currentAlbumIndex = 0,
            currentAlbumName = jobs.first().album.albumEdit.title.ifBlank { jobs.first().album.folderName },
            totalTracks = totalTracks,
            completedTracks = 0,
            overallProgress = 0f,
            outputFolderUri = outputTreeUri?.toString(),
        )

        val intent = Intent(context, SplitForegroundService::class.java).apply {
            action = SplitForegroundService.ACTION_START
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }

    fun requestCancel() {
        cancelRequested.set(true)
    }

    fun canRetryFailed(): Boolean = _state.value.failedCount > 0 && lastJobs.isNotEmpty()

    fun retryFailed() {
        val failedKeys = _state.value.results
            .filter { it.status == TrackResultStatus.FAILED }
            .groupBy { it.albumId }
            .mapValues { (_, items) -> items.map { it.trackIndex }.toSet() }
        if (failedKeys.isEmpty()) return

        val retryAlbums = lastJobs.mapNotNull { job ->
            val indices = failedKeys[job.album.id] ?: return@mapNotNull null
            job.album.copy(selectedTrackIndices = indices)
        }
        if (retryAlbums.isEmpty()) return
        enqueueAndStart(
            albums = retryAlbums,
            settings = lastSettings,
            outputTreeUri = lastOutputTreeUri,
            isBatch = retryAlbums.size > 1 || _state.value.isBatch,
        )
    }

    fun reset() {
        cancelRequested.set(false)
        _state.value = SplitJobState()
    }

    /**
     * Executed on Dispatchers.IO inside [SplitForegroundService].
     */
    internal fun executePending(onNotificationUpdate: (SplitJobState) -> Unit) {
        val jobs = pendingJobs
        val settings = pendingSettings
        val overrideOutputTreeUri = pendingOutputTreeUri
        val isBatch = pendingIsBatch

        if (jobs.isEmpty()) {
            _state.update { it.copy(phase = SplitJobPhase.IDLE) }
            return
        }

        val startTimeMs = System.currentTimeMillis()
        val totalTracks = jobs.sumOf { it.selectedTrackIndices.size }.coerceAtLeast(1)
        val allResults = mutableListOf<SplitTrackResult>()
        var completedTracks = 0
        var lastOutputFolderDisplay = ""

        try {
            for ((albumIdx, job) in jobs.withIndex()) {
                if (cancelRequested.get()) break

                val album = job.album
                val albumDisplay = album.albumEdit.title.ifBlank { album.folderName }
                _state.update {
                    it.copy(
                        currentAlbumIndex = albumIdx,
                        currentAlbumName = albumDisplay,
                        elapsedMs = System.currentTimeMillis() - startTimeMs,
                    )
                }
                onNotificationUpdate(_state.value)

                try {
                    val outputFolderName = buildOutputSubfolderName(albumDisplay)
                    val targetTreeUri = overrideOutputTreeUri ?: album.folderUri
                    val targetParentDocId = if (overrideOutputTreeUri != null) {
                        DocumentsContract.getTreeDocumentId(overrideOutputTreeUri)
                    } else {
                        DocumentsContract.getDocumentId(album.folderUri)
                    }
                    val (outDirUri, outDirDocId) = repository.findOrCreateSubfolder(
                        treeUri = targetTreeUri,
                        parentDocId = targetParentDocId,
                        subfolderName = outputFolderName,
                    )
                    lastOutputFolderDisplay = outputFolderName

                    // Check free space before writing this album
                    val freeBytes = repository.getFreeSpaceBytes(targetTreeUri, outDirDocId)
                    if (freeBytes != null && album.estimatedOutputBytes > 0L && freeBytes < album.estimatedOutputBytes) {
                        for (trackIdx in job.selectedTrackIndices) {
                            val editedPlan = album.applyEditsToPlan(trackIdx)
                            allResults += SplitTrackResult(
                                albumId = album.id,
                                albumName = albumDisplay,
                                trackIndex = trackIdx,
                                trackNumber = editedPlan.trackNumber,
                                trackTitle = editedPlan.displayTitle,
                                outputFileName = OutputFileNameFormatter.format(settings.fileNameTemplate, editedPlan),
                                status = TrackResultStatus.FAILED,
                                errorCode = FlacErrorCode.DISK_FULL,
                                errorMessage = "Insufficient free space (need ~${album.estimatedOutputBytes / (1024 * 1024)} MB, free ${freeBytes / (1024 * 1024)} MB)",
                            )
                            completedTracks++
                        }
                        updateStateProgress(completedTracks, totalTracks, startTimeMs, lastOutputFolderDisplay, allResults, outDirUri.toString())
                        continue
                    }

                    // Snapshot existing files in output directory for conflict resolution
                    val existingDocs = repository.listChildren(targetTreeUri, outDirDocId)
                        .filter { !it.isDirectory }
                        .associateBy { it.name.lowercase() }
                        .toMutableMap()

                    // Group selected tracks by source audio file for single-pass streaming decode
                    val grouped = job.selectedTrackIndices.groupBy { album.plans[it].sourceFileName }
                    for ((sourceName, trackIndices) in grouped) {
                        if (cancelRequested.get()) break

                        val safAudio = album.audioFiles[sourceName]
                        if (safAudio == null) {
                            for (trackIdx in trackIndices) {
                                val editedPlan = album.applyEditsToPlan(trackIdx)
                                allResults += SplitTrackResult(
                                    albumId = album.id,
                                    albumName = albumDisplay,
                                    trackIndex = trackIdx,
                                    trackNumber = editedPlan.trackNumber,
                                    trackTitle = editedPlan.displayTitle,
                                    outputFileName = OutputFileNameFormatter.format(settings.fileNameTemplate, editedPlan),
                                    status = TrackResultStatus.FAILED,
                                    errorCode = FlacErrorCode.IO_ERROR,
                                    errorMessage = "Source file '$sourceName' not accessible",
                                )
                                completedTracks++
                            }
                            continue
                        }

                        data class PreparedTrack(
                            val trackIdx: Int,
                            val plan: com.flaccuesplitter.cue.TrackSplitPlan,
                            val finalName: String,
                            val tempDocUri: Uri,
                            val pfd: ParcelFileDescriptor?,
                            val localTempFile: File?,
                            val existingDocToOverwrite: Uri?,
                        )

                        val prepared = mutableListOf<PreparedTrack>()
                        val requests = mutableListOf<FlacTrackRequest>()
                        val baseCompleted = completedTracks

                        for (trackIdx in trackIndices) {
                            val editedPlan = album.applyEditsToPlan(trackIdx)
                            val desiredName = OutputFileNameFormatter.format(settings.fileNameTemplate, editedPlan)
                            val resolvedName = OutputFileNameFormatter.resolveConflict(
                                desiredFileName = desiredName,
                                existingNamesLower = existingDocs.keys,
                                strategy = settings.conflictStrategy,
                            )

                            if (resolvedName == null) {
                                allResults += SplitTrackResult(
                                    albumId = album.id,
                                    albumName = albumDisplay,
                                    trackIndex = trackIdx,
                                    trackNumber = editedPlan.trackNumber,
                                    trackTitle = editedPlan.displayTitle,
                                    outputFileName = desiredName,
                                    status = TrackResultStatus.SKIPPED,
                                )
                                completedTracks++
                                continue
                            }

                            val existingDoc = if (settings.conflictStrategy == ConflictStrategy.OVERWRITE) {
                                existingDocs[resolvedName.lowercase()]?.uri
                            } else {
                                null
                            }
                            // Reserve the chosen name in case two tracks format to the same string
                            existingDocs[resolvedName.lowercase()] = com.flaccuesplitter.app.data.SafEntry(
                                uri = outDirUri, documentId = "", name = resolvedName,
                                mimeType = "audio/flac", sizeBytes = 0L, isDirectory = false,
                            )

                            val tempName = ".flac-split-${UUID.randomUUID()}.tmp"
                            val tempDocUri = DocumentsContract.createDocument(
                                context.contentResolver,
                                outDirUri,
                                "application/octet-stream",
                                tempName,
                            ) ?: throw IOException("Failed to create temp file for '$resolvedName'")

                            var pfd: ParcelFileDescriptor? = runCatching {
                                context.contentResolver.openFileDescriptor(tempDocUri, "rw")
                            }.getOrNull()

                            var localTemp: File? = null
                            val outFd: Int
                            val outPath: String
                            if (pfd != null) {
                                outFd = pfd.fd
                                outPath = ""
                            } else {
                                localTemp = File(context.cacheDir, tempName)
                                outFd = -1
                                outPath = localTemp.absolutePath
                            }

                            prepared += PreparedTrack(
                                trackIdx = trackIdx,
                                plan = editedPlan,
                                finalName = resolvedName,
                                tempDocUri = tempDocUri,
                                pfd = pfd,
                                localTempFile = localTemp,
                                existingDocToOverwrite = existingDoc,
                            )
                            requests += FlacEngine.buildTrackRequest(
                                trackIndex = trackIdx,
                                plan = editedPlan,
                                outputFd = outFd,
                                outputPath = outPath,
                                compressionLevel = settings.compressionLevel,
                                sourceComments = safAudio.metadata.vorbisComments,
                                picture = album.coverPicture,
                            )
                        }

                        if (requests.isEmpty()) continue

                        val groupCount = requests.size
                        val outcomes = try {
                            context.contentResolver.openFileDescriptor(safAudio.uri, "r")?.use { inPfd ->
                                FlacEngine.splitByFd(
                                    inputFd = inPfd.fd,
                                    requests = requests,
                                    onProgress = { curSample, totalSamples, activeTrackIdx ->
                                        val frac = if (totalSamples > 0L) {
                                            (curSample.toFloat() / totalSamples.toFloat()).coerceIn(0f, 1f)
                                        } else {
                                            0f
                                        }
                                        val overall = ((baseCompleted + frac * groupCount) / totalTracks.toFloat()).coerceIn(0f, 1f)
                                        val activeName = prepared.firstOrNull { it.trackIdx == activeTrackIdx }?.finalName ?: ""
                                        _state.update {
                                            it.copy(
                                                currentTrackName = activeName,
                                                overallProgress = overall,
                                                elapsedMs = System.currentTimeMillis() - startTimeMs,
                                                outputFolderName = lastOutputFolderDisplay,
                                                outputFolderUri = outDirUri.toString(),
                                            )
                                        }
                                        onNotificationUpdate(_state.value)
                                        !cancelRequested.get()
                                    },
                                )
                            } ?: throw IOException("Cannot open source file '$sourceName'")
                        } catch (t: Throwable) {
                            prepared.forEach { pt ->
                                runCatching { pt.pfd?.close() }
                                runCatching { pt.localTempFile?.delete() }
                                runCatching { DocumentsContract.deleteDocument(context.contentResolver, pt.tempDocUri) }
                            }
                            throw t
                        }

                        // Finalize each track: close fd, copy if local fallback, rename temp -> final, or cleanup
                        for ((i, pt) in prepared.withIndex()) {
                            val outcome = outcomes.getOrNull(i)
                            runCatching { pt.pfd?.close() }

                            if (outcome != null && outcome.ok && !cancelRequested.get()) {
                                val finalized = runCatching {
                                    if (pt.localTempFile != null) {
                                        context.contentResolver.openOutputStream(pt.tempDocUri, "w")?.use { out ->
                                            pt.localTempFile.inputStream().use { inp -> inp.copyTo(out) }
                                        } ?: throw IOException("Cannot stream to SAF temp document")
                                        pt.localTempFile.delete()
                                    }
                                    if (pt.existingDocToOverwrite != null) {
                                        runCatching { DocumentsContract.deleteDocument(context.contentResolver, pt.existingDocToOverwrite) }
                                    }
                                    val renamed = DocumentsContract.renameDocument(
                                        context.contentResolver,
                                        pt.tempDocUri,
                                        pt.finalName,
                                    ) ?: throw IOException("Failed to rename temp file to '${pt.finalName}'")
                                    renamed
                                }

                                if (finalized.isSuccess) {
                                    allResults += SplitTrackResult(
                                        albumId = album.id,
                                        albumName = albumDisplay,
                                        trackIndex = pt.trackIdx,
                                        trackNumber = pt.plan.trackNumber,
                                        trackTitle = pt.plan.displayTitle,
                                        outputFileName = pt.finalName,
                                        status = TrackResultStatus.SUCCEEDED,
                                        bytesWritten = outcome.bytesWritten,
                                    )
                                } else {
                                    runCatching { pt.localTempFile?.delete() }
                                    runCatching { DocumentsContract.deleteDocument(context.contentResolver, pt.tempDocUri) }
                                    allResults += SplitTrackResult(
                                        albumId = album.id,
                                        albumName = albumDisplay,
                                        trackIndex = pt.trackIdx,
                                        trackNumber = pt.plan.trackNumber,
                                        trackTitle = pt.plan.displayTitle,
                                        outputFileName = pt.finalName,
                                        status = TrackResultStatus.FAILED,
                                        errorCode = FlacErrorCode.IO_ERROR,
                                        errorMessage = finalized.exceptionOrNull()?.message ?: "Rename failed",
                                    )
                                }
                            } else {
                                runCatching { pt.localTempFile?.delete() }
                                runCatching { DocumentsContract.deleteDocument(context.contentResolver, pt.tempDocUri) }
                                val isCancelled = cancelRequested.get() || outcome?.error == FlacErrorCode.CANCELLED
                                allResults += SplitTrackResult(
                                    albumId = album.id,
                                    albumName = albumDisplay,
                                    trackIndex = pt.trackIdx,
                                    trackNumber = pt.plan.trackNumber,
                                    trackTitle = pt.plan.displayTitle,
                                    outputFileName = pt.finalName,
                                    status = if (isCancelled) TrackResultStatus.CANCELLED else TrackResultStatus.FAILED,
                                    errorCode = outcome?.error ?: if (isCancelled) FlacErrorCode.CANCELLED else FlacErrorCode.ENCODE_ERROR,
                                    errorMessage = outcome?.errorMessage ?: if (isCancelled) "Cancelled" else "Unknown error",
                                )
                            }
                            completedTracks++
                            updateStateProgress(completedTracks, totalTracks, startTimeMs, lastOutputFolderDisplay, allResults, outDirUri.toString())
                        }
                    }
                } catch (e: Exception) {
                    // Isolate error per album so batch mode continues cleanly
                    val doneInAlbum = allResults.filter { it.albumId == album.id }.map { it.trackIndex }.toSet()
                    for (trackIdx in job.selectedTrackIndices) {
                        if (trackIdx in doneInAlbum) continue
                        val editedPlan = album.applyEditsToPlan(trackIdx)
                        allResults += SplitTrackResult(
                            albumId = album.id,
                            albumName = albumDisplay,
                            trackIndex = trackIdx,
                            trackNumber = editedPlan.trackNumber,
                            trackTitle = editedPlan.displayTitle,
                            outputFileName = OutputFileNameFormatter.format(settings.fileNameTemplate, editedPlan),
                            status = if (cancelRequested.get()) TrackResultStatus.CANCELLED else TrackResultStatus.FAILED,
                            errorCode = if (cancelRequested.get()) FlacErrorCode.CANCELLED else FlacErrorCode.IO_ERROR,
                            errorMessage = e.message ?: "Album processing error",
                        )
                        completedTracks++
                    }
                    updateStateProgress(completedTracks, totalTracks, startTimeMs, lastOutputFolderDisplay, allResults, null)
                    if (!isBatch) break
                }
            }

            val finalPhase = when {
                cancelRequested.get() -> SplitJobPhase.CANCELLED
                allResults.any { it.status == TrackResultStatus.SUCCEEDED } -> SplitJobPhase.FINISHED
                allResults.any { it.status == TrackResultStatus.SKIPPED } && allResults.none { it.status == TrackResultStatus.FAILED } -> SplitJobPhase.FINISHED
                else -> SplitJobPhase.FAILED
            }

            _state.update {
                it.copy(
                    phase = finalPhase,
                    overallProgress = if (finalPhase == SplitJobPhase.FINISHED) 1f else it.overallProgress,
                    completedTracks = completedTracks,
                    elapsedMs = System.currentTimeMillis() - startTimeMs,
                    outputFolderName = lastOutputFolderDisplay,
                    results = allResults.toList(),
                )
            }
            onNotificationUpdate(_state.value)
        } catch (t: Throwable) {
            _state.update {
                it.copy(
                    phase = SplitJobPhase.FAILED,
                    elapsedMs = System.currentTimeMillis() - startTimeMs,
                    results = allResults.toList(),
                    errorMessage = t.message ?: "Unexpected error",
                )
            }
            onNotificationUpdate(_state.value)
        }
    }

    private fun updateStateProgress(
        completed: Int,
        total: Int,
        startMs: Long,
        outputFolderName: String,
        results: List<SplitTrackResult>,
        outputUri: String?,
    ) {
        _state.update {
            it.copy(
                completedTracks = completed,
                overallProgress = (completed.toFloat() / total.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f),
                elapsedMs = System.currentTimeMillis() - startMs,
                outputFolderName = outputFolderName,
                outputFolderUri = outputUri ?: it.outputFolderUri,
                results = results.toList(),
            )
        }
    }

    private fun buildOutputSubfolderName(albumName: String): String {
        val clean = albumName
            .replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "_")
            .trim()
            .trimEnd('.', ' ')
            .ifEmpty { "Album" }
        return "$clean (split)"
    }
}
