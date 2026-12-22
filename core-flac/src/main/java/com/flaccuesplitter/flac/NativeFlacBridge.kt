package com.flaccuesplitter.flac

enum class FlacErrorCode(val code: Int) {
    OK(0),
    IO_ERROR(1),
    CORRUPT_FLAC(2),
    INVALID_ARGS(3),
    CANCELLED(4),
    DISK_FULL(5),
    ENCODE_ERROR(6);

    companion object {
        fun fromCode(code: Int): FlacErrorCode =
            entries.firstOrNull { it.code == code } ?: ENCODE_ERROR
    }
}

class FlacCueSheetIndex(
    @JvmField val number: Int,
    @JvmField val offsetSamples: Long,
)

class FlacCueSheetTrack(
    @JvmField val number: Int,
    @JvmField val offsetSamples: Long,
    @JvmField val isrc: String,
    @JvmField val isAudio: Boolean,
    @JvmField val preEmphasis: Boolean,
    @JvmField val indices: Array<FlacCueSheetIndex>,
)

class FlacPictureData(
    @JvmField val pictureType: Int,
    @JvmField val mimeType: String,
    @JvmField val description: String,
    @JvmField val width: Int,
    @JvmField val height: Int,
    @JvmField val depth: Int,
    @JvmField val colors: Int,
    @JvmField val data: ByteArray,
)

class FlacInspectResult(
    @JvmField val ok: Boolean,
    @JvmField val errorCode: Int,
    @JvmField val errorMessage: String,
    @JvmField val sampleRate: Int,
    @JvmField val channels: Int,
    @JvmField val bitsPerSample: Int,
    @JvmField val totalSamples: Long,
    @JvmField val md5Hex: String,
    @JvmField val commentKeys: Array<String>,
    @JvmField val commentValues: Array<String>,
    @JvmField val hasEmbeddedCueSheet: Boolean,
    @JvmField val cueMediaCatalogNumber: String,
    @JvmField val cueLeadInSamples: Long,
    @JvmField val cueIsCompactDisc: Boolean,
    @JvmField val cueTracks: Array<FlacCueSheetTrack>,
    @JvmField val picture: FlacPictureData?,
)

class FlacTrackRequest(
    @JvmField val trackIndex: Int,
    @JvmField val startSample: Long,
    @JvmField val endSample: Long,
    @JvmField val outputFd: Int,
    @JvmField val outputPath: String,
    @JvmField val compressionLevel: Int,
    @JvmField val commentKeys: Array<String>,
    @JvmField val commentValues: Array<String>,
    @JvmField val picture: FlacPictureData?,
)

class FlacTrackOutcome(
    @JvmField val trackIndex: Int,
    @JvmField val ok: Boolean,
    @JvmField val errorCode: Int,
    @JvmField val errorMessage: String,
    @JvmField val samplesWritten: Long,
    @JvmField val bytesWritten: Long,
) {
    val error: FlacErrorCode get() = FlacErrorCode.fromCode(errorCode)
}

interface NativeProgressCallback {
    /** Return false to cancel splitting immediately. */
    fun onProgress(currentSample: Long, totalSamples: Long, currentTrackIndex: Int): Boolean
}

object NativeFlacBridge {
    init {
        System.loadLibrary("flac_cue_jni")
    }

    external fun nativeInspect(inputFd: Int, inputPath: String): FlacInspectResult

    external fun nativeSplitTracks(
        inputFd: Int,
        inputPath: String,
        trackRequests: Array<FlacTrackRequest>,
        progressCallback: NativeProgressCallback?,
    ): Array<FlacTrackOutcome>

    external fun nativeGenerateTestFlac(
        outputPath: String,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int,
        totalSamples: Long,
        compressionLevel: Int,
        commentKeys: Array<String>,
        commentValues: Array<String>,
        picture: FlacPictureData?,
        cueTrackOffsets: LongArray?,
    ): String?

    external fun nativeVerifyConcatenatedPcmEqual(
        originalPath: String,
        trackPaths: Array<String>,
    ): String?
}
