package com.xylora.app.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.xylora.app.MainActivity
import com.xylora.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

data class ActiveDownloadUi(val title: String, val progress: Int, val label: String)

/** Foreground data-sync service that pins an ongoing download progress notification. */
class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var manager: NotificationManager
    private var activeTitle: String = "Preparing download"

    override fun onCreate() {
        super.onCreate()
        manager = getSystemService(NotificationManager::class.java)
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                runCatching { startActive(activeTitle) }
                finish(startId)
                return START_NOT_STICKY
            }
            ACTION_TRACK_DB -> {
                startActive(intent.getStringExtra(EXTRA_TITLE) ?: "Downloading")
                scope.launch(Dispatchers.IO) {
                    val dao = com.xylora.app.di.AppGraph.from(applicationContext).db.downloadDao()
                    val list = dao.queuedOrActive()
                    val active = list.firstOrNull { it.state == com.xylora.app.data.local.DownloadEntity.ACTIVE }
                    if (active != null) {
                        updateNotification(active.title, percent(active.bytesDone, active.bytesTotal), formatProgress(active.bytesDone, active.bytesTotal, active.speedBps))
                    } else {
                        kotlinx.coroutines.delay(1200)
                        val remaining = dao.queuedOrActive()
                        if (remaining.none { it.state == com.xylora.app.data.local.DownloadEntity.ACTIVE || it.state == com.xylora.app.data.local.DownloadEntity.QUEUED }) {
                            kotlinx.coroutines.withContext(Dispatchers.Main) { finish(startId) }
                        }
                    }
                }
                return START_STICKY
            }
            else -> {
                val title = intent?.getStringExtra(EXTRA_TITLE) ?: "Downloading"
                val percent = intent?.getIntExtra(EXTRA_PERCENT, 0) ?: 0
                val label = intent?.getStringExtra(EXTRA_LABEL) ?: ""
                startActive(title)
                updateNotification(title, percent, label)
            }
        }
        return START_STICKY
    }

    private fun finish(startId: Int) {
        if (stopSelfResult(startId)) stopForegroundCompat()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopForegroundCompat()
        stopSelf()
    }

    private fun startActive(title: String) {
        activeTitle = title
        val notification = buildNotification(title, 0, "Starting…")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun updateNotification(title: String, percent: Int, label: String) {
        activeTitle = title
        manager.notify(NOTIF_ID, buildNotification(title, percent, label))
    }

    private fun buildNotification(title: String, percent: Int, label: String): Notification {
        val contentIntent = android.app.PendingIntent.getActivity(
            this,
            30,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_DOWNLOADS, true),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_xylora)
            .setContentTitle(title)
            .setContentText(label)
            .setContentIntent(contentIntent)
            .setOngoing(percent < 100)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true)
        if (percent in 1..99) {
            builder.setProgress(100, percent, false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "Downloads", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Download progress"
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            }
            manager.createNotificationChannel(ch)
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "vitreo_downloads"
        const val NOTIF_ID = 4102
        private const val ACTION_STOP = "com.xylora.app.action.DOWNLOAD_STOP"
        private const val ACTION_TRACK_DB = "com.xylora.app.action.DOWNLOAD_TRACK"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_PERCENT = "percent"
        private const val EXTRA_LABEL = "label"

        fun percent(done: Long, total: Long): Int = when {
            total <= 0L -> 0
            done <= 0L -> 0
            else -> ((done * 100L) / total).toInt().coerceIn(0, 100)
        }

        fun formatProgress(done: Long, total: Long, speed: Long): String {
            val d = formatBytes(done)
            val base = if (total > 0) "$d / ${formatBytes(total)}" else d
            return if (speed > 0) "$base • ${formatBytes(speed)}/s" else base
        }

        fun formatBytes(bytes: Long): String = when {
            bytes >= 1L shl 30 -> String.format("%.2f GB", bytes / (1L shl 30).toDouble())
            bytes >= 1L shl 20 -> String.format("%.1f MB", bytes / (1L shl 20).toDouble())
            bytes >= 1L shl 10 -> String.format("%.0f KB", bytes / 1024.0)
            else -> "$bytes B"
        }

        fun startTracking(context: Context, title: String = "Downloading") {
            runCatching {
                val intent = Intent(context, DownloadService::class.java).apply {
                    action = ACTION_TRACK_DB
                    putExtra(EXTRA_TITLE, title)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent) else context.startService(intent)
            }
        }

        fun update(context: Context, title: String, done: Long, total: Long, speed: Long) {
            runCatching {
                val intent = Intent(context, DownloadService::class.java).apply {
                    putExtra(EXTRA_TITLE, title)
                    putExtra(EXTRA_PERCENT, percent(done, total))
                    putExtra(EXTRA_LABEL, formatProgress(done, total, speed))
                }
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.startService(Intent(context, DownloadService::class.java).apply { action = ACTION_STOP })
            }
        }
    }
}
