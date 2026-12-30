package io.github.simonmcschubert.workout.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {
    @Test
    fun `reads the general status`() {
        // 960.00 s, 4372.5 m, fixed time interval, rest, state 3, inactive, drag factor 118
        val bytes = "007701" + "cdaa00" + "06" + "02" + "03" + "00" + "00" + "141100" + "c05d00" + "00" + "76"
        assertEquals(
            GeneralStatus(960_000, 43_725, 6, 2, 3, 0, 4372, 118),
            GeneralStatus.parse(bytes.hexToBytes()),
        )
    }

    @Test
    fun `reads pace, stroke rate, heart rate and rest`() {
        // 12.34 s, speed, 27 strokes, 171 bpm, 1:49.80, 1:50.10, 35 m in rest, 178.50 s of rest left
        val bytes = "d20400" + "c911" + "1b" + "ab" + "e42a" + "022b" + "2300" + "ba4500" + "00"
        assertEquals(
            AdditionalStatus(12_340, 27, 171, 109_800, 110_100, 35, 178_500),
            AdditionalStatus.parse(bytes.hexToBytes()),
        )
    }

    @Test
    fun `heart rate 255 and 0 mean none`() {
        for (none in listOf("ff", "00")) {
            val bytes = "d20400c9111b${none}e42a022b2300ba450000".hexToBytes()
            assertNull(AdditionalStatus.parse(bytes)!!.heartRate)
        }
    }

    @Test
    fun `ignores packets that are too short`() {
        assertNull(GeneralStatus.parse(ByteArray(18)))
        assertNull(AdditionalStatus.parse(ByteArray(15)))
        assertNull(HeartRate.parse(byteArrayOf(0)))
        assertNull(HeartRate.parse(byteArrayOf(1, 100)))
    }

    @Test
    fun `finds the monitor by name or service`() {
        assertTrue(Pm5.isMonitor("PM5 430000000 Row", emptyList()))
        assertTrue(Pm5.isMonitor(null, listOf("CE060000-43E5-11E4-916C-0800200C9A66")))
        assertTrue(Pm5.isMonitor(null, listOf(Pm5.uuid(Pm5.DEVICE_INFO_SERVICE))))
        assertFalse(Pm5.isMonitor("Treadmill", listOf("00001826-0000-1000-8000-00805f9b34fb")))
    }

    @Test
    fun `reads heart rate in both widths`() {
        assertEquals(HeartRate(142, true), HeartRate.parse("068e".hexToBytes()))
        assertEquals(HeartRate(142, false), HeartRate.parse("048e".hexToBytes()))
        assertEquals(HeartRate(142, null), HeartRate.parse("108e0003".hexToBytes()))
        assertEquals(HeartRate(300, null), HeartRate.parse("012c01".hexToBytes()))
    }

    @Test
    fun `the fake rower speaks the same protocol`() {
        val packets = FakeRower(paceMs = 120_000).packets(240_000)
        val general = GeneralStatus.parse(packets.getValue(Pm5.GENERAL_STATUS))!!
        val additional = AdditionalStatus.parse(packets.getValue(Pm5.ADDITIONAL_STATUS))!!
        assertEquals(240_000, general.elapsedMs)
        assertEquals(10_000, general.distanceDm)
        assertEquals(120_000, additional.paceMs)
        assertEquals(128, HeartRate.parse(FakeStrap().packet(0))!!.bpm)
    }
}
