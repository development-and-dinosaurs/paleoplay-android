package com.developmentanddinosaurs.paleoplay

import android.app.Application
import com.developmentanddinosaurs.paleoplay.data.PreferencesStore
import com.developmentanddinosaurs.paleoplay.worker.DailyExportWorker

class PaleoplayApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val store = PreferencesStore(this)
        if (store.isAutoExportEnabled() && (store.isDriveConnected() || store.getExportTreeUri() != null || store.getScreenshotsTreeUri() != null)) {
            DailyExportWorker.schedule(this)
        }
    }
}
