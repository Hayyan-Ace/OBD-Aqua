package com.example.obd_aqua

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.example.obd_aqua.session.SessionService
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class AquaApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(
            SessionService.CHANNEL_ID,
            "Live session",
            NotificationManager.IMPORTANCE_LOW,
        ).apply { description = "Shown while the app is connected to the OBD adapter" }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }
}
