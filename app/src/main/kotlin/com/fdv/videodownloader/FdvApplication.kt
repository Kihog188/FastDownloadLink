package com.fdv.videodownloader

import android.app.Application
import android.content.res.Configuration
import com.fdv.videodownloader.core.common.locale.AppLanguageController
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class FdvApplication : Application() {

    @Inject
    lateinit var appInitializer: AppInitializer

    @Inject
    lateinit var appLanguage: AppLanguageController

    override fun onCreate() {
        super.onCreate() // Hilt injects fields here.
        appInitializer.start()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        appLanguage.refresh() // The device language may have changed, also while no screen is open.
    }
}
