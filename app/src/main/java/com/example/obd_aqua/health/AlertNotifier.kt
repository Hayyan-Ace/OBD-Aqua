package com.example.obd_aqua.health

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.obd_aqua.MainActivity
import com.example.obd_aqua.R
import com.example.obd_aqua.data.db.AlertEntity
import com.example.obd_aqua.data.db.TripSource
import com.example.obd_aqua.health.alerts.AlertLevel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * System notifications for Warning and Critical alerts. Critical goes to a channel with sound, but
 * only while driving; otherwise it goes to the quiet channel (spec: "Critical also plays a sound
 * while driving").
 */
@Singleton
class AlertNotifier @Inject constructor(@ApplicationContext private val context: Context) {

    fun createChannels() {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERTS, "Car alerts", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Warnings and critical alerts about the car"
                setSound(null, null)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_CRITICAL_SOUND, "Critical alerts while driving", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Critical alerts raised while the car is moving, with sound"
            },
        )
    }

    fun post(alert: AlertEntity, source: TripSource, driving: Boolean) {
        if (!alert.level.notifies) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val critical = alert.level == AlertLevel.CRITICAL
        val channel = if (critical && driving) CHANNEL_CRITICAL_SOUND else CHANNEL_ALERTS
        val open = PendingIntent.getActivity(
            context, alert.id.toInt(),
            Intent(context, MainActivity::class.java).putExtra(EXTRA_ALERT_ID, alert.id).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val prefix = when (source) {
            TripSource.CAR -> ""
            TripSource.DEMO -> "Demo: "
            TripSource.REPLAY -> "Replay: "
        }
        val n = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_alert)
            .setContentTitle(prefix + if (critical) "Critical: car alert" else "Car warning")
            .setContentText(alert.message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(alert.message))
            .setPriority(if (critical) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(NOTIFY_BASE + alert.id.toInt(), n) }
    }

    companion object {
        const val CHANNEL_ALERTS = "alerts"
        const val CHANNEL_CRITICAL_SOUND = "alerts_critical"
        const val EXTRA_ALERT_ID = "alert_id"
        private const val NOTIFY_BASE = 10_000
    }
}
