package com.flaccuesplitter.cue

enum class CueEncoding(val charsetName: String?, val displayName: String) {
    AUTO(null, "Auto"),
    UTF_8("UTF-8", "UTF-8"),
    UTF_16_LE("UTF-16LE", "UTF-16 LE"),
    UTF_16_BE("UTF-16BE", "UTF-16 BE"),
    WINDOWS_1251("windows-1251", "Windows-1251"),
    SHIFT_JIS("Shift_JIS", "Shift-JIS"),
}

enum class CueSource {
    EXTERNAL_CUE,
    EMBEDDED_CUESHEET,
}

enum class CueFlag(val token: String) {
    DCP("DCP"),
    FOUR_CH("4CH"),
    PRE("PRE"),
    SCMS("SCMS"),
    DATA("DATA");

    companion object {
        fun fromToken(token: String): CueFlag? =
            entries.firstOrNull { it.token.equals(token, ignoreCase = true) }
    }
}

enum class CueWarningSeverity {
    INFO,
    WARNING,
    ERROR,
}

enum class CueWarningCode {
    SYNTAX_ERROR,
    UNKNOWN_COMMAND,
    INVALID_TIME,
    INVALID_INDEX,
    MISSING_INDEX_01,
    INDEX_OUT_OF_RANGE,
    INDEX_CLAMPED,
    NON_MONOTONIC_INDEX,
    DUPLICATE_TRACK,
    DUPLICATE_INDEX,
    NON_AUDIO_TRACK_SKIPPED,
    WAV_SUBSTITUTED_WITH_FLAC,
    MISSING_AUDIO_FILE,
    ENCODING_FALLBACK,
    PREGAP_NOT_INSERTED,
}

data class CueWarning(
    val code: CueWarningCode,
    val message: String,
    val severity: CueWarningSeverity = CueWarningSeverity.WARNING,
    val lineNumber: Int? = null,
)

data class CueTime(
    val minutes: Int,
    val seconds: Int,
    val frames: Int,
) : Comparable<CueTime> {
    val totalFrames: Long
        get() = (minutes.toLong() * 60L + seconds.toLong()) * FRAMES_PER_SECOND + frames.toLong()

    /**
     * Converts CUE MM:SS:FF time into a sample offset using exact Long arithmetic:
     * sample = totalFrames * sampleRate / 75
     */
    fun toSample(sampleRate: Int): Long {
        require(sampleRate > 0) { "sampleRate must be positive, got $sampleRate" }
        return (totalFrames * sampleRate.toLong()) / FRAMES_PER_SECOND
    }

    fun toFormattedString(): String =
        "%02d:%02d:%02d".format(minutes, seconds, frames)

    override fun compareTo(other: CueTime): Int =
        this.totalFrames.compareTo(other.totalFrames)

    companion object {
        const val FRAMES_PER_SECOND: Long = 75L

        private val TIME_REGEX = Regex("""^(\d{1,3}):(\d{1,2}):(\d{1,2})$""")

        fun parse(raw: String): CueTime? {
            val match = TIME_REGEX.matchEntire(raw.trim()) ?: return null
            val minutes = match.groupValues[1].toIntOrNull() ?: return null
            val seconds = match.groupValues[2].toIntOrNull() ?: return null
            val frames = match.groupValues[3].toIntOrNull() ?: return null
            if (minutes < 0 || seconds !in 0..59 || frames !in 0..74) return null
            return CueTime(minutes, seconds, frames)
        }

        fun fromSamples(sample: Long, sampleRate: Int): CueTime {
            require(sampleRate > 0) { "sampleRate must be positive" }
            val safeSample = sample.coerceAtLeast(0L)
            val totalFrames = (safeSample * FRAMES_PER_SECOND) / sampleRate.toLong()
            val frames = (totalFrames % FRAMES_PER_SECOND).toInt()
            val totalSeconds = totalFrames / FRAMES_PER_SECOND
            val seconds = (totalSeconds % 60L).toInt()
            val minutes = (totalSeconds / 60L).toInt()
            return CueTime(minutes, seconds, frames)
        }

        fun formatDurationSamples(samples: Long, sampleRate: Int): String {
            if (sampleRate <= 0 || samples <= 0L) return "0:00"
            val totalSeconds = samples / sampleRate.toLong()
            val hours = totalSeconds / 3600L
            val minutes = (totalSeconds % 3600L) / 60L
            val seconds = totalSeconds % 60L
            return if (hours > 0) {
                "%d:%02d:%02d".format(hours, minutes, seconds)
            } else {
                "%d:%02d".format(minutes, seconds)
            }
        }
    }
}

data class CueIndex(
    val number: Int,
    val time: CueTime,
    /**
     * Exact sample offset override used when parsed from an embedded FLAC CUESHEET
     * so non-CD sample rates (e.g. 96/192 kHz) preserve exact sample positions.
     */
    val exactSampleOffset: Long? = null,
) {
    fun resolveSample(sampleRate: Int): Long = exactSampleOffset ?: time.toSample(sampleRate)
}

data class CueTrack(
    val number: Int,
    val dataType: String = "AUDIO",
    val title: String? = null,
    val performer: String? = null,
    val songwriter: String? = null,
    val isrc: String? = null,
    val flags: Set<CueFlag> = emptySet(),
    val pregap: CueTime? = null,
    val postgap: CueTime? = null,
    val indices: List<CueIndex> = emptyList(),
    val rem: Map<String, String> = emptyMap(),
) {
    val isAudio: Boolean get() = dataType.equals("AUDIO", ignoreCase = true)
    val index00: CueIndex? get() = indices.firstOrNull { it.number == 0 }
    val index01: CueIndex? get() = indices.firstOrNull { it.number == 1 }
}

data class CueFile(
    val fileName: String,
    val fileType: String = "WAVE",
    val tracks: List<CueTrack> = emptyList(),
)

data class CueSheet(
    val catalog: String? = null,
    val title: String? = null,
    val performer: String? = null,
    val songwriter: String? = null,
    val cdTextFile: String? = null,
    val rem: Map<String, String> = emptyMap(),
    val files: List<CueFile> = emptyList(),
    val detectedEncoding: CueEncoding = CueEncoding.UTF_8,
    val source: CueSource = CueSource.EXTERNAL_CUE,
    val warnings: List<CueWarning> = emptyList(),
) {
    val allTracks: List<Pair<CueFile, CueTrack>>
        get() = files.flatMap { file -> file.tracks.map { track -> file to track } }

    val date: String? get() = rem["DATE"] ?: rem["YEAR"]
    val genre: String? get() = rem["GENRE"]
    val discId: String? get() = rem["DISCID"]
    val comment: String? get() = rem["COMMENT"]
    val discNumber: String? get() = rem["DISCNUMBER"] ?: rem["DISC"]
    val discTotal: String? get() = rem["DISCTOTAL"] ?: rem["TOTALDISCS"]
    val composer: String? get() = rem["COMPOSER"] ?: songwriter
}

data class CueParseResult(
    val cueSheet: CueSheet,
    val detectedEncoding: CueEncoding,
    val warnings: List<CueWarning>,
)
