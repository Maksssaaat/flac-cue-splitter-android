package com.flaccuesplitter.app

import android.app.Application
import com.flaccuesplitter.app.di.AppContainer

class FlacCueSplitterApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
