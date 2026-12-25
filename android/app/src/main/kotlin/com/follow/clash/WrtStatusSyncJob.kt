package com.follow.clash

import android.app.job.JobParameters
import android.app.job.JobService

/** Battery-friendly periodic FlClash Wrt status sync for the QS tile. */
class WrtStatusSyncJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        WrtTileService.syncFromJob(applicationContext) {
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = false
}
