package com.example.obd_aqua.session

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.example.obd_aqua.transport.log.SessionLogStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Writes files to share into the cache (`share/`, cleared each time) and opens the Android share sheet. */
object LogSharing {

    suspend fun share(context: Context, store: SessionLogStore, sessionId: String) {
        val zip = withContext(Dispatchers.IO) {
            File(shareDir(context), "$sessionId.zip").also { f -> f.outputStream().use { store.zip(sessionId, it) } }
        }
        shareFile(context, zip, "application/zip", "Aqua OBD log $sessionId")
    }

    /** An empty `cache/share/` directory, the one the FileProvider exposes. */
    fun shareDir(context: Context): File {
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        return dir
    }

    fun shareFile(context: Context, file: File, mime: String, subject: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            Intent.createChooser(send, "Share ${file.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
