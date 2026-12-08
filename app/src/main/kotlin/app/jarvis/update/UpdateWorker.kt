package app.jarvis.update

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.jarvis.JarvisApp
import java.util.concurrent.TimeUnit

/** Checks GitHub for a new version about once a day. Fails silently. */
class UpdateWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as JarvisApp
        if (!app.settings.autoUpdate) return Result.success()
        if (System.currentTimeMillis() - app.settings.lastUpdateCheck < 23 * 3_600_000L) return Result.success()
        Updater.check(app, notify = true)
        return Result.success()
    }

    companion object {
        private const val NAME = "update-check"

        /** Schedules (or cancels) the daily check to match the setting. */
        fun schedule(ctx: Context, enabled: Boolean) {
            val wm = WorkManager.getInstance(ctx)
            if (!enabled) { wm.cancelUniqueWork(NAME); return }
            val req = PeriodicWorkRequestBuilder<UpdateWorker>(24, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}
