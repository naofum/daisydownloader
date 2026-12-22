package com.github.naofum.daisydownloader

import android.app.Application

class DaisyDownloaderApp : Application() {

    lateinit var coordinator: ConversionCoordinator
        private set

    override fun onCreate() {
        super.onCreate()
        coordinator = ConversionCoordinator()
    }
}
