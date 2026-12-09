package com.example.obd_aqua.transport.log

import java.io.File
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Session log files in one directory: `session_<yyyyMMdd_HHmmss>.log` plus any `_partN` files.
 * Keeps the newest [keepSessions] sessions.
 */
class SessionLogStore(
    private val dir: File,
    private val maxBytesPerFile: Long = 20L * 1024 * 1024,
    private val keepSessions: Int = 50,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {

    data class Session(val id: String, val files: List<File>, val totalBytes: Long, val lastModifiedMs: Long)

    /**
     * Starts a new session log, then drops the oldest sessions beyond the limit.
     * A [tag] is appended to the id (`session_20261209_181500_sim`) so special sessions stand out.
     */
    @Synchronized
    fun open(header: List<Pair<String, String>>, tag: String? = null): RawFrameLog {
        dir.mkdirs()
        val base = "session_" + STAMP.withZone(zone).format(Instant.ofEpochMilli(clock())) + (tag?.let { "_$it" } ?: "")
        var id = base
        var n = 2
        while (File(dir, "$id.log").exists()) id = "${base}_${n++}"
        val log = RawFrameLog(id, dir, header, maxBytesPerFile, clock)
        prune()
        return log
    }

    /** Newest first. */
    fun sessions(): List<Session> {
        val files = dir.listFiles { f -> f.isFile && f.name.startsWith("session_") && f.name.endsWith(".log") }.orEmpty()
        return files.groupBy { sessionIdOf(it.name) }
            .map { (id, parts) ->
                val sorted = parts.sortedBy { partNumber(it.name) }
                Session(id, sorted, sorted.sumOf { it.length() }, sorted.maxOf { it.lastModified() })
            }
            .sortedByDescending { it.id }
    }

    /** Writes every part of [sessionId] into a zip on [out]. */
    fun zip(sessionId: String, out: OutputStream) {
        val session = sessions().firstOrNull { it.id == sessionId } ?: error("No session $sessionId")
        ZipOutputStream(out).use { zip ->
            for (file in session.files) {
                zip.putNextEntry(ZipEntry(file.name))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    fun delete(sessionId: String) {
        sessions().firstOrNull { it.id == sessionId }?.files?.forEach { it.delete() }
    }

    private fun prune() {
        sessions().drop(keepSessions).forEach { s -> s.files.forEach { it.delete() } }
    }

    companion object {
        private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
        private val PART = Regex("_part(\\d+)\\.log$")

        internal fun sessionIdOf(fileName: String): String =
            fileName.replace(PART, "").removeSuffix(".log")

        private fun partNumber(fileName: String): Int =
            PART.find(fileName)?.groupValues?.get(1)?.toInt() ?: 1
    }
}
