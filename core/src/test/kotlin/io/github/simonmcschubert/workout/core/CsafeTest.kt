package io.github.simonmcschubert.workout.core

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CsafeTest {
    private fun spec(hex: String) = hex.replace(" ", "").lowercase()

    @Test
    fun `matches the examples in Concept2's document`() {
        assertEquals(spec("F1 76 07 01 01 01 13 02 01 01 61 F2"), Csafe.program(Plan("free")).single().toHex())
        assertEquals(
            // 20:00 with 4:00 splits
            spec("F1 76 18 01 01 05 03 05 00 00 01 D4 C0 05 05 00 00 00 5D C0 14 01 01 13 02 01 01 E0 F2"),
            Csafe.program(Plan("a", workS = 1200)).single().toHex(),
        )
        // The document prints 62 as the checksum, which contradicts its own rule.
        assertEquals(spec("F1 76 04 13 02 01 02 60 F2"), Csafe.TERMINATE.toHex())
    }

    @Test
    fun `four rounds of four minutes with three minutes rest`() {
        val round = "17 01 00 03 05 00 00 00 5D C0 04 02 00 B4 14 01 01"
        val last = "17 01 00 03 05 00 00 00 5D C0 04 02 00 00 14 01 01"
        assertEquals(
            spec("76 57 18 01 00 01 01 08 $round 18 01 01 $round 18 01 02 $round 18 01 03 $last 13 02 01 01"),
            Csafe.unwrap(Csafe.program(Plan("a", 4, 240, 180)).single())!!.toHex(),
        )
    }

    @Test
    fun `the largest plan fits into the frames`() {
        // F0 to F3 in the times need the most room: 0xF0F0 hundredths are 616.8 s
        val plans = listOf(Plan("a", 50, 5 * 3600, 595), Plan("b", 50, 617, 243), Plan("c", 50, 20, 10))
        for (plan in plans) {
            val frames = Csafe.program(plan)
            assertEquals(13, frames.size)
            assertTrue(frames.all { it.size <= 120 && Csafe.unwrap(it) != null })
        }
    }

    @Test
    fun `replaces bytes that look like flags`() {
        val contents = "76f0f1f2f301".hexToBytes()
        val frame = Csafe.wrap(contents)
        assertEquals("f176f300f301f302f3030177f2", frame.toHex())
        assertArrayEquals(contents, Csafe.unwrap(frame))
        assertNull(Csafe.unwrap(frame.also { it[1] = 0x77 }))
    }

    @Test
    fun `reads answers that arrive in pieces`() {
        val replies = Csafe.Replies()
        val answer = Csafe.wrap("017605010314 13".replace(" ", "").hexToBytes())
        assertNull(replies.add(answer.copyOfRange(0, 5)))
        assertEquals(Csafe.Reply.OK, replies.add(answer.copyOfRange(5, answer.size)))
        assertEquals(Csafe.Reply.REFUSED, replies.add(Csafe.wrap("91".hexToBytes())))
    }

    private class Port(val pm5: FakePm5, val answers: Boolean = true) : Pm5Port {
        override val status get() = GeneralStatus.parse(pm5.status().first().second)

        override suspend fun send(frame: ByteArray): Csafe.Reply? {
            delay(30)
            val answer = pm5.receive(frame).first
            return if (answers) Csafe.Replies().add(answer) else null
        }
    }

    @Test
    fun `sets every built-in plan`() = runTest {
        for (plan in Plan.BUILT_IN + Plan("long", 12, 30, 15)) {
            val port = Port(FakePm5())
            assertTrue(plan.title, port.setUp(plan))
            assertEquals(Csafe.workoutType(plan), port.status!!.workoutType)
        }
    }

    @Test
    fun `ends a running workout first`() = runTest {
        val pm5 = FakePm5().apply { receive(Csafe.program(Plan("free")).single()) }
        pm5.advance(20_000)
        assertTrue(pm5.rowing)
        assertTrue(Port(pm5).setUp(Plan("a", 4, 240, 180)))
    }

    @Test
    fun `says so when the PM5 refuses, and trusts the status when it does not answer`() = runTest {
        assertFalse(Port(FakePm5(refuses = true)).setUp(Plan("a", 4, 240, 180)))
        assertTrue(Port(FakePm5(), answers = false).setUp(Plan("a", 4, 240, 180)))
    }

    @Test
    fun `an old workout of the same type is not taken for the new one`() = runTest {
        val old = FakePm5().apply { receive(Csafe.program(Plan("old", 4, 180, 180)).single()) }
        val deaf = object : Pm5Port {
            override val status get() = GeneralStatus.parse(old.status().first().second)

            override suspend fun send(frame: ByteArray): Csafe.Reply? = null
        }
        assertFalse(deaf.setUp(Plan("new", 4, 240, 180)))
        assertTrue(Port(old).setUp(Plan("new", 4, 240, 180)))
    }
}
