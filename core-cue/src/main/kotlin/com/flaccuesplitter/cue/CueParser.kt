package com.flaccuesplitter.cue

object CueParser {

    fun parse(
        bytes: ByteArray,
        requestedEncoding: CueEncoding = CueEncoding.AUTO,
    ): CueParseResult {
        val decoded = CueEncodingDetector.decode(bytes, requestedEncoding)
        val result = parseText(decoded.text, decoded.encoding)
        val warnings = if (decoded.usedFallback) {
            result.warnings + CueWarning(
                code = CueWarningCode.ENCODING_FALLBACK,
                message = "Fell back to ${decoded.encoding.displayName}",
                severity = CueWarningSeverity.INFO,
            )
        } else {
            result.warnings
        }
        return result.copy(warnings = warnings, cueSheet = result.cueSheet.copy(warnings = warnings))
    }

    fun parseText(
        text: String,
        detectedEncoding: CueEncoding = CueEncoding.UTF_8,
    ): CueParseResult {
        val warnings = mutableListOf<CueWarning>()

        var catalog: String? = null
        var albumTitle: String? = null
        var albumPerformer: String? = null
        var albumSongwriter: String? = null
        var cdTextFile: String? = null
        val albumRem = linkedMapOf<String, String>()

        val files = mutableListOf<MutableFile>()
        var currentFile: MutableFile? = null
        var currentTrack: MutableTrack? = null

        val lines = text
            .removePrefix("\uFEFF")
            .split('\n')

        for ((rawIndex, rawLine) in lines.withIndex()) {
            val lineNumber = rawIndex + 1
            val line = rawLine.trimEnd('\r').trim()
            if (line.isEmpty()) continue

            val (commandRaw, rest) = splitFirstToken(line)
            val command = commandRaw.uppercase()

            when (command) {
                "REM" -> {
                    val (remKeyRaw, remValueRaw) = splitFirstToken(rest.trim())
                    if (remKeyRaw.isNotEmpty()) {
                        val remKey = remKeyRaw.uppercase()
                        val remValue = unquote(remValueRaw.trim())
                        if (currentTrack != null) {
                            currentTrack.rem[remKey] = mergeRemValue(currentTrack.rem[remKey], remValue)
                        } else {
                            albumRem[remKey] = mergeRemValue(albumRem[remKey], remValue)
                        }
                    }
                }

                "CATALOG" -> {
                    catalog = unquote(rest.trim()).ifEmpty { null }
                }

                "CDTEXTFILE" -> {
                    cdTextFile = unquote(rest.trim()).ifEmpty { null }
                }

                "FILE" -> {
                    val parsed = parseFileLine(rest)
                    if (parsed == null) {
                        warnings += CueWarning(
                            code = CueWarningCode.SYNTAX_ERROR,
                            message = "Invalid FILE directive: $line",
                            severity = CueWarningSeverity.ERROR,
                            lineNumber = lineNumber,
                        )
                    } else {
                        val newFile = MutableFile(parsed.first, parsed.second)
                        files += newFile
                        currentFile = newFile
                        currentTrack = null
                    }
                }

                "TRACK" -> {
                    val file = currentFile
                    if (file == null) {
                        warnings += CueWarning(
                            code = CueWarningCode.SYNTAX_ERROR,
                            message = "TRACK directive before any FILE: $line",
                            severity = CueWarningSeverity.ERROR,
                            lineNumber = lineNumber,
                        )
                    } else {
                        val (numStr, typeStr) = splitFirstToken(rest.trim())
                        val trackNum = numStr.toIntOrNull()
                        if (trackNum == null || trackNum < 0) {
                            warnings += CueWarning(
                                code = CueWarningCode.SYNTAX_ERROR,
                                message = "Invalid track number in: $line",
                                severity = CueWarningSeverity.ERROR,
                                lineNumber = lineNumber,
                            )
                        } else {
                            val dataType = typeStr.trim().ifEmpty { "AUDIO" }.uppercase()
                            if (file.tracks.any { it.number == trackNum }) {
                                warnings += CueWarning(
                                    code = CueWarningCode.DUPLICATE_TRACK,
                                    message = "Duplicate track number $trackNum",
                                    severity = CueWarningSeverity.WARNING,
                                    lineNumber = lineNumber,
                                )
                            }
                            val newTrack = MutableTrack(trackNum, dataType)
                            file.tracks += newTrack
                            currentTrack = newTrack
                        }
                    }
                }

                "TITLE" -> {
                    val value = unquote(rest.trim())
                    if (currentTrack != null) {
                        currentTrack.title = value
                    } else {
                        albumTitle = value
                    }
                }

                "PERFORMER" -> {
                    val value = unquote(rest.trim())
                    if (currentTrack != null) {
                        currentTrack.performer = value
                    } else {
                        albumPerformer = value
                    }
                }

                "SONGWRITER" -> {
                    val value = unquote(rest.trim())
                    if (currentTrack != null) {
                        currentTrack.songwriter = value
                    } else {
                        albumSongwriter = value
                    }
                }

                "ISRC" -> {
                    val value = unquote(rest.trim()).ifEmpty { null }
                    if (currentTrack != null) {
                        currentTrack.isrc = value
                    } else {
                        warnings += CueWarning(
                            code = CueWarningCode.SYNTAX_ERROR,
                            message = "ISRC directive outside TRACK block",
                            severity = CueWarningSeverity.WARNING,
                            lineNumber = lineNumber,
                        )
                    }
                }

                "FLAGS" -> {
                    if (currentTrack != null) {
                        val tokens = rest.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                        for (token in tokens) {
                            val flag = CueFlag.fromToken(token)
                            if (flag != null) {
                                currentTrack.flags += flag
                            } else {
                                warnings += CueWarning(
                                    code = CueWarningCode.UNKNOWN_COMMAND,
                                    message = "Unknown flag '$token'",
                                    severity = CueWarningSeverity.INFO,
                                    lineNumber = lineNumber,
                                )
                            }
                        }
                    } else {
                        warnings += CueWarning(
                            code = CueWarningCode.SYNTAX_ERROR,
                            message = "FLAGS directive outside TRACK block",
                            severity = CueWarningSeverity.WARNING,
                            lineNumber = lineNumber,
                        )
                    }
                }

                "PREGAP" -> {
                    val time = CueTime.parse(rest.trim())
                    if (currentTrack == null) {
                        warnings += CueWarning(
                            code = CueWarningCode.SYNTAX_ERROR,
                            message = "PREGAP directive outside TRACK block",
                            severity = CueWarningSeverity.WARNING,
                            lineNumber = lineNumber,
                        )
                    } else if (time == null) {
                        warnings += CueWarning(
                            code = CueWarningCode.INVALID_TIME,
                            message = "Invalid PREGAP time: ${rest.trim()}",
                            severity = CueWarningSeverity.ERROR,
                            lineNumber = lineNumber,
                        )
                    } else {
                        currentTrack.pregap = time
                    }
                }

                "POSTGAP" -> {
                    val time = CueTime.parse(rest.trim())
                    if (currentTrack == null) {
                        warnings += CueWarning(
                            code = CueWarningCode.SYNTAX_ERROR,
                            message = "POSTGAP directive outside TRACK block",
                            severity = CueWarningSeverity.WARNING,
                            lineNumber = lineNumber,
                        )
                    } else if (time == null) {
                        warnings += CueWarning(
                            code = CueWarningCode.INVALID_TIME,
                            message = "Invalid POSTGAP time: ${rest.trim()}",
                            severity = CueWarningSeverity.ERROR,
                            lineNumber = lineNumber,
                        )
                    } else {
                        currentTrack.postgap = time
                    }
                }

                "INDEX" -> {
                    if (currentTrack == null) {
                        warnings += CueWarning(
                            code = CueWarningCode.SYNTAX_ERROR,
                            message = "INDEX directive outside TRACK block",
                            severity = CueWarningSeverity.WARNING,
                            lineNumber = lineNumber,
                        )
                    } else {
                        val (idxStr, timeStr) = splitFirstToken(rest.trim())
                        val idxNum = idxStr.toIntOrNull()
                        val time = CueTime.parse(timeStr)
                        if (idxNum == null || idxNum !in 0..99) {
                            warnings += CueWarning(
                                code = CueWarningCode.INVALID_INDEX,
                                message = "Invalid INDEX number '$idxStr' in: $line",
                                severity = CueWarningSeverity.ERROR,
                                lineNumber = lineNumber,
                            )
                        } else if (time == null) {
                            warnings += CueWarning(
                                code = CueWarningCode.INVALID_TIME,
                                message = "Invalid INDEX time '$timeStr' in: $line",
                                severity = CueWarningSeverity.ERROR,
                                lineNumber = lineNumber,
                            )
                        } else {
                            if (currentTrack.indices.any { it.number == idxNum }) {
                                warnings += CueWarning(
                                    code = CueWarningCode.DUPLICATE_INDEX,
                                    message = "Duplicate INDEX %02d in track %02d".format(idxNum, currentTrack.number),
                                    severity = CueWarningSeverity.WARNING,
                                    lineNumber = lineNumber,
                                )
                                currentTrack.indices.removeAll { it.number == idxNum }
                            }
                            currentTrack.indices += CueIndex(idxNum, time)
                        }
                    }
                }

                else -> {
                    warnings += CueWarning(
                        code = CueWarningCode.UNKNOWN_COMMAND,
                        message = "Unknown CUE command '$commandRaw'",
                        severity = CueWarningSeverity.INFO,
                        lineNumber = lineNumber,
                    )
                }
            }
        }

        val cueFiles = files.map { f ->
            CueFile(
                fileName = f.fileName,
                fileType = f.fileType,
                tracks = f.tracks.map { t ->
                    CueTrack(
                        number = t.number,
                        dataType = t.dataType,
                        title = t.title,
                        performer = t.performer,
                        songwriter = t.songwriter,
                        isrc = t.isrc,
                        flags = t.flags.toSet(),
                        pregap = t.pregap,
                        postgap = t.postgap,
                        indices = t.indices.sortedBy { it.number },
                        rem = t.rem.toMap(),
                    )
                },
            )
        }

        val cueSheet = CueSheet(
            catalog = catalog,
            title = albumTitle,
            performer = albumPerformer,
            songwriter = albumSongwriter,
            cdTextFile = cdTextFile,
            rem = albumRem.toMap(),
            files = cueFiles,
            detectedEncoding = detectedEncoding,
            source = CueSource.EXTERNAL_CUE,
            warnings = warnings.toList(),
        )

        return CueParseResult(
            cueSheet = cueSheet,
            detectedEncoding = detectedEncoding,
            warnings = warnings.toList(),
        )
    }

    private fun mergeRemValue(existing: String?, incoming: String): String {
        if (existing.isNullOrBlank()) return incoming
        if (incoming.isBlank() || existing == incoming) return existing
        return "$existing; $incoming"
    }

    private fun splitFirstToken(input: String): Pair<String, String> {
        val idx = input.indexOfFirst { it == ' ' || it == '\t' }
        return if (idx == -1) {
            input to ""
        } else {
            input.substring(0, idx) to input.substring(idx + 1)
        }
    }

    private fun parseFileLine(rest: String): Pair<String, String>? {
        val trimmed = rest.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith('"')) {
            val sb = StringBuilder()
            var i = 1
            var closed = false
            while (i < trimmed.length) {
                val c = trimmed[i]
                if (c == '\\' && i + 1 < trimmed.length && trimmed[i + 1] == '"') {
                    sb.append('"')
                    i += 2
                } else if (c == '"') {
                    closed = true
                    i++
                    break
                } else {
                    sb.append(c)
                    i++
                }
            }
            if (!closed) return null
            val fileName = sb.toString()
            val fileType = trimmed.substring(i).trim().ifEmpty { "WAVE" }.uppercase()
            return fileName to fileType
        } else {
            val lastSpace = trimmed.lastIndexOfAny(charArrayOf(' ', '\t'))
            if (lastSpace == -1) {
                return trimmed to "WAVE"
            }
            val fileName = trimmed.substring(0, lastSpace).trim()
            val fileType = trimmed.substring(lastSpace + 1).trim().ifEmpty { "WAVE" }.uppercase()
            return if (fileName.isEmpty()) null else fileName to fileType
        }
    }

    internal fun unquote(value: String): String {
        val trimmed = value.trim()
        if (trimmed.length >= 2 && trimmed.startsWith('"') && trimmed.endsWith('"')) {
            val inner = trimmed.substring(1, trimmed.length - 1)
            return inner.replace("\\\"", "\"").replace("\\\\", "\\")
        }
        return trimmed
    }

    private class MutableFile(
        val fileName: String,
        val fileType: String,
        val tracks: MutableList<MutableTrack> = mutableListOf(),
    )

    private class MutableTrack(
        val number: Int,
        val dataType: String,
        var title: String? = null,
        var performer: String? = null,
        var songwriter: String? = null,
        var isrc: String? = null,
        val flags: MutableSet<CueFlag> = linkedSetOf(),
        var pregap: CueTime? = null,
        var postgap: CueTime? = null,
        val indices: MutableList<CueIndex> = mutableListOf(),
        val rem: MutableMap<String, String> = linkedMapOf(),
    )
}
