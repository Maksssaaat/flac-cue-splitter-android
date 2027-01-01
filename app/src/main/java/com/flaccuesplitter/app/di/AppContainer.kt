package com.flaccuesplitter.app.di

import android.content.Context
import com.flaccuesplitter.app.data.SafAlbumRepository
import com.flaccuesplitter.app.data.SettingsRepository
import com.flaccuesplitter.app.service.SplitJobController

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    val settingsRepository = SettingsRepository(appContext)
    val safAlbumRepository = SafAlbumRepository(appContext)
    val splitJobController = SplitJobController(appContext, safAlbumRepository)
}
