package com.flaccuesplitter.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import com.flaccuesplitter.app.ui.AppScreen
import com.flaccuesplitter.app.ui.MainViewModel
import com.flaccuesplitter.app.ui.components.SettingsBottomSheet
import com.flaccuesplitter.app.ui.screens.PreviewScreen
import com.flaccuesplitter.app.ui.screens.ProgressScreen
import com.flaccuesplitter.app.ui.screens.ResultScreen
import com.flaccuesplitter.app.ui.screens.StartScreen
import com.flaccuesplitter.app.ui.theme.FlacCueSplitterTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val settings by viewModel.settings.collectAsState()
            val uiState by viewModel.uiState.collectAsState()
            val jobState by viewModel.jobState.collectAsState()

            val albumFolderLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocumentTree(),
            ) { uri ->
                if (uri != null) viewModel.openAlbumFolder(uri)
            }

            val outputFolderLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocumentTree(),
            ) { uri ->
                if (uri != null) viewModel.setOutputFolder(uri)
            }

            val notificationPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission(),
            ) { _ ->
                // Proceed with splitting regardless of notification permission decision
                viewModel.startSingleSplit()
            }

            fun triggerSplitWithOptionalNotifPermission() {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED
                ) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    viewModel.startSingleSplit()
                }
            }

            FlacCueSplitterTheme(themeMode = settings.themeMode) {
                when (uiState.screen) {
                    AppScreen.START -> StartScreen(
                        settings = settings,
                        outputFolderDisplayName = uiState.outputFolderDisplayName,
                        isLoading = uiState.isLoading,
                        errorMessage = uiState.errorMessage,
                        onPickAlbumFolder = { albumFolderLauncher.launch(null) },
                        onReopenLastFolder = { viewModel.reopenLastFolder() },
                        onChooseOutputFolder = { outputFolderLauncher.launch(null) },
                        onResetOutputFolder = { viewModel.clearOutputFolder() },
                        onOpenSettings = { viewModel.setShowSettingsSheet(true) },
                    )

                    AppScreen.PREVIEW -> {
                        val album = uiState.currentAlbum
                        if (album != null) {
                            PreviewScreen(
                                album = album,
                                settings = settings,
                                onBack = { viewModel.navigateBackFromPreview() },
                                onOpenSettings = { viewModel.setShowSettingsSheet(true) },
                                onEncodingChange = { viewModel.setEncodingOverride(it) },
                                onToggleTrack = { viewModel.toggleTrack(it) },
                                onSelectAll = { viewModel.selectAllTracks() },
                                onClearSelection = { viewModel.clearTrackSelection() },
                                onUpdateTrackEdit = { idx, edit -> viewModel.updateTrackEdit(idx, edit) },
                                onUpdateAlbumEdit = { edit -> viewModel.updateAlbumEdit(edit) },
                                onStartSplit = { triggerSplitWithOptionalNotifPermission() },
                            )
                        }
                    }

                    AppScreen.PROGRESS -> ProgressScreen(
                        jobState = jobState,
                        onCancel = { viewModel.cancelSplit() },
                    )

                    AppScreen.RESULT -> ResultScreen(
                        jobState = jobState,
                        canRetryFailed = viewModel.canRetryFailed(),
                        onRetryFailed = { viewModel.retryFailed() },
                        onDone = { viewModel.resetToStart() },
                    )
                }

                if (uiState.showSettingsSheet) {
                    SettingsBottomSheet(
                        settings = settings,
                        onUpdate = { viewModel.updateSettings(it) },
                        onDismiss = { viewModel.setShowSettingsSheet(false) },
                    )
                }
            }
        }
    }
}
