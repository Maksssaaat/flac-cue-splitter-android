package com.flaccuesplitter.cue

data class AudioFileInfo(
    val fileName: String,
    val sampleRate: Int,
    val totalSamples: Long,
    val channels: Int = 2,
    val bitsPerSample: Int = 16,
)

data class SplitOptions(
    val includePregapInPrevious: Boolean = true,
    val preserveHtoa: Boolean = true,
)

data class TrackSplitPlan(
    val trackNumber: Int,
    val isHtoa: Boolean,
    val sourceFileName: String,
    val startSample: Long,
    val endSample: Long,
    val sampleRate: Int,
    val totalSamples: Long,
    val channels: Int,
    val bitsPerSample: Int,
    val track: CueTrack,
    val album: CueSheet,
    val hasPregapIncluded: Boolean,
    val totalAudioTracks: Int,
    val warnings: List<CueWarning> = emptyList(),
) {
    val sampleCount: Long get() = (endSample - startSample).coerceAtLeast(0L)
    val durationFormatted: String get() = CueTime.formatDurationSamples(sampleCount, sampleRate)
    val displayTitle: String
        get() = when {
            isHtoa && track.title.isNullOrBlank() -> "HTOA"
            !track.title.isNullOrBlank() -> track.title
            else -> "Track %02d".format(trackNumber)
        }
    val displayArtist: String?
        get() = track.performer?.takeIf { it.isNotBlank() }
            ?: album.performer?.takeIf { it.isNotBlank() }
}

data class SplitPlanResult(
    val plans: List<TrackSplitPlan>,
    val warnings: List<CueWarning>,
    val resolvedFiles: Map<String, ResolvedAudioFile>,
)

object SplitPlanBuilder {

    fun build(
        cueSheet: CueSheet,
        audioFiles: Map<String, AudioFileInfo>,
        options: SplitOptions = SplitOptions(),
    ): SplitPlanResult {
        val allWarnings = mutableListOf<CueWarning>()
        allWarnings += cueSheet.warnings

        val resolvedMap = linkedMapOf<String, ResolvedAudioFile>()
        val draftPlans = mutableListOf<TrackSplitPlan>()

        val audioFilesByLower = audioFiles.entries.associate { it.key.lowercase() to it.value }

        for (cueFile in cueSheet.files) {
            val resolved = AudioFileResolver.resolve(cueFile.fileName, audioFiles.keys)
            resolvedMap[cueFile.fileName] = resolved

            if (resolved.resolvedName == null) {
                allWarnings += CueWarning(
                    code = CueWarningCode.MISSING_AUDIO_FILE,
                    message = "Audio file not found for '${cueFile.fileName}'",
                    severity = CueWarningSeverity.ERROR,
                )
                continue
            }

            if (resolved.substitutedFromWav) {
                allWarnings += CueWarning(
                    code = CueWarningCode.WAV_SUBSTITUTED_WITH_FLAC,
                    message = "Using '${resolved.resolvedName}' instead of '${cueFile.fileName}'",
                    severity = CueWarningSeverity.INFO,
                )
            }

            val info = audioFiles[resolved.resolvedName]
                ?: audioFilesByLower[resolved.resolvedName.lowercase()]
            if (info == null || info.sampleRate <= 0 || info.totalSamples <= 0L) {
                allWarnings += CueWarning(
                    code = CueWarningCode.MISSING_AUDIO_FILE,
                    message = "Invalid audio info for '${resolved.resolvedName}'",
                    severity = CueWarningSeverity.ERROR,
                )
                continue
            }

            val audioTracks = mutableListOf<CueTrack>()
            for (track in cueFile.tracks) {
                if (!track.isAudio) {
                    allWarnings += CueWarning(
                        code = CueWarningCode.NON_AUDIO_TRACK_SKIPPED,
                        message = "Skipping non-AUDIO track %02d (%s)".format(track.number, track.dataType),
                        severity = CueWarningSeverity.INFO,
                    )
                    continue
                }
                if (track.pregap != null && track.pregap.totalFrames > 0L) {
                    allWarnings += CueWarning(
                        code = CueWarningCode.PREGAP_NOT_INSERTED,
                        message = "Track %02d has PREGAP %s (metadata preserved; silence not synthesized for bit-exact splitting)"
                            .format(track.number, track.pregap.toFormattedString()),
                        severity = CueWarningSeverity.INFO,
                    )
                }
                audioTracks += track
            }

            if (audioTracks.isEmpty()) continue

            // Filter tracks with valid INDEX 01 and resolve samples
            data class TrackBounds(
                val track: CueTrack,
                val idx00Sample: Long?,
                val idx01Sample: Long,
                val trackWarnings: MutableList<CueWarning>,
            )

            val boundedTracks = mutableListOf<TrackBounds>()
            var lastIdx01 = -1L

            for (track in audioTracks) {
                val trackWarnings = mutableListOf<CueWarning>()
                val idx01 = track.index01
                if (idx01 == null) {
                    allWarnings += CueWarning(
                        code = CueWarningCode.MISSING_INDEX_01,
                        message = "Track %02d is missing INDEX 01".format(track.number),
                        severity = CueWarningSeverity.ERROR,
                    )
                    continue
                }

                val idx01Sample = idx01.resolveSample(info.sampleRate)
                if (idx01Sample < 0L) {
                    allWarnings += CueWarning(
                        code = CueWarningCode.INVALID_INDEX,
                        message = "Track %02d has negative INDEX 01 sample offset".format(track.number),
                        severity = CueWarningSeverity.ERROR,
                    )
                    continue
                }
                if (idx01Sample >= info.totalSamples) {
                    allWarnings += CueWarning(
                        code = CueWarningCode.INDEX_OUT_OF_RANGE,
                        message = "Track %02d INDEX 01 (%s) is at or beyond end of file"
                            .format(track.number, idx01.time.toFormattedString()),
                        severity = CueWarningSeverity.ERROR,
                    )
                    continue
                }
                if (lastIdx01 >= 0L && idx01Sample <= lastIdx01) {
                    allWarnings += CueWarning(
                        code = CueWarningCode.NON_MONOTONIC_INDEX,
                        message = "Track %02d INDEX 01 (%s) does not advance past previous track"
                            .format(track.number, idx01.time.toFormattedString()),
                        severity = CueWarningSeverity.ERROR,
                    )
                    continue
                }

                val idx00 = track.index00
                val idx00Sample = if (idx00 != null) {
                    val s = idx00.resolveSample(info.sampleRate)
                    when {
                        s < 0L -> {
                            trackWarnings += CueWarning(
                                code = CueWarningCode.INVALID_INDEX,
                                message = "Track %02d has negative INDEX 00; ignored".format(track.number),
                                severity = CueWarningSeverity.WARNING,
                            )
                            null
                        }
                        s > idx01Sample -> {
                            trackWarnings += CueWarning(
                                code = CueWarningCode.INVALID_INDEX,
                                message = "Track %02d INDEX 00 is after INDEX 01; ignored".format(track.number),
                                severity = CueWarningSeverity.WARNING,
                            )
                            null
                        }
                        else -> s
                    }
                } else {
                    null
                }

                lastIdx01 = idx01Sample
                boundedTracks += TrackBounds(track, idx00Sample, idx01Sample, trackWarnings)
            }

            // Detect HTOA on the first track of this file
            if (boundedTracks.isNotEmpty() && options.preserveHtoa) {
                val first = boundedTracks.first()
                val htoaStart = first.idx00Sample ?: if (first.idx01Sample > 0L) 0L else null
                if (htoaStart != null && first.idx01Sample > htoaStart) {
                    // Only emit HTOA if track number is 01 (or single-file first track with real pre-gap audio)
                    val htoaTrackNumber = if (first.track.number == 1) 0 else 0
                    val htoaCueTrack = CueTrack(
                        number = htoaTrackNumber,
                        dataType = "AUDIO",
                        title = "HTOA",
                        performer = first.track.performer ?: cueSheet.performer,
                        flags = first.track.flags,
                        indices = listOf(
                            CueIndex(
                                number = 1,
                                time = CueTime.fromSamples(htoaStart, info.sampleRate),
                                exactSampleOffset = htoaStart,
                            ),
                        ),
                    )
                    draftPlans += TrackSplitPlan(
                        trackNumber = 0,
                        isHtoa = true,
                        sourceFileName = resolved.resolvedName,
                        startSample = htoaStart,
                        endSample = first.idx01Sample,
                        sampleRate = info.sampleRate,
                        totalSamples = info.totalSamples,
                        channels = info.channels,
                        bitsPerSample = info.bitsPerSample,
                        track = htoaCueTrack,
                        album = cueSheet,
                        hasPregapIncluded = false,
                        totalAudioTracks = 0,
                        warnings = emptyList(),
                    )
                }
            }

            for (i in boundedTracks.indices) {
                val cur = boundedTracks[i]
                val next = boundedTracks.getOrNull(i + 1)

                val startSample = cur.idx01Sample
                var hasPregapIncluded = false
                var endSample = when {
                    next == null -> info.totalSamples
                    options.includePregapInPrevious -> {
                        if (next.idx00Sample != null && next.idx00Sample < next.idx01Sample) {
                            hasPregapIncluded = true
                        }
                        next.idx01Sample
                    }
                    else -> {
                        val nextIdx00 = next.idx00Sample
                        if (nextIdx00 != null && nextIdx00 > startSample) nextIdx00 else next.idx01Sample
                    }
                }

                if (endSample > info.totalSamples) {
                    cur.trackWarnings += CueWarning(
                        code = CueWarningCode.INDEX_CLAMPED,
                        message = "Track %02d end clamped to file length".format(cur.track.number),
                        severity = CueWarningSeverity.WARNING,
                    )
                    endSample = info.totalSamples
                }

                if (endSample <= startSample) {
                    allWarnings += CueWarning(
                        code = CueWarningCode.INVALID_INDEX,
                        message = "Track %02d has zero or negative duration; skipped".format(cur.track.number),
                        severity = CueWarningSeverity.ERROR,
                    )
                    continue
                }

                allWarnings += cur.trackWarnings
                draftPlans += TrackSplitPlan(
                    trackNumber = cur.track.number,
                    isHtoa = false,
                    sourceFileName = resolved.resolvedName,
                    startSample = startSample,
                    endSample = endSample,
                    sampleRate = info.sampleRate,
                    totalSamples = info.totalSamples,
                    channels = info.channels,
                    bitsPerSample = info.bitsPerSample,
                    track = cur.track,
                    album = cueSheet,
                    hasPregapIncluded = hasPregapIncluded,
                    totalAudioTracks = 0,
                    warnings = cur.trackWarnings.toList(),
                )
            }
        }

        val regularTrackCount = draftPlans.count { !it.isHtoa }
        val finalPlans = draftPlans.map { it.copy(totalAudioTracks = regularTrackCount) }

        return SplitPlanResult(
            plans = finalPlans,
            warnings = allWarnings,
            resolvedFiles = resolvedMap,
        )
    }
}
