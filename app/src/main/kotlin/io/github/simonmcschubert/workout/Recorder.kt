package io.github.simonmcschubert.workout

import android.content.Context
import android.os.Build
import android.os.SystemClock
import io.github.simonmcschubert.workout.core.Entry
import io.github.simonmcschubert.workout.core.RecordingWriter
import io.github.simonmcschubert.workout.core.toHex
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Writes everything the devices send into one file per workout. When a workout looks
 * wrong, this shows whether the PM5, the connection or the app was at fault, and a
 * later version can read from it what this one did not.
 */
class Recorder(context: Context) {
    private val dir = File(context.filesDir, "recordings").apply { mkdirs() }
    private var writer: RecordingWriter? = null
    private var file: FileOutputStream? = null
    private var openedAt = 0L

    /** Two at once would take each other's files for deleted ones. */
    private val packing = Any()
    private var current: File? = null

    /** Notes from before the workout, such as what the devices offer. */
    private val earlier = ArrayDeque<Entry.Note>()

    @Synchronized
    fun start(startedAt: Long) {
        stop()
        openedAt = SystemClock.elapsedRealtime()
        current = path(startedAt)
        // Without raw data the workout itself still counts, so a full disk must not stop it.
        writer = try {
            val out = FileOutputStream(path(startedAt)).also { file = it }
            RecordingWriter(out.bufferedWriter())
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
        current = null
        file = null
    }

    /** Puts what was written so far onto the storage, where an empty battery can't take it. Takes a moment. */
    fun sync() {
        val descriptor = synchronized(this) { file?.fd } ?: return
        // Outside the lock, so that no packet has to wait.
        try {
            descriptor.sync()
        } catch (_: IOException) {
            // Closed meanwhile, or the disk is full. The workout itself still counts.
        }
    }

    /** Packs finished recordings, which makes them about seven times smaller. Takes a moment. */
    fun pack() = synchronized(packing) {
        for (file in dir.listFiles().orEmpty().filter { it.extension == "tsv" }) {
            if (synchronized(this) { file == current }) continue
            val part = File(dir, file.name + ".part")
            try {
                FileOutputStream(part).use { out ->
                    GZIPOutputStream(out).use { zip ->
                        file.inputStream().use { it.copyTo(zip) }
                        zip.finish()
                        // Before the original goes, for the case of an empty battery.
                        out.fd.sync()
                    }
                }
                // The workout may have been deleted meanwhile.
                if (part.renameTo(packed(file)) && !file.delete()) packed(file).delete()
            } catch (_: IOException) {
                part.delete()
            }
        }
    }

    /** The name for the raw data of a workout, or null when there is none. */
    fun name(startedAt: Long): String? = path(startedAt).takeIf { it.exists() || packed(it).exists() }?.name

    /** The raw data of a workout. */
    @Throws(IOException::class)
    fun read(startedAt: Long): ByteArray {
        val file = path(startedAt)
        return if (file.exists()) file.readBytes() else GZIPInputStream(packed(file).inputStream()).use { it.readBytes() }
    }

    fun delete(startedAt: Long) {
        val file = path(startedAt)
        if (synchronized(this) { file == current }) stop()
        file.delete()
        packed(file).delete()
    }

    private fun packed(file: File) = File(dir, file.name + ".gz")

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
        const val MAX_EARLIER = 300
    }
}
