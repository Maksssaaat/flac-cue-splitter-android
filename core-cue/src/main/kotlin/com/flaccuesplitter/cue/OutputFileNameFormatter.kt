package com.flaccuesplitter.cue

enum class ConflictStrategy {
    RENAME,
    SKIP,
    OVERWRITE,
}

object OutputFileNameFormatter {

    const val DEFAULT_TEMPLATE = "{track:02} - {title}.flac"
    private const val MAX_FILENAME_LENGTH = 200
    private const val EXTENSION = ".flac"

    private val PLACEHOLDER_REGEX = Regex("""\{([a-zA-Z0-9_]+)(?::0?(\d+))?\}""")
    private val ILLEGAL_CHARS_REGEX = Regex("""[\\/:*?"<>|\u0000-\u001F\u007F]""")
    private val MULTI_SPACE_REGEX = Regex("""\s+""")

    private val RESERVED_NAMES = setOf(
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
    )

    fun format(
        template: String,
        plan: TrackSplitPlan,
    ): String {
        val effectiveTemplate = template.trim().ifEmpty { DEFAULT_TEMPLATE }
        val replaced = PLACEHOLDER_REGEX.replace(effectiveTemplate) { match ->
            val key = match.groupValues[1].lowercase()
            val padWidth = match.groupValues[2].toIntOrNull()
            val rawValue = when (key) {
                "track" -> formatNumber(plan.trackNumber, padWidth ?: 1)
                "totaltracks" -> formatNumber(plan.totalAudioTracks, padWidth ?: 1)
                "title" -> plan.displayTitle
                "artist", "performer" -> plan.displayArtist.orEmpty()
                "album" -> plan.album.title.orEmpty()
                "albumartist" -> plan.album.performer.orEmpty()
                "year", "date" -> plan.album.date.orEmpty()
                "disc" -> {
                    val disc = plan.album.discNumber.orEmpty()
                    val discInt = disc.toIntOrNull()
                    if (discInt != null && padWidth != null) formatNumber(discInt, padWidth) else disc
                }
                "genre" -> plan.album.genre.orEmpty()
                "isrc" -> plan.track.isrc.orEmpty()
                else -> ""
            }
            sanitizeSegment(rawValue)
        }

        val withExt = ensureFlacExtension(replaced)
        return sanitizeFileName(withExt)
    }

    fun sanitizeFileName(rawFileName: String): String {
        val trimmed = rawFileName.trim()
        val hasFlacExt = trimmed.endsWith(EXTENSION, ignoreCase = true)
        val stemRaw = if (hasFlacExt) trimmed.dropLast(EXTENSION.length) else trimmed

        var stem = ILLEGAL_CHARS_REGEX.replace(stemRaw, "_")
        stem = MULTI_SPACE_REGEX.replace(stem, " ").trim()
        stem = stem.trimEnd('.', ' ')
        if (stem.isEmpty()) {
            stem = "track"
        }
        if (stem.uppercase() in RESERVED_NAMES) {
            stem = "${stem}_"
        }
        val maxStemLen = MAX_FILENAME_LENGTH - EXTENSION.length
        if (stem.length > maxStemLen) {
            stem = stem.substring(0, maxStemLen).trimEnd('.', ' ')
            if (stem.isEmpty()) stem = "track"
        }
        return stem + EXTENSION
    }

    fun resolveConflict(
        desiredFileName: String,
        existingNamesLower: Set<String>,
        strategy: ConflictStrategy,
    ): String? {
        val sanitized = sanitizeFileName(desiredFileName)
        if (sanitized.lowercase() !in existingNamesLower) {
            return sanitized
        }
        return when (strategy) {
            ConflictStrategy.OVERWRITE -> sanitized
            ConflictStrategy.SKIP -> null
            ConflictStrategy.RENAME -> {
                val stem = sanitized.dropLast(EXTENSION.length)
                var counter = 1
                while (counter < 10_000) {
                    val suffix = " ($counter)"
                    val maxStem = MAX_FILENAME_LENGTH - EXTENSION.length - suffix.length
                    val trimmedStem = if (stem.length > maxStem) stem.substring(0, maxStem).trimEnd('.', ' ') else stem
                    val candidate = "$trimmedStem$suffix$EXTENSION"
                    if (candidate.lowercase() !in existingNamesLower) {
                        return candidate
                    }
                    counter++
                }
                "${stem}_${System.currentTimeMillis()}$EXTENSION"
            }
        }
    }

    private fun sanitizeSegment(value: String): String {
        return ILLEGAL_CHARS_REGEX.replace(value, "_").trim()
    }

    private fun ensureFlacExtension(name: String): String {
        val cleaned = name.trim()
        return if (cleaned.endsWith(EXTENSION, ignoreCase = true)) {
            cleaned.dropLast(EXTENSION.length) + EXTENSION
        } else {
            cleaned + EXTENSION
        }
    }

    private fun formatNumber(value: Int, width: Int): String =
        value.toString().padStart(width.coerceIn(1, 6), '0')
}
