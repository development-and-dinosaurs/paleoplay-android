package uk.co.developmentanddinosaurs.paleoplay

import android.app.Application
import uk.co.developmentanddinosaurs.paleoplay.data.PreferencesStore
import uk.co.developmentanddinosaurs.paleoplay.worker.DailyExportWorker

class PaleoplayApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val store = PreferencesStore(this)
        if (store.isAutoExportEnabled() && (store.isDriveConnected() || store.getExportTreeUri() != null || store.getScreenshotsTreeUri() != null)) {
            DailyExportWorker.schedule(this, replaceExisting = false)
        }
    }
}
