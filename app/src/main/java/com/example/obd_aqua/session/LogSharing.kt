package com.example.obd_aqua.session

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.example.obd_aqua.transport.log.SessionLogStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Zips a session's log files into the cache and opens the Android share sheet. */
object LogSharing {

    suspend fun share(context: Context, store: SessionLogStore, sessionId: String) {
        val zip = withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "share").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            File(dir, "$sessionId.zip").also { f -> f.outputStream().use { store.zip(sessionId, it) } }
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", zip)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Aqua OBD log $sessionId")
            clipData = ClipData.newRawUri(zip.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            Intent.createChooser(send, "Share $sessionId").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
