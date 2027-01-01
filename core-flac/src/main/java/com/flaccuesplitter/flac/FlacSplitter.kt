package com.flaccuesplitter.flac

import com.flaccuesplitter.cue.AudioFileInfo
import com.flaccuesplitter.cue.CoverArtHelper
import com.flaccuesplitter.cue.CueSheet
import com.flaccuesplitter.cue.EmbeddedCueIndex
import com.flaccuesplitter.cue.EmbeddedCueSheet
import com.flaccuesplitter.cue.EmbeddedCueSheetConverter
import com.flaccuesplitter.cue.EmbeddedCueTrack
import com.flaccuesplitter.cue.MetadataBuilder
import com.flaccuesplitter.cue.TrackSplitPlan
import java.io.File
import java.io.IOException
import java.util.UUID

data class FlacFileMetadata(
    val ok: Boolean,
    val errorCode: FlacErrorCode,
    val errorMessage: String,
    val sampleRate: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val totalSamples: Long,
    val md5Hex: String,
    val vorbisComments: Map<String, String>,
    val embeddedCueSheet: EmbeddedCueSheet?,
    val embeddedPicture: FlacPictureData?,
) {
    fun toAudioFileInfo(fileName: String): AudioFileInfo = AudioFileInfo(
        fileName = fileName,
        sampleRate = sampleRate,
        totalSamples = totalSamples,
        channels = channels,
        bitsPerSample = bitsPerSample,
    )

    fun toEmbeddedCueModel(audioFileName: String): CueSheet? {
        val cue = embeddedCueSheet ?: return null
        return EmbeddedCueSheetConverter.toCueSheet(
            embedded = cue,
            audioFileName = audioFileName,
            sampleRate = sampleRate,
            vorbisComments = vorbisComments,
        )
    }
}

object FlacEngine {

    fun inspectPath(path: String): FlacFileMetadata =
        mapInspectResult(NativeFlacBridge.nativeInspect(inputFd = -1, inputPath = path))

    fun inspectFd(fd: Int): FlacFileMetadata =
        mapInspectResult(NativeFlacBridge.nativeInspect(inputFd = fd, inputPath = ""))

    fun buildPictureFromBytes(
        bytes: ByteArray,
        fileName: String? = null,
        description: String = "",
    ): FlacPictureData? {
        val info = CoverArtHelper.inspectImageBytes(bytes, fileName) ?: return null
        return FlacPictureData(
            pictureType = info.pictureType,
            mimeType = info.mimeType,
            description = description,
            width = info.width,
            height = info.height,
            depth = info.depth,
            colors = info.colors,
            data = bytes,
        )
    }

    fun buildTrackRequest(
        trackIndex: Int,
        plan: TrackSplitPlan,
        outputFd: Int = -1,
        outputPath: String = "",
        compressionLevel: Int = 5,
        sourceComments: Map<String, String> = emptyMap(),
        picture: FlacPictureData? = null,
    ): FlacTrackRequest {
        val comments = MetadataBuilder.buildVorbisComments(plan, sourceComments)
        val keys = Array(comments.size) { comments[it].first }
        val values = Array(comments.size) { comments[it].second }
        return FlacTrackRequest(
            trackIndex = trackIndex,
            startSample = plan.startSample,
            endSample = plan.endSample,
            outputFd = outputFd,
            outputPath = outputPath,
            compressionLevel = compressionLevel.coerceIn(0, 8),
            commentKeys = keys,
            commentValues = values,
            picture = picture,
        )
    }

    fun splitByFd(
        inputFd: Int,
        requests: List<FlacTrackRequest>,
        onProgress: ((currentSample: Long, totalSamples: Long, currentTrackIndex: Int) -> Boolean)? = null,
    ): List<FlacTrackOutcome> {
        val cb = onProgress?.let { fn ->
            object : NativeProgressCallback {
                override fun onProgress(currentSample: Long, totalSamples: Long, currentTrackIndex: Int): Boolean =
                    fn(currentSample, totalSamples, currentTrackIndex)
            }
        }
        return NativeFlacBridge.nativeSplitTracks(
            inputFd = inputFd,
            inputPath = "",
            trackRequests = requests.toTypedArray(),
            progressCallback = cb,
        ).toList()
    }

    /**
     * Splits tracks from a filesystem path using temporary files and atomic rename after success.
     * Source file is never modified; temporary files are cleaned up on failure or cancellation.
     */
    fun splitToFilesAtomically(
        inputPath: String,
        tracks: List<Pair<TrackSplitPlan, File>>,
        compressionLevel: Int = 5,
        sourceComments: Map<String, String> = emptyMap(),
        picture: FlacPictureData? = null,
        onProgress: ((currentSample: Long, totalSamples: Long, currentTrackIndex: Int) -> Boolean)? = null,
    ): List<FlacTrackOutcome> {
        if (tracks.isEmpty()) return emptyList()

        val tempFiles = ArrayList<File>(tracks.size)
        val requests = ArrayList<FlacTrackRequest>(tracks.size)

        try {
            for ((index, pair) in tracks.withIndex()) {
                val (plan, finalFile) = pair
                finalFile.parentFile?.mkdirs()
                val tmp = File(finalFile.parentFile ?: File("."), ".flac-split-${UUID.randomUUID()}.tmp")
                tempFiles += tmp
                requests += buildTrackRequest(
                    trackIndex = index,
                    plan = plan,
                    outputFd = -1,
                    outputPath = tmp.absolutePath,
                    compressionLevel = compressionLevel,
                    sourceComments = sourceComments,
                    picture = picture,
                )
            }

            val cb = onProgress?.let { fn ->
                object : NativeProgressCallback {
                    override fun onProgress(currentSample: Long, totalSamples: Long, currentTrackIndex: Int): Boolean =
                        fn(currentSample, totalSamples, currentTrackIndex)
                }
            }

            val outcomes = NativeFlacBridge.nativeSplitTracks(
                inputFd = -1,
                inputPath = inputPath,
                trackRequests = requests.toTypedArray(),
                progressCallback = cb,
            )

            return outcomes.mapIndexed { idx, outcome ->
                val tmp = tempFiles[idx]
                val finalFile = tracks[idx].second
                if (outcome.ok) {
                    try {
                        if (finalFile.exists() && !finalFile.delete()) {
                            tmp.delete()
                            FlacTrackOutcome(
                                outcome.trackIndex, false, FlacErrorCode.IO_ERROR.code,
                                "Cannot overwrite existing file ${finalFile.name}", 0L, 0L,
                            )
                        } else if (!tmp.renameTo(finalFile)) {
                            tmp.copyTo(finalFile, overwrite = true)
                            tmp.delete()
                            outcome
                        } else {
                            outcome
                        }
                    } catch (e: IOException) {
                        tmp.delete()
                        FlacTrackOutcome(
                            outcome.trackIndex, false, FlacErrorCode.IO_ERROR.code,
                            e.message ?: "Failed to finalize ${finalFile.name}", 0L, 0L,
                        )
                    }
                } else {
                    tmp.delete()
                    outcome
                }
            }
        } catch (t: Throwable) {
            tempFiles.forEach { runCatching { it.delete() } }
            throw t
        }
    }

    private fun mapInspectResult(raw: FlacInspectResult): FlacFileMetadata {
        val comments = linkedMapOf<String, String>()
        val count = minOf(raw.commentKeys.size, raw.commentValues.size)
        for (i in 0 until count) {
            val k = raw.commentKeys[i].uppercase()
            val v = raw.commentValues[i]
            val prev = comments[k]
            comments[k] = if (prev.isNullOrEmpty()) v else "$prev; $v"
        }

        val embeddedCue = if (raw.hasEmbeddedCueSheet && raw.cueTracks.isNotEmpty()) {
            EmbeddedCueSheet(
                mediaCatalogNumber = raw.cueMediaCatalogNumber.ifBlank { null },
                leadInSamples = raw.cueLeadInSamples,
                isCompactDisc = raw.cueIsCompactDisc,
                tracks = raw.cueTracks.map { t ->
                    EmbeddedCueTrack(
                        number = t.number,
                        offsetSamples = t.offsetSamples,
                        isrc = t.isrc.ifBlank { null },
                        isAudio = t.isAudio,
                        preEmphasis = t.preEmphasis,
                        indices = t.indices.map { idx ->
                            EmbeddedCueIndex(number = idx.number, offsetSamples = idx.offsetSamples)
                        },
                    )
                },
            )
        } else {
            null
        }

        return FlacFileMetadata(
            ok = raw.ok,
            errorCode = FlacErrorCode.fromCode(raw.errorCode),
            errorMessage = raw.errorMessage,
            sampleRate = raw.sampleRate,
            channels = raw.channels,
            bitsPerSample = raw.bitsPerSample,
            totalSamples = raw.totalSamples,
            md5Hex = raw.md5Hex,
            vorbisComments = comments,
            embeddedCueSheet = embeddedCue,
            embeddedPicture = raw.picture,
        )
    }
}
