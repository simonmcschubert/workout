package io.github.simonmcschubert.workout.core

import java.io.Closeable
import java.io.Writer

/** What a recording holds: raw packets and notes such as "connected". */
sealed interface Entry {
    val atMs: Long

    data class Packet(override val atMs: Long, val source: String, val channel: String, val hex: String) : Entry

    data class Note(override val atMs: Long, val source: String, val text: String) : Entry
}

/**
 * One line per entry, separated by tabs: time in ms, source, channel, bytes as
 * hex. Notes have the channel "note". Each line is handed to the system at once,
 * so a crash of the app loses nothing before it.
 */
class RecordingWriter(private val out: Writer) : Closeable {
    var packets = 0
        private set

    fun write(entry: Entry) {
        when (entry) {
            is Entry.Packet -> {
                line(entry.atMs, entry.source, entry.channel, entry.hex)
                packets++
            }
            is Entry.Note -> line(entry.atMs, entry.source, NOTE, entry.text.replace(Regex("[\\t\\r\\n]+"), " "))
        }
    }

    private fun line(atMs: Long, vararg fields: String) {
        out.write("$atMs\t${fields.joinToString("\t")}\n")
        out.flush()
    }

    override fun close() = out.close()
}

object Recording {
    /** Notes of the app that [replay] needs, or needs to tell apart. */
    const val TAKEN = "the PM5 has the workout"
    const val REFUSED = "the PM5 did not take the workout"
    const val ALONE = "starting without the PM5"
    const val CONNECTED = "connected"

    /** The rower ended the workout. A second time means not to wait for the PM5. */
    const val STOPPED = "stopped by the rower"

    /** Skips lines it cannot read, for example a last line cut off by a crash. */
    fun parse(text: String): List<Entry> = text.lineSequence().mapNotNull(::parseLine).toList()

    private fun parseLine(line: String): Entry? {
        val fields = line.split('\t')
        if (fields.size != 4) return null
        val at = fields[0].toLongOrNull() ?: return null
        if (fields[2] == NOTE) return Entry.Note(at, fields[1], fields[3])
        if (fields[3].length % 2 != 0 || fields[3].any { it.digitToIntOrNull(16) == null }) return null
        return Entry.Packet(at, fields[1], fields[2], fields[3])
    }
}

private const val NOTE = "note"

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

fun String.hexToBytes(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
