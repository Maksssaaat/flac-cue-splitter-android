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
    PREVIEW,
    PROGRESS,
    RESULT,
}

data class MainUiState(
    val screen: AppScreen = AppScreen.START,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val currentAlbum: LoadedAlbum? = null,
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
            val album = _uiState.value.currentAlbum
            if (album != null &&
                (prev.includePregapInPrevious != next.includePregapInPrevious ||
                    prev.preserveHtoa != next.preserveHtoa)
            ) {
                val rebuilt = albumRepo.rebuildAlbum(
                    album = album,
                    newEncoding = album.encodingOverride,
                    splitOptions = SplitOptions(
                        includePregapInPrevious = next.includePregapInPrevious,
                        preserveHtoa = next.preserveHtoa,
                    ),
                )
                _uiState.update { it.copy(currentAlbum = rebuilt) }
            }
        }
    }

    fun setEncodingOverride(encoding: CueEncoding) {
        val album = _uiState.value.currentAlbum ?: return
        val s = settings.value
        val rebuilt = albumRepo.rebuildAlbum(
            album = album,
            newEncoding = encoding,
            splitOptions = SplitOptions(
                includePregapInPrevious = s.includePregapInPrevious,
                preserveHtoa = s.preserveHtoa,
            ),
        )
        _uiState.update { it.copy(currentAlbum = rebuilt) }
    }

    fun toggleTrack(index: Int) {
        _uiState.update { state ->
            val album = state.currentAlbum ?: return@update state
            val nextSelected = if (index in album.selectedTrackIndices) {
                album.selectedTrackIndices - index
            } else {
                album.selectedTrackIndices + index
            }
            state.copy(currentAlbum = album.copy(selectedTrackIndices = nextSelected))
        }
    }

    fun selectAllTracks() {
        _uiState.update { state ->
            val album = state.currentAlbum ?: return@update state
            state.copy(currentAlbum = album.copy(selectedTrackIndices = album.plans.indices.toSet()))
        }
    }

    fun clearTrackSelection() {
        _uiState.update { state ->
            val album = state.currentAlbum ?: return@update state
            state.copy(currentAlbum = album.copy(selectedTrackIndices = emptySet()))
        }
    }

    fun updateTrackEdit(index: Int, edit: TrackEdit) {
        _uiState.update { state ->
            val album = state.currentAlbum ?: return@update state
            val updated = album.trackEdits.toMutableMap().apply { put(index, edit) }
            state.copy(currentAlbum = album.copy(trackEdits = updated))
        }
    }

    fun updateAlbumEdit(edit: AlbumEdit) {
        _uiState.update { state ->
            val album = state.currentAlbum ?: return@update state
            state.copy(currentAlbum = album.copy(albumEdit = edit))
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

    fun cancelSplit() {
        jobController.requestCancel()
    }

    fun canRetryFailed(): Boolean = jobController.canRetryFailed()

    fun retryFailed() {
        jobController.retryFailed()
    }

    fun navigateBackFromPreview() {
        _uiState.update { it.copy(screen = AppScreen.START, errorMessage = null) }
    }

    fun resetToStart() {
        jobController.reset()
        _uiState.update {
            it.copy(
                screen = AppScreen.START,
                currentAlbum = null,
                errorMessage = null,
            )
        }
    }
}
