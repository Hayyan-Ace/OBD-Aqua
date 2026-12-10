package com.example.obd_aqua

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.obd_aqua.health.AlertNotifier
import com.example.obd_aqua.ui.nav.AquaNavHost
import com.example.obd_aqua.ui.theme.AquaTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    /** An alert notification was tapped: open that alert. */
    private var pendingAlert by mutableStateOf<Long?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) pendingAlert = alertIdOf(intent)
        setContent {
            AquaTheme {
                AquaNavHost(openAlert = pendingAlert, onAlertOpened = { pendingAlert = null })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        alertIdOf(intent)?.let { pendingAlert = it }
    }

    private fun alertIdOf(intent: Intent?): Long? =
        intent?.getLongExtra(AlertNotifier.EXTRA_ALERT_ID, -1L)?.takeIf { it > 0 }
}
