package com.xylora.app.party

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.xylora.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object PartyHost {
    private var server: PartyServer? = null
    private val _port = MutableStateFlow<Int?>(null)
    val port: StateFlow<Int?> = _port.asStateFlow()

    suspend fun start(context: Context): Int? = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        stop(app)
        runCatching {
            val created = PartyServer(onStopped = ::ended)
            created.start()
            synchronized(this@PartyHost) {
                server = created
                _port.value = created.port
            }
            ContextCompat.startForegroundService(app, Intent(app, PartyHostService::class.java))
            created.port
        }.getOrElse {
            stop(app)
            null
        }
    }

    fun stop(context: Context) {
        synchronized(this) { server }?.stop()
    }

    private fun ended(dead: PartyServer) {
        synchronized(this) {
            if (server !== dead) return
            server = null
            _port.value = null
        }
        PartyTunnel.stop()
    }
}

class PartyHostService : Service() {
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private val scope = MainScope()
    private var watch: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            PartyClient.leave()
            PartyHost.stop(this)
            stopSelf()
            return START_NOT_STICKY
        }
        show()
        hold()
        watch?.cancel()
        watch = scope.launch { PartyHost.port.collect { if (it == null) stopSelf() } }
        return START_NOT_STICKY
    }

    private fun show() {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Play together", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(
            this, 0, Intent(this, PartyHostService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_xylora)
            .setContentTitle("Hosting a party")
            .setContentText("Friends on your Wi-Fi or hotspot can join")
            .setOngoing(true)
            .addAction(0, "End party", stop)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    @Suppress("DEPRECATION")
    private fun hold() {
        if (wake != null) return
        wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "xylora:party")
            .apply { acquire(MAX_SESSION_MS) }
        wifi = applicationContext.getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "xylora:party")
            .apply { acquire() }
    }

    override fun onDestroy() {
        scope.cancel()
        wake?.takeIf { it.isHeld }?.release()
        wifi?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    private companion object {
        const val CHANNEL = "party_host"
        const val NOTIFICATION_ID = 4207
        const val ACTION_STOP = "com.xylora.app.party.STOP"
        const val MAX_SESSION_MS = 6 * 60 * 60 * 1000L
    }
}
