package com.flaccuesplitter.app.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.flaccuesplitter.app.FlacCueSplitterApp
import com.flaccuesplitter.app.R
import com.flaccuesplitter.app.data.AlbumEdit
import com.flaccuesplitter.app.data.LoadedAlbum
import com.flaccuesplitter.app.data.SplitJobPhase
import com.flaccuesplitter.app.data.SplitJobState
import com.flaccuesplitter.app.data.SplitterSettings
import com.flaccuesplitter.app.data.TrackEdit
import com.flaccuesplitter.cue.CueEncoding
import com.flaccuesplitter.cue.SplitOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AppScreen {
    START,
    BATCH_QUEUE,
    PREVIEW,
    PROGRESS,
    RESULT,
}

data class MainUiState(
    val screen: AppScreen = AppScreen.START,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val currentAlbum: LoadedAlbum? = null,
    val batchAlbums: List<LoadedAlbum> = emptyList(),
    val selectedBatchAlbumIds: Set<String> = emptySet(),
    val editingFromBatch: Boolean = false,
    val showSettingsSheet: Boolean = false,
    val outputFolderDisplayName: String? = null,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val container = (application as FlacCueSplitterApp).container
    private val settingsRepo = container.settingsRepository
    private val albumRepo = container.safAlbumRepository
    private val jobController = container.splitJobController

    val settings: StateFlow<SplitterSettings> = settingsRepo.settings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SplitterSettings(),
    )

    val jobState: StateFlow<SplitJobState> = jobController.state

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            settingsRepo.settings.collect { s ->
                val outName = s.outputFolderUri?.let { raw ->
                    runCatching { albumRepo.getDisplayName(Uri.parse(raw)) }.getOrNull()
                }
                _uiState.update { it.copy(outputFolderDisplayName = outName) }
            }
        }
        viewModelScope.launch {
            jobController.state.collect { job ->
                when (job.phase) {
                    SplitJobPhase.RUNNING -> {
                        _uiState.update { it.copy(screen = AppScreen.PROGRESS) }
                    }
                    SplitJobPhase.FINISHED, SplitJobPhase.CANCELLED, SplitJobPhase.FAILED -> {
                        _uiState.update { it.copy(screen = AppScreen.RESULT) }
                    }
                    SplitJobPhase.IDLE -> Unit
                }
            }
        }
    }

    fun persistTreePermission(uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching {
            getApplication<Application>().contentResolver.takePersistableUriPermission(uri, flags)
        }.onFailure {
            runCatching {
                getApplication<Application>().contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
        }
    }

    fun openAlbumFolder(treeUri: Uri) {
        persistTreePermission(treeUri)
        viewModelScope.launch {
            settingsRepo.update { it.copy(lastFolderUri = treeUri.toString()) }
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val curSettings = settingsRepo.current()
                val docId = DocumentsContract.getTreeDocumentId(treeUri)
                val folderName = albumRepo.getDisplayName(treeUri)
                val albums = albumRepo.loadAlbumsInFolder(
                    treeUri = treeUri,
                    folderDocId = docId,
                    folderName = folderName,
                    encoding = curSettings.defaultEncoding,
                    splitOptions = SplitOptions(
                        includePregapInPrevious = curSettings.includePregapInPrevious,
                        preserveHtoa = curSettings.preserveHtoa,
                    ),
                )
                if (albums.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = getApplication<Application>().getString(R.string.no_albums_found),
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            currentAlbum = albums.first(),
                            editingFromBatch = false,
                            screen = AppScreen.PREVIEW,
                            errorMessage = null,
                        )
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = getApplication<Application>().getString(
                            R.string.error_load_folder,
                            e.message ?: e.javaClass.simpleName,
                        ),
                    )
                }
            }
        }
    }

    fun openBatchFolder(treeUri: Uri) {
        persistTreePermission(treeUri)
        viewModelScope.launch {
            settingsRepo.update { it.copy(lastFolderUri = treeUri.toString()) }
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val curSettings = settingsRepo.current()
                val albums = albumRepo.scanTreeForAlbums(
                    treeUri = treeUri,
                    encoding = curSettings.defaultEncoding,
                    splitOptions = SplitOptions(
                        includePregapInPrevious = curSettings.includePregapInPrevious,
                        preserveHtoa = curSettings.preserveHtoa,
                    ),
                )
                if (albums.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = getApplication<Application>().getString(R.string.no_albums_found),
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            batchAlbums = albums,
                            selectedBatchAlbumIds = albums.map { a -> a.id }.toSet(),
                            screen = AppScreen.BATCH_QUEUE,
                            errorMessage = null,
                        )
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = getApplication<Application>().getString(
                            R.string.error_load_folder,
                            e.message ?: e.javaClass.simpleName,
                        ),
                    )
                }
            }
        }
    }

    fun reopenLastFolder() {
        val raw = settings.value.lastFolderUri ?: return
        openAlbumFolder(Uri.parse(raw))
    }

    fun setOutputFolder(treeUri: Uri) {
        persistTreePermission(treeUri)
        viewModelScope.launch {
            settingsRepo.update { it.copy(outputFolderUri = treeUri.toString()) }
        }
    }

    fun clearOutputFolder() {
        viewModelScope.launch {
            settingsRepo.update { it.copy(outputFolderUri = null) }
        }
    }

    fun setShowSettingsSheet(show: Boolean) {
        _uiState.update { it.copy(showSettingsSheet = show) }
    }

    fun updateSettings(transform: (SplitterSettings) -> SplitterSettings) {
        viewModelScope.launch {
            val prev = settingsRepo.current()
            settingsRepo.update(transform)
            val next = settingsRepo.current()
            if (prev.includePregapInPrevious != next.includePregapInPrevious ||
                prev.preserveHtoa != next.preserveHtoa
            ) {
                val opts = SplitOptions(
                    includePregapInPrevious = next.includePregapInPrevious,
                    preserveHtoa = next.preserveHtoa,
                )
                _uiState.update { state ->
                    val rebuiltCurrent = state.currentAlbum?.let {
                        albumRepo.rebuildAlbum(it, it.encodingOverride, opts)
                    }
                    val rebuiltBatch = state.batchAlbums.map {
                        albumRepo.rebuildAlbum(it, it.encodingOverride, opts)
                    }
                    state.copy(currentAlbum = rebuiltCurrent, batchAlbums = rebuiltBatch)
                }
            }
        }
    }

    private fun updateCurrentAlbum(transform: (LoadedAlbum) -> LoadedAlbum) {
        _uiState.update { state ->
            val current = state.currentAlbum ?: return@update state
            val updated = transform(current)
            val updatedBatch = if (state.editingFromBatch) {
                state.batchAlbums.map { if (it.id == updated.id) updated else it }
            } else {
                state.batchAlbums
            }
            state.copy(currentAlbum = updated, batchAlbums = updatedBatch)
        }
    }

    fun setEncodingOverride(encoding: CueEncoding) {
        val s = settings.value
        val opts = SplitOptions(
            includePregapInPrevious = s.includePregapInPrevious,
            preserveHtoa = s.preserveHtoa,
        )
        updateCurrentAlbum { album -> albumRepo.rebuildAlbum(album, encoding, opts) }
    }

    fun toggleTrack(index: Int) {
        updateCurrentAlbum { album ->
            val nextSelected = if (index in album.selectedTrackIndices) {
                album.selectedTrackIndices - index
            } else {
                album.selectedTrackIndices + index
            }
            album.copy(selectedTrackIndices = nextSelected)
        }
    }

    fun selectAllTracks() {
        updateCurrentAlbum { album ->
            album.copy(selectedTrackIndices = album.plans.indices.toSet())
        }
    }

    fun clearTrackSelection() {
        updateCurrentAlbum { album ->
            album.copy(selectedTrackIndices = emptySet())
        }
    }

    fun updateTrackEdit(index: Int, edit: TrackEdit) {
        updateCurrentAlbum { album ->
            val updated = album.trackEdits.toMutableMap().apply { put(index, edit) }
            album.copy(trackEdits = updated)
        }
    }

    fun updateAlbumEdit(edit: AlbumEdit) {
        updateCurrentAlbum { album -> album.copy(albumEdit = edit) }
    }

    fun toggleBatchAlbum(albumId: String) {
        _uiState.update { state ->
            val next = if (albumId in state.selectedBatchAlbumIds) {
                state.selectedBatchAlbumIds - albumId
            } else {
                state.selectedBatchAlbumIds + albumId
            }
            state.copy(selectedBatchAlbumIds = next)
        }
    }

    fun selectAllBatchAlbums() {
        _uiState.update { state ->
            state.copy(selectedBatchAlbumIds = state.batchAlbums.map { it.id }.toSet())
        }
    }

    fun clearBatchSelection() {
        _uiState.update { state ->
            state.copy(selectedBatchAlbumIds = emptySet())
        }
    }

    fun openBatchAlbumForPreview(albumId: String) {
        _uiState.update { state ->
            val target = state.batchAlbums.firstOrNull { it.id == albumId } ?: return@update state
            state.copy(
                currentAlbum = target,
                editingFromBatch = true,
                screen = AppScreen.PREVIEW,
            )
        }
    }

    fun startSingleSplit() {
        val album = _uiState.value.currentAlbum ?: return
        if (album.selectedTrackIndices.isEmpty()) return
        val curSettings = settings.value
        val outputUri = curSettings.outputFolderUri?.let { Uri.parse(it) }
        jobController.enqueueAndStart(
            albums = listOf(album),
            settings = curSettings,
            outputTreeUri = outputUri,
            isBatch = false,
        )
    }

    fun startBatchSplit() {
        val state = _uiState.value
        val selected = state.batchAlbums.filter { it.id in state.selectedBatchAlbumIds }
        if (selected.isEmpty()) return
        val curSettings = settings.value
        val outputUri = curSettings.outputFolderUri?.let { Uri.parse(it) }
        jobController.enqueueAndStart(
            albums = selected,
            settings = curSettings,
            outputTreeUri = outputUri,
            isBatch = true,
        )
    }

    fun cancelSplit() {
        jobController.requestCancel()
    }

    fun canRetryFailed(): Boolean = jobController.canRetryFailed()

    fun retryFailed() {
        jobController.retryFailed()
    }

    fun navigateBackFromPreview() {
        _uiState.update { state ->
            state.copy(
                screen = if (state.editingFromBatch) AppScreen.BATCH_QUEUE else AppScreen.START,
                errorMessage = null,
            )
        }
    }

    fun navigateBackFromBatch() {
        _uiState.update {
            it.copy(
                screen = AppScreen.START,
                batchAlbums = emptyList(),
                selectedBatchAlbumIds = emptySet(),
                editingFromBatch = false,
                errorMessage = null,
            )
        }
    }

    fun resetToStart() {
        jobController.reset()
        _uiState.update {
            it.copy(
                screen = AppScreen.START,
                currentAlbum = null,
                batchAlbums = emptyList(),
                selectedBatchAlbumIds = emptySet(),
                editingFromBatch = false,
                errorMessage = null,
            )
        }
    }
}
