package com.flaccuesplitter.app.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.system.Os
import androidx.documentfile.provider.DocumentFile
import com.flaccuesplitter.cue.AudioFileInfo
import com.flaccuesplitter.cue.AudioFileResolver
import com.flaccuesplitter.cue.CoverArtHelper
import com.flaccuesplitter.cue.CueEncoding
import com.flaccuesplitter.cue.CueParser
import com.flaccuesplitter.cue.CueSheet
import com.flaccuesplitter.cue.CueWarning
import com.flaccuesplitter.cue.CueWarningCode
import com.flaccuesplitter.cue.CueWarningSeverity
import com.flaccuesplitter.cue.SplitOptions
import com.flaccuesplitter.cue.SplitPlanBuilder
import com.flaccuesplitter.flac.FlacEngine
import com.flaccuesplitter.flac.FlacPictureData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException

private const val MAX_CUE_BYTES = 2 * 1024 * 1024
private const val MAX_COVER_BYTES = 16 * 1024 * 1024

class SafAlbumRepository(private val context: Context) {

    private val resolver get() = context.contentResolver

    fun listChildren(treeUri: Uri, parentDocumentId: String): List<SafEntry> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocumentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val result = mutableListOf<SafEntry>()
        resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            while (cursor.moveToNext()) {
                val docId = cursor.getString(idIdx) ?: continue
                val name = cursor.getString(nameIdx) ?: continue
                val mime = cursor.getString(mimeIdx) ?: ""
                val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                result += SafEntry(docUri, docId, name, mime, size, isDir)
            }
        }
        return result.sortedBy { it.name.lowercase() }
    }

    fun getDisplayName(folderUri: Uri): String {
        val doc = DocumentFile.fromTreeUri(context, folderUri)
        if (doc?.name != null) return doc.name!!
        return folderUri.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/') ?: "Album"
    }

    fun getFreeSpaceBytes(treeUri: Uri, docId: String? = null): Long? {
        return runCatching {
            val targetDocId = docId ?: DocumentsContract.getTreeDocumentId(treeUri)
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, targetDocId)
            resolver.openFileDescriptor(docUri, "r")?.use { pfd ->
                val stat = Os.fstatvfs(pfd.fileDescriptor)
                stat.f_bavail * stat.f_frsize
            }
        }.getOrNull()
    }

    fun readBytesCapped(uri: Uri, maxBytes: Int): ByteArray {
        resolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    throw IOException("File exceeds maximum supported size ($maxBytes bytes)")
                }
                out.write(buf, 0, read)
            }
            return out.toByteArray()
        } ?: throw IOException("Cannot open input stream for $uri")
    }

    fun findOrCreateSubfolder(treeUri: Uri, parentDocId: String, subfolderName: String): Pair<Uri, String> {
        val sanitized = subfolderName
            .replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "_")
            .trim()
            .trimEnd('.', ' ')
            .ifEmpty { "Split" }

        val existing = listChildren(treeUri, parentDocId)
            .firstOrNull { it.isDirectory && it.name.equals(sanitized, ignoreCase = true) }
        if (existing != null) {
            return existing.uri to existing.documentId
        }
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
        val created = DocumentsContract.createDocument(
            resolver,
            parentUri,
            DocumentsContract.Document.MIME_TYPE_DIR,
            sanitized,
        ) ?: throw IOException("Failed to create output folder '$sanitized'")
        val createdId = DocumentsContract.getDocumentId(created)
        return created to createdId
    }

    fun getTreeDocumentIdOrSelf(treeUri: Uri): String =
        DocumentsContract.getTreeDocumentId(treeUri)

    /**
     * Loads a single album from a SAF folder tree (either external .cue or embedded FLAC CUESHEET).
     */
    suspend fun loadAlbumsInFolder(
        treeUri: Uri,
        folderDocId: String,
        folderName: String,
        encoding: CueEncoding,
        splitOptions: SplitOptions,
    ): List<LoadedAlbum> = withContext(Dispatchers.IO) {
        val entries = listChildren(treeUri, folderDocId)
        val files = entries.filter { !it.isDirectory }
        val cueFiles = files.filter { it.name.endsWith(".cue", ignoreCase = true) }
        val flacFiles = files.filter { it.name.endsWith(".flac", ignoreCase = true) }

        val loaded = mutableListOf<LoadedAlbum>()
        val referencedFlacNames = mutableSetOf<String>()

        for (cueEntry in cueFiles) {
            val album = runCatching {
                val cueBytes = readBytesCapped(cueEntry.uri, MAX_CUE_BYTES)
                val parseResult = CueParser.parse(cueBytes, encoding)
                val albumDoc = buildLoadedAlbum(
                    id = cueEntry.uri.toString(),
                    treeUri = treeUri,
                    folderDocId = folderDocId,
                    folderUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, folderDocId),
                    folderName = folderName,
                    cueUri = cueEntry.uri,
                    cueFileName = cueEntry.name,
                    cueRawBytes = cueBytes,
                    cueSheet = parseResult.cueSheet,
                    detectedEncoding = parseResult.detectedEncoding,
                    encodingOverride = encoding,
                    isFromEmbeddedCue = false,
                    allFolderFiles = files,
                    flacEntries = flacFiles,
                    splitOptions = splitOptions,
                )
                albumDoc.audioFiles.keys.forEach { referencedFlacNames += it.lowercase() }
                albumDoc
            }.getOrNull()
            if (album != null) {
                loaded += album
            }
        }

        // Fallback / discovery for FLAC files with embedded CUESHEET not already covered by a .cue file
        for (flacEntry in flacFiles) {
            if (flacEntry.name.lowercase() in referencedFlacNames) continue
            val meta = runCatching {
                resolver.openFileDescriptor(flacEntry.uri, "r")?.use { pfd ->
                    FlacEngine.inspectFd(pfd.fd)
                }
            }.getOrNull() ?: continue

            if (meta.ok && meta.embeddedCueSheet != null) {
                val embeddedCue = meta.toEmbeddedCueModel(flacEntry.name) ?: continue
                val safAudio = SafAudioFile(flacEntry.uri, flacEntry.name, flacEntry.sizeBytes, meta)
                val albumDoc = buildLoadedAlbum(
                    id = "${flacEntry.uri}#embedded",
                    treeUri = treeUri,
                    folderDocId = folderDocId,
                    folderUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, folderDocId),
                    folderName = folderName,
                    cueUri = null,
                    cueFileName = "${flacEntry.name} (CUESHEET)",
                    cueRawBytes = null,
                    cueSheet = embeddedCue,
                    detectedEncoding = CueEncoding.UTF_8,
                    encodingOverride = CueEncoding.AUTO,
                    isFromEmbeddedCue = true,
                    allFolderFiles = files,
                    flacEntries = listOf(flacEntry),
                    splitOptions = splitOptions,
                    preloadedAudio = mapOf(flacEntry.name to safAudio),
                )
                loaded += albumDoc
            }
        }

        loaded
    }

    /**
     * Re-parses an existing loaded album with a new encoding or split options without re-inspecting FLACs.
     */
    fun rebuildAlbum(
        album: LoadedAlbum,
        newEncoding: CueEncoding,
        splitOptions: SplitOptions,
    ): LoadedAlbum {
        val (cueSheet, detectedEnc) = if (!album.isFromEmbeddedCue && album.cueRawBytes != null) {
            val res = CueParser.parse(album.cueRawBytes, newEncoding)
            res.cueSheet to res.detectedEncoding
        } else {
            album.cueSheet to album.detectedEncoding
        }

        val audioInfoMap = album.audioFiles.mapValues { (name, safAudio) ->
            safAudio.metadata.toAudioFileInfo(name)
        }
        val planResult = SplitPlanBuilder.build(cueSheet, audioInfoMap, splitOptions)
        val estimatedBytes = estimateOutputBytes(album.audioFiles, planResult.plans)

        val trackEdits = planResult.plans.mapIndexed { idx, plan ->
            idx to TrackEdit(
                title = plan.displayTitle,
                artist = plan.displayArtist.orEmpty(),
                isrc = plan.track.isrc.orEmpty(),
            )
        }.toMap()

        val albumEdit = AlbumEdit(
            title = cueSheet.title.orEmpty(),
            albumArtist = cueSheet.performer.orEmpty(),
            date = cueSheet.date.orEmpty(),
            genre = cueSheet.genre.orEmpty(),
            discNumber = cueSheet.discNumber.orEmpty(),
            discTotal = cueSheet.discTotal.orEmpty(),
            catalog = cueSheet.catalog.orEmpty(),
        )

        return album.copy(
            cueSheet = cueSheet,
            warnings = planResult.warnings,
            planResult = planResult,
            selectedTrackIndices = planResult.plans.indices.toSet(),
            trackEdits = trackEdits,
            albumEdit = albumEdit,
            encodingOverride = newEncoding,
            detectedEncoding = detectedEnc,
            estimatedOutputBytes = estimatedBytes,
        )
    }

    private fun buildLoadedAlbum(
        id: String,
        treeUri: Uri,
        folderDocId: String,
        folderUri: Uri,
        folderName: String,
        cueUri: Uri?,
        cueFileName: String,
        cueRawBytes: ByteArray?,
        cueSheet: CueSheet,
        detectedEncoding: CueEncoding,
        encodingOverride: CueEncoding,
        isFromEmbeddedCue: Boolean,
        allFolderFiles: List<SafEntry>,
        flacEntries: List<SafEntry>,
        splitOptions: SplitOptions,
        preloadedAudio: Map<String, SafAudioFile> = emptyMap(),
    ): LoadedAlbum {
        val availableNames = allFolderFiles.map { it.name }
        val flacByLower = flacEntries.associateBy { it.name.lowercase() }
        val extraWarnings = mutableListOf<CueWarning>()
        val audioMap = linkedMapOf<String, SafAudioFile>()
        audioMap.putAll(preloadedAudio)

        for (cueFile in cueSheet.files) {
            val resolved = AudioFileResolver.resolve(cueFile.fileName, availableNames)
            val resolvedName = resolved.resolvedName ?: continue
            if (resolvedName in audioMap) continue
            val entry = flacByLower[resolvedName.lowercase()] ?: continue
            val meta = runCatching {
                resolver.openFileDescriptor(entry.uri, "r")?.use { pfd ->
                    FlacEngine.inspectFd(pfd.fd)
                }
            }.getOrNull()

            if (meta == null) {
                extraWarnings += CueWarning(
                    code = CueWarningCode.MISSING_AUDIO_FILE,
                    message = "Cannot open '${entry.name}'",
                    severity = CueWarningSeverity.ERROR,
                )
            } else if (!meta.ok) {
                extraWarnings += CueWarning(
                    code = CueWarningCode.SYNTAX_ERROR,
                    message = "Corrupted FLAC '${entry.name}': ${meta.errorMessage}",
                    severity = CueWarningSeverity.ERROR,
                )
            } else {
                audioMap[entry.name] = SafAudioFile(entry.uri, entry.name, entry.sizeBytes, meta)
            }
        }

        // Cover art: prefer embedded front cover from first FLAC, fallback to cover.jpg / folder.jpg
        var coverPicture: FlacPictureData? = audioMap.values.firstOrNull { it.metadata.embeddedPicture != null }
            ?.metadata?.embeddedPicture
        var coverSourceName: String? = if (coverPicture != null) "embedded" else null
        var coverBytes: ByteArray? = coverPicture?.data

        if (coverPicture == null) {
            val bestCoverName = CoverArtHelper.findBestCoverFileName(availableNames)
            if (bestCoverName != null) {
                val coverEntry = allFolderFiles.firstOrNull { it.name == bestCoverName }
                if (coverEntry != null) {
                    val bytes = runCatching { readBytesCapped(coverEntry.uri, MAX_COVER_BYTES) }.getOrNull()
                    if (bytes != null && bytes.isNotEmpty()) {
                        val pic = FlacEngine.buildPictureFromBytes(bytes, coverEntry.name, "Front Cover")
                        if (pic != null) {
                            coverPicture = pic
                            coverBytes = bytes
                            coverSourceName = coverEntry.name
                        }
                    }
                }
            }
        }

        val audioInfoMap = audioMap.mapValues { (name, safAudio) -> safAudio.metadata.toAudioFileInfo(name) }
        val planResult = SplitPlanBuilder.build(cueSheet, audioInfoMap, splitOptions)
        val combinedWarnings = extraWarnings + planResult.warnings

        val trackEdits = planResult.plans.mapIndexed { idx, plan ->
            idx to TrackEdit(
                title = plan.displayTitle,
                artist = plan.displayArtist.orEmpty(),
                isrc = plan.track.isrc.orEmpty(),
            )
        }.toMap()

        val albumEdit = AlbumEdit(
            title = cueSheet.title.orEmpty(),
            albumArtist = cueSheet.performer.orEmpty(),
            date = cueSheet.date.orEmpty(),
            genre = cueSheet.genre.orEmpty(),
            discNumber = cueSheet.discNumber.orEmpty(),
            discTotal = cueSheet.discTotal.orEmpty(),
            catalog = cueSheet.catalog.orEmpty(),
        )

        val estimatedBytes = estimateOutputBytes(audioMap, planResult.plans)
        val freeSpace = getFreeSpaceBytes(treeUri, folderDocId)

        return LoadedAlbum(
            id = id,
            folderUri = folderUri,
            folderName = folderName,
            cueUri = cueUri,
            cueFileName = cueFileName,
            cueRawBytes = cueRawBytes,
            cueSheet = cueSheet,
            audioFiles = audioMap,
            coverBytes = coverBytes,
            coverPicture = coverPicture,
            coverSourceName = coverSourceName,
            warnings = combinedWarnings,
            planResult = planResult,
            selectedTrackIndices = planResult.plans.indices.toSet(),
            trackEdits = trackEdits,
            albumEdit = albumEdit,
            encodingOverride = encodingOverride,
            detectedEncoding = detectedEncoding,
            isFromEmbeddedCue = isFromEmbeddedCue,
            estimatedOutputBytes = estimatedBytes,
            freeSpaceBytes = freeSpace,
        )
    }

    private fun estimateOutputBytes(
        audioFiles: Map<String, SafAudioFile>,
        plans: List<com.flaccuesplitter.cue.TrackSplitPlan>,
    ): Long {
        var total = 0L
        for (plan in plans) {
            val src = audioFiles[plan.sourceFileName] ?: continue
            val srcTotal = src.metadata.totalSamples.coerceAtLeast(1L)
            val fraction = plan.sampleCount.toDouble() / srcTotal.toDouble()
            total += (src.sizeBytes * fraction * 1.10).toLong()
        }
        return total
    }

    /**
     * Recursively scans a SAF folder tree for albums (used by batch processing mode in Stage 7).
     */
    suspend fun scanTreeForAlbums(
        treeUri: Uri,
        encoding: CueEncoding,
        splitOptions: SplitOptions,
        maxDepth: Int = 6,
    ): List<LoadedAlbum> = withContext(Dispatchers.IO) {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val rootName = getDisplayName(treeUri)
        val results = mutableListOf<LoadedAlbum>()

        suspend fun visit(docId: String, displayPath: String, depth: Int) {
            if (depth > maxDepth) return
            val inThisFolder = loadAlbumsInFolder(treeUri, docId, displayPath, encoding, splitOptions)
            results += inThisFolder

            val subDirs = runCatching { listChildren(treeUri, docId) }
                .getOrDefault(emptyList())
                .filter { it.isDirectory && !it.name.endsWith("(split)", ignoreCase = true) }

            for (dir in subDirs) {
                val childPath = if (depth == 0) dir.name else "$displayPath / ${dir.name}"
                visit(dir.documentId, childPath, depth + 1)
            }
        }

        visit(rootDocId, rootName, 0)
        results
    }
}
