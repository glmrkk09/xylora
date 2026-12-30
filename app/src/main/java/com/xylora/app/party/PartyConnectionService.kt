package com.xylora.app.party

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.xylora.app.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps the party's socket and voice chat alive while the app is backgrounded.
 *
 * Without this, Android can freeze the app's network access a few seconds after
 * the screen is off or Xylora leaves the foreground (Doze / App Standby), which is
 * why the room used to show "Reconnecting…" forever once you left the app. This
 * service runs as long as [PartyClient] reports you're in a party and stops itself
 * the moment you leave or the party ends, so nothing lingers afterward.
 */
class PartyConnectionService : Service() {
    private val scope = MainScope()
    private var watch: Job? = null
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_LEAVE) {
            PartyClient.leave()
            stopSelf()
            return START_NOT_STICKY
        }
        val state = PartyClient.state.value
        if (!state.inParty) {
            stopSelf()
            return START_NOT_STICKY
        }
        show(state)
        hold()
        if (watch == null) {
            watch = scope.launch {
                PartyClient.state.collect { if (!it.inParty) stopSelf() else show(it) }
            }
        }
        return START_NOT_STICKY
    }

    private fun show(state: PartyClient.State) {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Listening party", NotificationManager.IMPORTANCE_LOW))
        val isHost = state.you?.isHost == true
        val leave = PendingIntent.getService(
            this, 0, Intent(this, PartyConnectionService::class.java).setAction(ACTION_LEAVE), PendingIntent.FLAG_IMMUTABLE,
        )
        val title = state.playback.track?.title?.takeIf { it.isNotBlank() } ?: "Listening party"
        val text = when {
            !state.live -> "Reconnecting…"
            isHost -> "Hosting · code ${state.code}"
            else -> "Connected · code ${state.code}"
        }
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_xylora)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, if (isHost) "End party" else "Leave party", leave)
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
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "xylora:party_link")
            .apply { acquire(MAX_SESSION_MS) }
    }

    override fun onDestroy() {
        scope.cancel()
        wake?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    private companion object {
        const val CHANNEL = "party_connection"
        const val NOTIFICATION_ID = 4208
        const val ACTION_LEAVE = "com.xylora.app.party.LEAVE"
        const val MAX_SESSION_MS = 6 * 60 * 60 * 1000L
    }
}
