package io.github.simonmcschubert.workout.core

import kotlin.math.roundToInt
import kotlin.math.sin

/** A steady rower for the emulator and tests. Sends the bytes a real PM5 would send. */
class FakeRower(private val paceMs: Int = 130_000, private val strokeRate: Int = 22, private val heartRate: Int = 128) {
    /** The packets due at [atMs]; a PM5 sends its status every 500 ms by default. */
    fun packets(atMs: Long): Map<Int, ByteArray> {
        val time = (atMs / 10).toInt()
        val distanceDm = (atMs * 5000 / paceMs).toInt()
        val general = ByteArray(19)
        general.put(0, time, 3)
        general.put(3, distanceDm, 3)
        general.put(7, 255, 1)
        general.put(8, 1, 1)
        general.put(9, 1, 1)
        general.put(18, 120, 1)
        val additional = ByteArray(17)
        additional.put(0, time, 3)
        additional.put(3, (500_000_000L / paceMs).toInt(), 2)
        additional.put(5, strokeRate, 1)
        additional.put(6, heartRate, 1)
        additional.put(7, paceMs / 10, 2)
        additional.put(9, paceMs / 10, 2)
        return mapOf(Pm5.GENERAL_STATUS to general, Pm5.ADDITIONAL_STATUS to additional)
    }
}

/** A strap that reports skin contact and a slowly changing heart rate. */
class FakeStrap(private val bpm: Int = 128) {
    fun packet(atMs: Long): ByteArray = byteArrayOf(0x06, (bpm + 3 * sin(atMs / 8000.0)).roundToInt().toByte())
}

private fun ByteArray.put(at: Int, value: Int, bytes: Int) {
    for (i in 0 until bytes) this[at + i] = (value shr (8 * i)).toByte()
}
