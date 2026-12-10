package com.example.obd_aqua

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.example.obd_aqua.session.SessionService
import com.example.obd_aqua.diagnostics.DiagnosticsManager
import com.example.obd_aqua.health.AlertNotifier
import com.example.obd_aqua.health.HealthMonitor
import com.example.obd_aqua.trips.TripRecorder
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class AquaApp : Application() {

    /** Created at start so it watches every session, even if the Health screen is never opened. */
    @Inject lateinit var diagnostics: DiagnosticsManager

    /** Created at start so every session's readings are recorded as trips. */
    @Inject lateinit var trips: TripRecorder

    /** Created at start so every session is checked for alerts and teaches the baselines. */
    @Inject lateinit var health: HealthMonitor

    @Inject lateinit var notifier: AlertNotifier

    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(
            SessionService.CHANNEL_ID,
            "Live session",
            NotificationManager.IMPORTANCE_LOW,
        ).apply { description = "Shown while the app is connected to the OBD adapter" }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        notifier.createChannels()
    }
}
