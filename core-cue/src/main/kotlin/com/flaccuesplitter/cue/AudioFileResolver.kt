package com.flaccuesplitter.cue

data class ResolvedAudioFile(
    val requestedName: String,
    val resolvedName: String?,
    val substitutedFromWav: Boolean = false,
)

object AudioFileResolver {

    /**
     * Resolves a FILE entry from a CUE sheet against filenames available in the album folder.
     * If the CUE references a `.wav` file and a matching `.flac` exists, selects the `.flac`.
     */
    fun resolve(
        requestedFileName: String,
        availableFiles: Collection<String>,
    ): ResolvedAudioFile {
        val baseName = extractBaseName(requestedFileName)
        val byLower = availableFiles.associateBy { it.lowercase() }

        // 1. Exact case-insensitive match
        byLower[requestedFileName.lowercase()]?.let {
            return ResolvedAudioFile(requestedFileName, it, substitutedFromWav = false)
        }
        byLower[baseName.lowercase()]?.let {
            return ResolvedAudioFile(requestedFileName, it, substitutedFromWav = false)
        }

        // 2. If .wav requested, check same-basename .flac
        if (baseName.endsWith(".wav", ignoreCase = true)) {
            val flacCandidate = baseName.substring(0, baseName.length - 4) + ".flac"
            byLower[flacCandidate.lowercase()]?.let {
                return ResolvedAudioFile(requestedFileName, it, substitutedFromWav = true)
            }
        }

        // 3. No match found
        return ResolvedAudioFile(requestedFileName, null, substitutedFromWav = false)
    }

    fun extractBaseName(path: String): String {
        val lastSlash = maxOf(path.lastIndexOf('/'), path.lastIndexOf('\\'))
        return if (lastSlash >= 0) path.substring(lastSlash + 1) else path
    }
}
