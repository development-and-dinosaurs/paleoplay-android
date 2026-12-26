package uk.co.developmentanddinosaurs.paleoplay

import android.app.Application
import uk.co.developmentanddinosaurs.paleoplay.worker.DailyExportWorker

class PaleoplayApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DailyExportWorker.ensureScheduled(this)
    }
}
