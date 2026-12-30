package com.xylora.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.work.Configuration
import androidx.work.WorkManager
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.xylora.app.ui.components.YouTubeThumbnailFallback
import com.xylora.app.di.AppGraph
import com.xylora.app.download.DownloadScheduler
import com.xylora.app.download.DownloadService
import com.xylora.app.update.AppUpdater
import com.xylora.app.update.ClientsRefreshWorker
import com.xylora.app.update.ToolsCheckWorker
import com.xylora.app.update.UpdateWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class XyloraApp : Application(), Configuration.Provider, ImageLoaderFactory {

    lateinit var graph: AppGraph
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setMinimumLoggingLevel(android.util.Log.INFO)
            .build()

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .components { add(YouTubeThumbnailFallback()) }
        .build()

    override fun onCreate() {
        super.onCreate()
        AppLog.init(filesDir)
        CrashLog.install(this)
        graph = AppGraph.init(this)
        createChannels()
        // WorkManager is auto-initialized through Configuration.Provider before this completes
        // on some OEMs; scheduling calls are idempotent and safe either way.
        appScope.launch {
            runCatching { graph.clients.load() }.onFailure { AppLog.error("Startup", "graph.clients.load failed", it) }
            runCatching { graph.servers.load() }.onFailure { AppLog.error("Startup", "graph.servers.load failed", it) }
            runCatching {
                graph.db.downloadDao().resetActiveToQueued()
                DownloadScheduler.dispatch(applicationContext)
            }
            runCatching {
                val settings = graph.prefs.current()
                if (settings.autoUpdate) {
                    UpdateWorker.runOnLaunch(applicationContext, downloadAndInstall = true)
                }
            }
        }
        runCatching { UpdateWorker.schedulePeriodic(applicationContext) }.onFailure { AppLog.error("Startup", "UpdateWorker.schedulePeriodic failed", it) }
        runCatching {
            val work = WorkManager.getInstance(applicationContext)
            work.cancelUniqueWork(ClientsRefreshWorker.WORK_PERIODIC)
            ToolsCheckWorker.schedule(applicationContext)
        }.onFailure { AppLog.error("Startup", "ToolsCheckWorker.schedule failed", it) }
        appScope.launch {
            runCatching { DownloadScheduler.hideExisting(applicationContext) }
                .onFailure { AppLog.error("Startup", "Hiding old downloads failed", it) }
        }
        // Clean up half-finished update files from previous crashes.
        appScope.launch {
            runCatching {
                java.io.File(filesDir, "updates").listFiles()?.forEach { f ->
                    if (f.name.endsWith(".part")) f.delete()
                }
            }
            runCatching {
                // If an update was downloaded+verified earlier and the user granted permission, install it.
                if (AppUpdater.canInstallPackages(applicationContext)) {
                    val settings = graph.prefs.current()
                    if (settings.pendingUpdatePath.isNotBlank() && java.io.File(settings.pendingUpdatePath).exists()) {
                        AppUpdater.installPending(applicationContext)
                    }
                }
            }
        }
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val downloads = NotificationChannel(
                DownloadService.CHANNEL_ID,
                "Downloads",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Download progress"
                setSound(null, null)
                enableVibration(false)
            }
            nm.createNotificationChannel(downloads)
            val updates = NotificationChannel(
                "vitreo_updates",
                "Updates",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = "New version available" }
            nm.createNotificationChannel(updates)
        }
    }
}
