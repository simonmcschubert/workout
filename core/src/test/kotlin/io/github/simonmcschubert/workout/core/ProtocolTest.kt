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
            AdditionalStatus(12_340, 4553, 27, 171, 109_800, 110_100, 35, 178_500),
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
    fun `a strap is named without its serial number`() {
        val names = mapOf(
            "Polar H10 0A1B2C3D" to "Polar H10",
            "Polar H9 ABCDEFAB" to "Polar H9",
            "TICKR 1A2B" to "TICKR",
            "TICKR ABCD" to "TICKR",
            "HRM-Pro:123456" to "HRM-Pro",
            "Garmin HRM 600" to "Garmin HRM 600",
            "Polar H10 0A1B2C3D " to "Polar H10",
            "0A1B2C3D" to "",
            "0A:1B:2C:3D:4E:5F" to "",
            "Fake" to "Fake",
            "Heart Rate Face" to "Heart Rate Face",
            "" to "",
        )
        names.forEach { (name, short) -> assertEquals(short, HeartRate.nameWithoutSerial(name)) }
    }

    @Test
    fun `reads the results of an interval and of the workout`() {
        // interval 2: 240.0 s, 1093 m, 180 s of rest with 35 m
        val interval = "c05d00" + "b42a00" + "600900" + "450400" + "b400" + "2300" + "00" + "02"
        assertEquals(IntervalResult(1093, 2, 240_000, 35), IntervalResult.parse(interval.hexToBytes()))
        // 29 strokes, 163 and 115 bpm, 1:48.0, 85 kcal, 1255 kcal/h, 4.629 m/s, 278 W, drag factor 136
        val more = "000000" + "1d" + "a3" + "73" + "3804" + "5500" + "e704" + "1512" + "1601" + "88" + "02" + "00"
        assertEquals(IntervalExtra(2, 29, 85, 278, 136), IntervalExtra.parse(more.hexToBytes()))
        // 960.00 s, 4372.6 m of a variable interval workout; first without, a minute later with the recovery heart rate
        for ((recovery, bpm) in listOf("00" to null, "78" to 120)) {
            val summary = "fc353005" + "007701" + "ceaa00" + "1a" + "a0" + "9b" + "50" + "b4" + "76" + recovery + "08" + "4804"
            assertEquals(EndSummary(202612310548, 43_726, 8, 26, 118, bpm), EndSummary.parse(summary.hexToBytes()))
        }
        // 4 intervals of 240 s, 323 kcal, 259 W, 241 m in the rests, 1192 kcal/h
        val end = "fc353005" + "00" + "f000" + "04" + "4301" + "0301" + "f10000" + "0000" + "a804" + "00" + "00"
        assertEquals(EndExtra(202612310548, 323, 259, 241), EndExtra.parse(end.hexToBytes()))
    }

    @Test
    fun `reads a stroke`() {
        // 9.05 s, 40.5 m; 1.33 m long, 0.56 s drive, 1.14 s recovery, 9.38 m, 206.6 and 145.7 pounds, 644.3 J, stroke 5
        val data = "890300" + "950100" + "85" + "38" + "7200" + "aa03" + "1208" + "b105" + "2b19" + "0500"
        assertEquals(StrokeData(5, 133, 560, 1140, 938, 2066, 1457, 6443), StrokeData.parse(data.hexToBytes()))
        val power = "890300" + "5401" + "be05" + "0500" + "000000000000"
        assertEquals(StrokePower(5, 340), StrokePower.parse(power.hexToBytes()))
    }
}
