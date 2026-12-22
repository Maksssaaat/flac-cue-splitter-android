package com.flaccuesplitter.cue

data class EmbeddedCueIndex(
    val number: Int,
    val offsetSamples: Long,
)

data class EmbeddedCueTrack(
    val number: Int,
    val offsetSamples: Long,
    val isrc: String? = null,
    val isAudio: Boolean = true,
    val preEmphasis: Boolean = false,
    val indices: List<EmbeddedCueIndex> = emptyList(),
)

data class EmbeddedCueSheet(
    val mediaCatalogNumber: String? = null,
    val leadInSamples: Long = 0L,
    val isCompactDisc: Boolean = true,
    val tracks: List<EmbeddedCueTrack> = emptyList(),
)

object EmbeddedCueSheetConverter {

    private const val LEAD_OUT_TRACK_NUMBER = 170
    private const val CD_LEAD_OUT_TRACK_NUMBER = 255

    /**
     * Converts a FLAC embedded CUESHEET metadata block into the shared [CueSheet] model.
     * Exact sample offsets are preserved via [CueIndex.exactSampleOffset] so high-res
     * streams (e.g. 96/192 kHz) stay sample-exact.
     */
    fun toCueSheet(
        embedded: EmbeddedCueSheet,
        audioFileName: String,
        sampleRate: Int,
        vorbisComments: Map<String, String> = emptyMap(),
    ): CueSheet {
        val safeRate = if (sampleRate > 0) sampleRate else 44100
        val upperComments = vorbisComments.mapKeys { it.key.uppercase() }

        val rem = linkedMapOf<String, String>()
        upperComments["DATE"]?.let { rem["DATE"] = it }
        upperComments["GENRE"]?.let { rem["GENRE"] = it }
        upperComments["DISCID"]?.let { rem["DISCID"] = it }
        upperComments["COMMENT"]?.let { rem["COMMENT"] = it }
        upperComments["DISCNUMBER"]?.let { rem["DISCNUMBER"] = it }
        upperComments["DISCTOTAL"]?.let { rem["DISCTOTAL"] = it }
        upperComments["COMPOSER"]?.let { rem["COMPOSER"] = it }

        val tracks = embedded.tracks
            .filter { it.number != LEAD_OUT_TRACK_NUMBER && it.number != CD_LEAD_OUT_TRACK_NUMBER }
            .map { trk ->
                val indices = if (trk.indices.isNotEmpty()) {
                    trk.indices.map { idx ->
                        val absSamples = trk.offsetSamples + idx.offsetSamples
                        CueIndex(
                            number = idx.number,
                            time = CueTime.fromSamples(absSamples, safeRate),
                            exactSampleOffset = absSamples,
                        )
                    }.sortedBy { it.number }
                } else {
                    listOf(
                        CueIndex(
                            number = 1,
                            time = CueTime.fromSamples(trk.offsetSamples, safeRate),
                            exactSampleOffset = trk.offsetSamples,
                        ),
                    )
                }

                val flags = buildSet {
                    if (trk.preEmphasis) add(CueFlag.PRE)
                    if (!trk.isAudio) add(CueFlag.DATA)
                }

                val paddedNum = "%02d".format(trk.number)
                val titleFromTag = upperComments["TRACK_${paddedNum}_TITLE"]
                    ?: upperComments["TRACK${trk.number}_TITLE"]
                val artistFromTag = upperComments["TRACK_${paddedNum}_ARTIST"]
                    ?: upperComments["TRACK${trk.number}_ARTIST"]

                CueTrack(
                    number = trk.number,
                    dataType = if (trk.isAudio) "AUDIO" else "MODE1/2352",
                    title = titleFromTag?.takeIf { it.isNotBlank() },
                    performer = artistFromTag?.takeIf { it.isNotBlank() },
                    isrc = trk.isrc?.trim()?.ifEmpty { null },
                    flags = flags,
                    indices = indices,
                )
            }

        val catalog = embedded.mediaCatalogNumber?.trim()?.ifEmpty { null }
            ?: upperComments["CATALOG"]

        return CueSheet(
            catalog = catalog,
            title = upperComments["ALBUM"]?.takeIf { it.isNotBlank() },
            performer = (upperComments["ALBUMARTIST"] ?: upperComments["ARTIST"])?.takeIf { it.isNotBlank() },
            songwriter = upperComments["SONGWRITER"]?.takeIf { it.isNotBlank() },
            rem = rem,
            files = listOf(
                CueFile(
                    fileName = audioFileName,
                    fileType = "FLAC",
                    tracks = tracks,
                ),
            ),
            detectedEncoding = CueEncoding.UTF_8,
            source = CueSource.EMBEDDED_CUESHEET,
            warnings = emptyList(),
        )
    }
}
