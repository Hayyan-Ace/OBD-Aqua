package com.example.obd_aqua.session

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.obd_aqua.MainActivity
import com.example.obd_aqua.R
import com.example.obd_aqua.elm.ElmSession
import com.example.obd_aqua.obd.poll.LivePoller
import com.example.obd_aqua.session.ConnectionManager.Phase
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject

/**
 * Keeps the session alive with the screen off (type `connectedDevice`). It starts with Connect,
 * stops itself when the session ends, and its notification offers Disconnect. The session itself
 * lives in [ConnectionManager]; if this service is destroyed while the session runs, the session ends too.
 */
@AndroidEntryPoint
class SessionService : Service() {

    @Inject lateinit var manager: ConnectionManager

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var started = false
    private var foreground = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISCONNECT) {
            manager.disconnect()
            if (!started) stopSelf()
            return START_NOT_STICKY
        }
        if (started) return START_NOT_STICKY
        started = true
        foreground = runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        }.isSuccess
        if (!foreground) {
            // E.g. a missing prerequisite permission on newer Android; the session still runs while the app is open.
            stopSelf()
            return START_NOT_STICKY
        }
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "obdaqua:session")
            .apply { acquire(WAKE_LOCK_MAX_MS) }
        scope.launch {
            manager.sessionActive.first { !it }
            stopSelf()
        }
        scope.launch {
            while (true) {
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, build())
                delay(NOTIFICATION_REFRESH_MS)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
        if (foreground && manager.sessionActive.value) manager.disconnect()
        super.onDestroy()
    }

    private fun build(): Notification {
        val status = manager.status.value
        val live = manager.live.value
        val title = when (status.phase) {
            Phase.IDLE -> "Starting…"
            Phase.CONNECTING -> "Connecting to ${status.adapterName ?: "adapter"}…"
            Phase.WAITING_TO_RETRY -> "Connection lost · retrying in ${status.retryInS} s"
            Phase.CONNECTED -> when {
                live.paused -> "Connected · polling paused"
                live.sessionState == ElmSession.State.WAITING_FOR_CAR ||
                    live.pollState == LivePoller.State.WAITING_FOR_CAR -> "Connected · waiting for the car"
                live.pollState == LivePoller.State.POLLING ->
                    String.format(Locale.US, "Live · %.1f req/s", live.stats.requestsPerSecond)
                else -> "Connected · starting up"
            }
        }
        val text = buildList {
            if (status.replayOf != null) {
                add("Replay ${status.replayProgress?.let { "${(it * 100).toInt()}%" } ?: ""}".trim())
            } else if (status.simulated) {
                add("Demo adapter: simulated data")
            }
            live.engineRunning?.let { add(if (it) "engine on" else "engine off") }
            live.readings["speed"]?.let { add("${it.value.toInt()} km/h") }
        }.joinToString(" · ").ifEmpty { status.adapterName.orEmpty() }

        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val disconnect = PendingIntent.getService(
            this, 1, Intent(this, SessionService::class.java).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_session)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Disconnect", disconnect)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "session"
        const val ACTION_DISCONNECT = "com.example.obd_aqua.DISCONNECT"
        private const val NOTIFICATION_ID = 1
        private const val NOTIFICATION_REFRESH_MS = 2_000L
        /** Upper bound in case the session never ends; a drive longer than this is unlikely. */
        private const val WAKE_LOCK_MAX_MS = 12L * 60 * 60 * 1000
    }
}
