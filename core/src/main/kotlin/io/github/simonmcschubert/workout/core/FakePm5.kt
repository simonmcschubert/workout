package io.github.simonmcschubert.workout.core

import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A PM5 with a steady rower for the emulator and tests. It understands the
 * frames of [Csafe] and sends the bytes a real PM5 would send. How a real one
 * counts across intervals is not documented, hence [restarts].
 */
class FakePm5(
    private val paceMs: Int = 120_000,
    private val restPaceMs: Int? = 240_000,
    /** How long the rower waits once a workout is set. */
    private val waitMs: Long = 3000,
    /** Whether time and distance start again with each interval. */
    private val restarts: Boolean = true,
    private val refuses: Boolean = false,
) {
    private var type = 0
    private var phases = listOf<Phase>()
    private var index = -1
    private var state = 0
    private var waited = 0L
    private var phaseMs = 0L
    private var phaseM = 0.0
    private var workMs = 0L
    private val roundM = mutableListOf<Double>()
    private var restM = 0.0

    /** What the PM5 would show as the result. */
    val meters: Double get() = roundM.sum()
    val roundMeters: List<Double> get() = roundM
    val rowing: Boolean get() = index >= 0 && state !in 10..12

    // What the frames set until the screen is prepared.
    private var newType = 0
    private val works = sortedMapOf<Int, Long>()
    private val rests = sortedMapOf<Int, Long>()
    private var interval = 0

    /** Takes a frame, returns the answer and packets that follow at once. */
    fun receive(frame: ByteArray): Pair<ByteArray, List<Pair<Int, ByteArray>>> {
        val contents = Csafe.unwrap(frame)
        if (refuses || contents == null || contents.u8(0) != 0x76 || contents.u8(1) != contents.size - 2) {
            return Csafe.wrap(byteArrayOf(0x11)) to emptyList()
        }
        var packets = emptyList<Pair<Int, ByteArray>>()
        var i = 2
        while (i < contents.size) {
            val data = contents.copyOfRange(i + 2, i + 2 + contents.u8(i + 1))
            when (contents.u8(i)) {
                0x01 -> {
                    newType = data.u8(0)
                    works.clear()
                    rests.clear()
                }
                0x18 -> interval = data.u8(0)
                0x03 -> works[interval] = data.drop(1).fold(0L) { sum, b -> (sum shl 8) or (b.toLong() and 0xFF) } * 10
                0x04 -> rests[interval] = ((data.u8(0) shl 8) or data.u8(1)) * 1000L
                0x13 -> packets = if (data.u8(1) == 2) end(11) else emptyList<Pair<Int, ByteArray>>().also { prepare() }
            }
            i += 2 + data.size
        }
        return Csafe.wrap(byteArrayOf(0x01, 0x76, 0x00)) to packets
    }

    private fun prepare() {
        type = newType
        interval = 0
        phases = if (type == Pm5.JUST_ROW) {
            listOf(Phase(true, 1, null))
        } else {
            works.flatMap { (i, ms) ->
                val rest = rests[i] ?: 0
                listOf(Phase(true, i + 1, ms)) + if (rest > 0) listOf(Phase(false, i + 1, rest)) else emptyList()
            }
        }
        index = -1
        state = 0
        waited = 0
        phaseMs = 0
        phaseM = 0.0
        workMs = 0
        restM = 0.0
        roundM.clear()
    }

    /** Lets time pass and returns the packets due after it. */
    fun advance(ms: Long): List<Pair<Int, ByteArray>> {
        val packets = mutableListOf<Pair<Int, ByteArray>>()
        var left = ms
        while (left > 0) {
            if (phases.isEmpty() || state in 10..12) break
            if (index < 0) {
                val step = minOf(left, waitMs - waited)
                waited += step
                left -= step
                if (waited >= waitMs) enter(0)
                continue
            }
            val phase = phases[index]
            val step = minOf(left, (phase.ms ?: Long.MAX_VALUE) - phaseMs)
            row(phase, step)
            left -= step
            if (phaseMs == phase.ms) {
                if (!phase.work || phases.getOrNull(index + 1)?.work != false) packets += result(phase.round)
                if (index == phases.lastIndex) packets += end(10) else enter(index + 1)
            }
        }
        return packets + status()
    }

    private fun row(phase: Phase, ms: Long) {
        phaseMs += ms
        val pace = if (phase.work) paceMs else restPaceMs
        val meters = if (pace == null) 0.0 else ms * 500.0 / pace
        phaseM += meters
        if (phase.work) {
            roundM[roundM.lastIndex] += meters
            workMs += ms
        } else {
            restM += meters
        }
    }

    private fun enter(next: Int) {
        index = next
        phaseMs = 0
        phaseM = 0.0
        val phase = phases[next]
        if (phase.work) roundM += 0.0
        state = if (!phase.work) 3 else if (type == Pm5.VARIABLE_INTERVAL) 4 else 1
    }

    private fun end(newState: Int): List<Pair<Int, ByteArray>> {
        if (!rowing) return emptyList()
        val cut = if (newState == 11 && phases.size > 1) listOf(result(phases[index].round)) else emptyList()
        state = newState
        val summary = ByteArray(20)
        summary.put(4, (workMs / 10).toInt(), 3)
        summary.put(7, whole(meters * 10), 3)
        summary.put(17, type, 1)
        return cut + (Pm5.SUMMARY to summary)
    }

    private fun result(round: Int): Pair<Int, ByteArray> {
        val packet = ByteArray(18)
        packet.put(9, whole(roundM[round - 1]), 3)
        packet.put(17, round, 1)
        return Pm5.INTERVAL to packet
    }

    /** Cuts off like the PM5, but not because a sum of fractions ended at 999.9999. */
    private fun whole(value: Double): Int = (value + 1e-6).toInt()

    fun status(): List<Pair<Int, ByteArray>> {
        val phase = phases.getOrNull(index)
        val before = if (phase == null || restarts) 0.0 else meters - if (phase.work) phaseM else 0.0
        val time = if (phase == null) 0 else if (restarts) phaseMs else workMs
        val general = ByteArray(19)
        general.put(0, (time / 10).toInt(), 3)
        general.put(3, ((before + if (phase?.work == false && !restarts) 0.0 else phaseM) * 10).toInt(), 3)
        general.put(6, type, 1)
        general.put(8, state, 1)
        general.put(9, if (rowing) 1 else 0, 1)
        general.put(18, 120, 1)
        val pace = if (!rowing) 0 else if (phase!!.work) paceMs else restPaceMs ?: 0
        val additional = ByteArray(17)
        additional.put(0, (time / 10).toInt(), 3)
        additional.put(5, if (pace == 0) 0 else if (phase!!.work) 26 else 16, 1)
        additional.put(6, 255, 1)
        additional.put(7, pace / 10, 2)
        if (phase?.work == false) additional.put(13, ((phase.ms!! - phaseMs) / 10).toInt(), 3)
        return listOf(Pm5.GENERAL_STATUS to general, Pm5.ADDITIONAL_STATUS to additional)
    }
}

/** A strap that reports skin contact and a slowly changing heart rate. */
class FakeStrap(private val bpm: Int = 128) {
    fun packet(atMs: Long): ByteArray = byteArrayOf(0x06, (bpm + 25 * sin(atMs / 30_000.0)).roundToInt().toByte())
}

private fun ByteArray.put(at: Int, value: Int, bytes: Int) {
    for (i in 0 until bytes) this[at + i] = (value shr (8 * i)).toByte()
}
