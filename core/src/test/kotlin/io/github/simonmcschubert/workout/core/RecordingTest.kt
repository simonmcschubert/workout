package io.github.simonmcschubert.workout.core

import java.io.StringWriter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class RecordingTest {
    private val entries = listOf(
        Entry.Note(-1200, "strap", "connected"),
        Entry.Packet(0, "pm5", "0031", "00ff10"),
        Entry.Packet(503, "strap", "2a37", "068e"),
    )

    private fun written(entries: List<Entry>): String {
        val out = StringWriter()
        RecordingWriter(out).use { writer -> entries.forEach(writer::write) }
        return out.toString()
    }

    @Test
    fun `reads back what it wrote`() = assertEquals(entries, Recording.parse(written(entries)))

    @Test
    fun `a line cut off by a crash does not lose the others`() {
        val text = written(entries)
        assertEquals(entries.dropLast(1), Recording.parse(text.dropLast(2)))
        assertEquals(entries.dropLast(1), Recording.parse(text.dropLast(8)))
    }

    @Test
    fun `a note stays on one line`() {
        val note = Entry.Note(5, "app", "two\nlines\tand a tab")
        assertEquals(listOf(note.copy(text = "two lines and a tab")), Recording.parse(written(listOf(note))))
    }

    @Test
    fun `hex round trip`() {
        val bytes = byteArrayOf(0, -1, 16, 127)
        assertEquals("00ff107f", bytes.toHex())
        assertArrayEquals(bytes, "00ff107f".hexToBytes())
    }
}
