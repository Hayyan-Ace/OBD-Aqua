package com.example.obd_aqua.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

/**
 * Wraps [connect] so the first Connect asks for the notification permission (Android 13+) that the
 * session notification needs. The session starts whatever the answer is.
 */
@Composable
fun rememberConnectAction(connect: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val current = rememberUpdatedState(connect)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { current.value() }
    return {
        val needsAsk = Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needsAsk) launcher.launch(Manifest.permission.POST_NOTIFICATIONS) else current.value()
    }
}
