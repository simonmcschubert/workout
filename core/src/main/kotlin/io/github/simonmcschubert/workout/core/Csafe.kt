package io.github.simonmcschubert.workout.core

/**
 * The commands that set a workout on the PM5, in the CSAFE frames of Concept2's
 * "PM CSAFE Communication Definition". Numbers inside are big-endian, unlike in
 * the status packets.
 */
object Csafe {
    private const val START = 0xF1
    private const val STOP = 0xF2
    private const val STUFF = 0xF3

    /** Concept2's own commands travel inside this one. */
    private const val PM_CONFIG = 0x76

    private const val SET_WORKOUT_TYPE = 0x01
    private const val SET_WORKOUT_DURATION = 0x03
    private const val SET_REST_DURATION = 0x04
    private const val SET_SPLIT_DURATION = 0x05
    private const val SET_SCREEN_STATE = 0x13
    private const val CONFIGURE_WORKOUT = 0x14
    private const val SET_INTERVAL_TYPE = 0x17
    private const val SET_INTERVAL_COUNT = 0x18

    /** A frame may have 120 bytes. Four rounds take 87 at most, so stuffed bytes fit too. */
    private const val ROUNDS_PER_FRAME = 4

    /** Ends the workout on the PM5, which then shows and stores the result. */
    val TERMINATE: ByteArray = frame(command(SET_SCREEN_STATE, 1, 2))

    private val PREPARE = command(SET_SCREEN_STATE, 1, 1)
    private val CONFIGURE = command(CONFIGURE_WORKOUT, 1)

    /** The workout type the PM5 reports once it has taken the plan. */
    fun workoutType(plan: Plan): Int = when {
        plan.workS == null -> Pm5.JUST_ROW
        plan.rounds == 1 -> Pm5.FIXED_TIME
        else -> Pm5.VARIABLE_INTERVAL
    }

    /** The frames that set the plan, in order. The PM5 then waits for the first stroke. */
    fun program(plan: Plan): List<ByteArray> {
        val type = command(SET_WORKOUT_TYPE, workoutType(plan))
        val work = plan.workS ?: return listOf(frame(type + PREPARE))
        if (plan.rounds == 1) {
            // Five splits, as the PM5 does by itself; a split has at least 20 seconds.
            val split = if (work >= 100) work / 5 else work
            return listOf(
                frame(type + time(SET_WORKOUT_DURATION, work) + time(SET_SPLIT_DURATION, split) + CONFIGURE + PREPARE),
            )
        }
        // Variable intervals, because fixed ones go on until someone stops them.
        val rounds = (0 until plan.rounds).map { i ->
            val rest = if (i == plan.rounds - 1) 0 else plan.restS
            command(SET_INTERVAL_COUNT, i) + (if (i == 0) type else byteArrayOf()) +
                command(SET_INTERVAL_TYPE, 0) + time(SET_WORKOUT_DURATION, work) +
                command(SET_REST_DURATION, rest shr 8, rest and 0xFF) + CONFIGURE
        }
        val groups = rounds.chunked(ROUNDS_PER_FRAME).map { it.reduce(ByteArray::plus) }
        return groups.dropLast(1).map(::frame) + frame(groups.last() + PREPARE)
    }

    private fun command(id: Int, vararg data: Int): ByteArray = bytes(id, data.size, *data)

    /** Identifier 0 stands for time, in hundredths of a second. */
    private fun time(id: Int, seconds: Int): ByteArray {
        val value = seconds * 100
        return command(id, 0, value ushr 24, value shr 16 and 0xFF, value shr 8 and 0xFF, value and 0xFF)
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    private fun frame(commands: ByteArray): ByteArray = wrap(bytes(PM_CONFIG, commands.size) + commands)

    /** Adds checksum, start and stop. Bytes that look like a flag are replaced by two. */
    internal fun wrap(contents: ByteArray): ByteArray {
        val checked = contents + contents.fold(0) { sum, b -> sum xor b.toInt() }.toByte()
        val stuffed = checked.flatMap { b ->
            val value = b.toInt() and 0xFF
            if (value in 0xF0..0xF3) listOf(STUFF, value - 0xF0) else listOf(value)
        }
        return bytes(START, *stuffed.toIntArray(), STOP)
    }

    /** The contents of a frame, or null when it is damaged. */
    internal fun unwrap(frame: ByteArray): ByteArray? {
        if (frame.size < 4 || frame.u8(0) != START || frame.u8(frame.size - 1) != STOP) return null
        val out = mutableListOf<Byte>()
        var i = 1
        while (i < frame.size - 1) {
            val value = frame.u8(i++)
            if (value != STUFF) out += value.toByte() else out += (0xF0 + frame.u8(i++)).toByte()
        }
        if (out.fold(0) { sum, b -> sum xor b.toInt() } and 0xFF != 0) return null
        return out.dropLast(1).toByteArray()
    }

    enum class Reply { OK, REFUSED }

    /** Collects an answer that arrives in pieces of up to 20 bytes. */
    class Replies {
        private var buffer = byteArrayOf()

        /** The PM5's answer once it is complete. */
        fun add(piece: ByteArray): Reply? {
            if (piece.isEmpty()) return null
            buffer = if (piece.u8(0) == START) piece else buffer + piece
            if (buffer.last() != STOP.toByte()) return null
            val contents = unwrap(buffer)
            buffer = byteArrayOf()
            // Bits 4 and 5 of the status say whether the frame before was taken.
            return contents?.let { if (it.u8(0) and 0x30 == 0) Reply.OK else Reply.REFUSED }
        }
    }
}
