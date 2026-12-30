package io.github.simonmcschubert.workout

import android.content.Context
import android.os.Build
import android.os.SystemClock
import io.github.simonmcschubert.workout.core.Entry
import io.github.simonmcschubert.workout.core.RecordingWriter
import io.github.simonmcschubert.workout.core.toHex
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class RecorderState(
    val startedAt: Long? = null,
    val packets: Int = 0,
    val files: List<File> = emptyList(),
    val problem: String? = null,
)

/** Writes everything the devices send into one file per recording. */
class Recorder(context: Context) {
    private val dir = File(context.filesDir, "recordings").apply { mkdirs() }
    private var writer: RecordingWriter? = null
    private var startedAt = 0L

    /** Notes from before the recording, such as what the devices offer. */
    private val earlier = ArrayDeque<Entry.Note>()

    private val _state = MutableStateFlow(RecorderState(files = files()))
    val state: StateFlow<RecorderState> = _state

    @Synchronized
    fun start() {
        if (writer != null) return
        val name = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss"))
        val new = try {
            RecordingWriter(File(dir, "$name.tsv").bufferedWriter())
        } catch (e: IOException) {
            _state.value = _state.value.copy(problem = "Cannot save: ${e.message}")
            return
        }
        writer = new
        startedAt = SystemClock.elapsedRealtime()
        _state.value = RecorderState(startedAt = startedAt, files = files())
        write(Entry.Note(0, "app", "version ${BuildConfig.VERSION_NAME}, ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, started ${OffsetDateTime.now()}"))
        earlier.forEach { write(it.copy(atMs = it.atMs - startedAt)) }
    }

    @Synchronized
    fun stop() {
        note("app", "stopped")
        writer?.let { runCatching { it.close() } }
        writer = null
        _state.value = _state.value.copy(startedAt = null, files = files())
    }

    @Synchronized
    fun packet(source: String, channel: String, bytes: ByteArray) {
        if (writer == null) return
        write(Entry.Packet(SystemClock.elapsedRealtime() - startedAt, source, channel, bytes.toHex()))
        writer?.let { _state.value = _state.value.copy(packets = it.packets) }
    }

    @Synchronized
    fun note(source: String, text: String) {
        val now = SystemClock.elapsedRealtime()
        earlier.addLast(Entry.Note(now, source, text))
        if (earlier.size > MAX_EARLIER) earlier.removeFirst()
        if (writer != null) write(Entry.Note(now - startedAt, source, text))
    }

    private fun write(entry: Entry) {
        try {
            writer?.write(entry)
        } catch (e: IOException) {
            _state.value = _state.value.copy(problem = "Cannot save: ${e.message}")
        }
    }

    private fun files(): List<File> = dir.listFiles().orEmpty().sortedByDescending { it.name }

    private companion object {
        const val MAX_EARLIER = 300
    }
}
