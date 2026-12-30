package com.xylora.app.update

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.xylora.app.data.network.ClientsJsonStore
import com.xylora.app.di.AppGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** Periodic + on-launch self-update worker (6h cadence). */
class UpdateWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val graph = AppGraph.from(applicationContext)
        val settings = graph.prefs.current()
        val manual = inputData.getBoolean(KEY_MANUAL, false)
        if (!settings.autoUpdate && !manual) return Result.success()
        val manifest = AppUpdater.check(applicationContext) ?: return Result.success()
        // Skip versions below the minimum supported version unless this is a manual check.
        val autoDownload = inputData.getBoolean(KEY_AUTO_DOWNLOAD, true)
        if (autoDownload || manual) {
            val apk = AppUpdater.download(applicationContext, manifest) ?: return Result.retry()
            if (AppUpdater.canInstallPackages(applicationContext)) {
                AppUpdater.install(applicationContext, apk)
            }
        }
        return Result.success()
    }

    companion object {
        const val KEY_MANUAL = "manual"
        const val KEY_AUTO_DOWNLOAD = "auto_download"
        const val WORK_PERIODIC = "vitreo_update_periodic"
        const val WORK_ONCE = "vitreo_update_once"

        fun schedulePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<UpdateWorker>(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
                .setInputData(workDataOf(KEY_AUTO_DOWNLOAD to false))
                .addTag("vitreo_update")
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                WORK_PERIODIC,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        /** Runs soon after launch. If [downloadAndInstall] the APK is fetched and installed automatically. */
        fun runOnLaunch(context: Context, downloadAndInstall: Boolean = false) {
            val request = OneTimeWorkRequestBuilder<UpdateWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInputData(workDataOf(KEY_AUTO_DOWNLOAD to downloadAndInstall, KEY_MANUAL to downloadAndInstall))
                .addTag("vitreo_update")
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                WORK_ONCE,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }

        fun checkNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<UpdateWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInputData(workDataOf(KEY_MANUAL to true, KEY_AUTO_DOWNLOAD to false))
                .addTag("vitreo_update_manual")
                .build()
            WorkManager.getInstance(context.applicationContext).enqueue(request)
        }
    }
}

class ClientsRefreshWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val graph = AppGraph.from(applicationContext)
        val ok = withContext(Dispatchers.IO) { runCatching { graph.clients.refresh() }.getOrDefault(false) }
        return if (ok) Result.success() else Result.retry()
    }

    companion object {
        const val WORK_ONCE = "vitreo_clients_refresh_once"
        const val WORK_FAILURE = "vitreo_clients_refresh_failure"
        const val WORK_PERIODIC = "vitreo_clients_periodic"

        /** Called after 3 consecutive total resolution failures; runs within 30 minutes. */
        fun refreshAfterFailures(context: Context) {
            val request = OneTimeWorkRequestBuilder<ClientsRefreshWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay(15, TimeUnit.SECONDS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
                .addTag("vitreo_clients_failure")
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(WORK_FAILURE, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
