package com.flaccuesplitter.cue

object MetadataBuilder {

    const val ENCODER_TAG = "FLAC CUE Splitter Android"

    /**
     * Builds standard Vorbis Comments for a split track.
     * Explicit CUE / user-edited tags take precedence over source file fallback comments.
     */
    fun buildVorbisComments(
        plan: TrackSplitPlan,
        sourceComments: Map<String, String> = emptyMap(),
    ): List<Pair<String, String>> {
        val result = linkedMapOf<String, String>()
        val sourceUpper = sourceComments.mapKeys { it.key.uppercase() }

        fun putIfNotBlank(key: String, value: String?) {
            val v = value?.trim()
            if (!v.isNullOrEmpty()) {
                result[key.uppercase()] = v
            }
        }

        // Preserve useful album-level ReplayGain and extra tags from source first
        for ((k, v) in sourceUpper) {
            if (k.startsWith("REPLAYGAIN_") ||
                k in setOf("LABEL", "PUBLISHER", "ORGANIZATION", "COPYRIGHT", "BARCODE", "MEDIA", "RELEASETYPE")
            ) {
                putIfNotBlank(k, v)
            }
        }

        // Album-level REM entries (non-standard ones preserved safely)
        val handledRemKeys = setOf(
            "DATE", "YEAR", "GENRE", "DISCID", "COMMENT",
            "DISCNUMBER", "DISC", "DISCTOTAL", "TOTALDISCS", "COMPOSER",
        )
        for ((k, v) in plan.album.rem) {
            val upper = k.uppercase()
            if (upper !in handledRemKeys && v.isNotBlank()) {
                result[upper] = v.trim()
            }
        }

        // Standard Vorbis Comments
        putIfNotBlank("TITLE", plan.displayTitle)
        putIfNotBlank("ARTIST", plan.displayArtist ?: sourceUpper["ARTIST"])
        putIfNotBlank("ALBUM", plan.album.title ?: sourceUpper["ALBUM"])
        putIfNotBlank("ALBUMARTIST", plan.album.performer ?: sourceUpper["ALBUMARTIST"])
        putIfNotBlank("TRACKNUMBER", if (plan.isHtoa) "00" else "%02d".format(plan.trackNumber))
        if (plan.totalAudioTracks > 0) {
            putIfNotBlank("TRACKTOTAL", "%02d".format(plan.totalAudioTracks))
        }
        putIfNotBlank("DISCNUMBER", plan.album.discNumber ?: sourceUpper["DISCNUMBER"])
        putIfNotBlank("DISCTOTAL", plan.album.discTotal ?: sourceUpper["DISCTOTAL"])
        putIfNotBlank("DATE", plan.album.date ?: sourceUpper["DATE"])
        putIfNotBlank("GENRE", plan.album.genre ?: sourceUpper["GENRE"])
        putIfNotBlank(
            "COMPOSER",
            plan.track.rem["COMPOSER"]
                ?: plan.track.songwriter
                ?: plan.album.composer
                ?: sourceUpper["COMPOSER"],
        )
        putIfNotBlank("SONGWRITER", plan.track.songwriter ?: plan.album.songwriter ?: sourceUpper["SONGWRITER"])
        putIfNotBlank("ISRC", plan.track.isrc)
        putIfNotBlank("CATALOG", plan.album.catalog ?: sourceUpper["CATALOG"])
        putIfNotBlank("DISCID", plan.album.discId ?: sourceUpper["DISCID"])
        putIfNotBlank("COMMENT", plan.track.rem["COMMENT"] ?: plan.album.comment ?: sourceUpper["COMMENT"])
        putIfNotBlank("ENCODED-BY", ENCODER_TAG)

        // Track-level custom REM entries
        for ((k, v) in plan.track.rem) {
            val upper = k.uppercase()
            if (upper !in handledRemKeys && v.isNotBlank()) {
                result[upper] = v.trim()
            }
        }

        return result.entries.map { it.key to it.value }
    }
}
