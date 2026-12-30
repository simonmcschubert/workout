package io.github.simonmcschubert.workout

import android.content.Context
import android.os.Build
import android.os.SystemClock
import io.github.simonmcschubert.workout.core.Entry
import io.github.simonmcschubert.workout.core.RecordingWriter
import io.github.simonmcschubert.workout.core.toHex
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Writes what the devices send into one file per workout. When a workout looks
 * wrong, this shows whether the PM5, the connection or the app was at fault.
 */
class Recorder(context: Context) {
    private val dir = File(context.filesDir, "recordings").apply { mkdirs() }
    private var writer: RecordingWriter? = null
    private var openedAt = 0L

    /** Notes from before the workout, such as what the devices offer. */
    private val earlier = ArrayDeque<Entry.Note>()

    @Synchronized
    fun start(startedAt: Long) {
        stop()
        dir.listFiles().orEmpty().sortedByDescending { it.name }.drop(KEEP - 1).forEach { it.delete() }
        openedAt = SystemClock.elapsedRealtime()
        // Without raw data the workout itself still counts, so a full disk must not stop it.
        writer = try {
            RecordingWriter(path(startedAt).bufferedWriter())
        } catch (_: IOException) {
            return
        }
        write(Entry.Note(0, "app", "version ${BuildConfig.VERSION_NAME}, ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, started ${Instant.ofEpochMilli(startedAt)}"))
        earlier.forEach { write(it.copy(atMs = it.atMs - openedAt)) }
    }

    @Synchronized
    fun stop() {
        writer?.let { runCatching { it.close() } }
        writer = null
    }

    /** The raw data of a workout; the app keeps the last [KEEP]. */
    fun file(startedAt: Long): File? = path(startedAt).takeIf { it.exists() }

    private fun path(startedAt: Long): File {
        val time = Instant.ofEpochMilli(startedAt).atZone(ZoneId.of("UTC"))
        return File(dir, time.format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss")) + ".tsv")
    }

    @Synchronized
    fun packet(source: String, channel: String, bytes: ByteArray) {
        if (writer != null) write(Entry.Packet(SystemClock.elapsedRealtime() - openedAt, source, channel, bytes.toHex()))
    }

    @Synchronized
    fun note(source: String, text: String) {
        val now = SystemClock.elapsedRealtime()
        earlier.addLast(Entry.Note(now, source, text))
        if (earlier.size > MAX_EARLIER) earlier.removeFirst()
        if (writer != null) write(Entry.Note(now - openedAt, source, text))
    }

    private fun write(entry: Entry) {
        try {
            writer?.write(entry)
        } catch (_: IOException) {
            stop()
        }
    }

    private companion object {
        const val KEEP = 10
        const val MAX_EARLIER = 300
    }
}
