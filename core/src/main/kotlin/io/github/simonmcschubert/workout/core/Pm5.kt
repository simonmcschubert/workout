package io.github.simonmcschubert.workout.core

/**
 * Bluetooth ids and byte layouts of the Concept2 PM5, from Concept2's "PM CSAFE
 * Communication Definition", revision 0.31. Numbers are little-endian.
 */
object Pm5 {
    const val DISCOVERY_SERVICE = 0x0000
    const val DEVICE_INFO_SERVICE = 0x0010
    const val CONTROL_SERVICE = 0x0020
    const val ROWING_SERVICE = 0x0030

    /** Commands go to this one, up to 20 bytes at a time; answers come from the other. */
    const val COMMAND = 0x0021
    const val ANSWER = 0x0022

    const val GENERAL_STATUS = 0x0031
    const val ADDITIONAL_STATUS = 0x0032
    const val STATUS_RATE = 0x0034
    const val STROKE = 0x0035
    const val STROKE_POWER = 0x0036
    const val INTERVAL = 0x0037
    const val INTERVAL_MORE = 0x0038
    const val SUMMARY = 0x0039
    const val SUMMARY_MORE = 0x003A
    const val MULTIPLEXED = 0x0080

    /** Status every 250 ms instead of 500 ms, so rounds change on time. */
    val FASTER_STATUS = byteArrayOf(2)

    const val JUST_ROW = 1
    const val FIXED_TIME = 5
    const val VARIABLE_INTERVAL = 8

    fun uuid(id: Int): String = "ce06%04x-43e5-11e4-916c-0800200c9a66".format(id)

    /** The short id, or null for a characteristic that is not Concept2's. */
    fun shortId(uuid: String): Int? {
        val text = uuid.lowercase()
        if (!text.startsWith("ce06") || !text.endsWith("-43e5-11e4-916c-0800200c9a66")) return null
        return text.substring(4, 8).toIntOrNull(16)
    }

    /** Some firmware does not advertise the discovery service, so the name counts too. */
    fun isMonitor(name: String?, services: List<String>): Boolean =
        name.orEmpty().startsWith("PM5") ||
            services.any { shortId(it) == DISCOVERY_SERVICE || shortId(it) == DEVICE_INFO_SERVICE }
}

/** Characteristic 0x0031. */
data class GeneralStatus(
    val elapsedMs: Long,
    val distanceDm: Int,
    val workoutType: Int,
    val intervalType: Int,
    val workoutState: Int,
    val rowingState: Int,
    val totalWorkDistance: Int,
    val dragFactor: Int,
) {
    val waiting: Boolean get() = workoutState == 0
    val working: Boolean get() = workoutState in WORK
    val resting: Boolean get() = workoutState in REST
    val ended: Boolean get() = workoutState in END

    companion object {
        private val WORK = setOf(1, 4, 5)

        /** States 8 and 9 lead from work to rest. 6 and 7, back to work, count as neither. */
        private val REST = setOf(3, 8, 9)
        private val END = 10..12

        fun parse(b: ByteArray): GeneralStatus? {
            if (b.size < 19) return null
            return GeneralStatus(
                elapsedMs = b.u24(0) * 10L,
                distanceDm = b.u24(3),
                workoutType = b.u8(6),
                intervalType = b.u8(7),
                workoutState = b.u8(8),
                rowingState = b.u8(9),
                totalWorkDistance = b.u24(11),
                dragFactor = b.u8(18),
            )
        }
    }
}

/** Characteristic 0x0032. Paces are for 500 m; zero means the PM5 has none yet. */
data class AdditionalStatus(
    val elapsedMs: Long,
    /** Millimeters per second. */
    val speed: Int,
    val strokeRate: Int,
    val heartRate: Int?,
    val paceMs: Long,
    val averagePaceMs: Long,
    val restDistance: Int,
    val restTimeMs: Long,
) {
    companion object {
        fun parse(b: ByteArray): AdditionalStatus? {
            if (b.size < 16) return null
            return AdditionalStatus(
                elapsedMs = b.u24(0) * 10L,
                speed = b.u16(3),
                strokeRate = b.u8(5),
                heartRate = b.u8(6).takeIf { it in 1..254 },
                paceMs = b.u16(7) * 10L,
                averagePaceMs = b.u16(9) * 10L,
                restDistance = b.u16(11),
                restTimeMs = b.u24(13) * 10L,
            )
        }
    }
}

/**
 * Characteristic 0x0035. It comes twice per stroke: after the drive, still with the
 * recovery of the stroke before, and after the recovery.
 */
data class StrokeData(
    /** Starts again with each interval. */
    val number: Int,
    val lengthCm: Int,
    val driveMs: Int,
    val recoveryMs: Int,
    val distanceCm: Int,
    /** Forces in tenths of a pound, as the PM5 sends them. */
    val peakForce: Int,
    val averageForce: Int,
    /** Tenths of a joule. */
    val work: Int,
) {
    companion object {
        fun parse(b: ByteArray): StrokeData? {
            if (b.size < 20) return null
            return StrokeData(
                number = b.u16(18),
                lengthCm = b.u8(6),
                driveMs = b.u8(7) * 10,
                recoveryMs = b.u16(8) * 10,
                distanceCm = b.u16(10),
                peakForce = b.u16(12),
                averageForce = b.u16(14),
                work = b.u16(16),
            )
        }
    }
}

/** Characteristic 0x0036. */
data class StrokePower(val number: Int, val watts: Int) {
    companion object {
        fun parse(b: ByteArray): StrokePower? = if (b.size < 9) null else StrokePower(number = b.u16(7), watts = b.u16(3))
    }
}

/** Characteristic 0x0037, sent for each interval, or every few minutes of a single one. */
data class IntervalResult(val meters: Int, val number: Int, val ms: Long, val restMeters: Int) {
    companion object {
        fun parse(b: ByteArray): IntervalResult? =
            if (b.size < 18) null else IntervalResult(meters = b.u24(9), number = b.u8(17), ms = b.u24(6) * 100L, restMeters = b.u16(14))
    }
}

/** Characteristic 0x0038, the second half of [IntervalResult]. */
data class IntervalExtra(val number: Int, val strokeRate: Int, val kcal: Int, val watts: Int, val dragFactor: Int) {
    companion object {
        fun parse(b: ByteArray): IntervalExtra? = if (b.size < 18) {
            null
        } else {
            IntervalExtra(number = b.u8(17), strokeRate = b.u8(3), kcal = b.u16(8), watts = b.u16(14), dragFactor = b.u8(16))
        }
    }
}

/**
 * Characteristic 0x0039, sent when the workout has ended, and again a minute later
 * with the heart rate of that moment. [logged] is when it ended by the PM5's own
 * clock, as the number yyyyMMddHHmm. It tells one workout from the one before.
 */
data class EndSummary(
    val logged: Long, val distanceDm: Int, val workoutType: Int, val strokeRate: Int, val dragFactor: Int, val recoveryBpm: Int?,
) {
    companion object {
        fun parse(b: ByteArray): EndSummary? {
            if (b.size < 18) return null
            return EndSummary(
                logged = b.logTime(),
                distanceDm = b.u24(7),
                workoutType = b.u8(17),
                strokeRate = b.u8(10),
                dragFactor = b.u8(15),
                recoveryBpm = b.u8(16).takeIf { it in 1..254 },
            )
        }
    }
}

/** Characteristic 0x003a, the second half of [EndSummary]. */
data class EndExtra(val logged: Long, val kcal: Int, val watts: Int, val restMeters: Int) {
    companion object {
        fun parse(b: ByteArray): EndExtra? =
            if (b.size < 15) null else EndExtra(logged = b.logTime(), kcal = b.u16(8), watts = b.u16(10), restMeters = b.u24(12))
    }
}

/** Month, day and year share the first two bytes, then come minute and hour. */
private fun ByteArray.logTime(): Long {
    val date = u16(0)
    return listOf(date and 15, date shr 4 and 31, u8(3), u8(2)).fold(2000L + (date shr 9)) { time, part -> time * 100 + part }
}

internal fun ByteArray.u8(at: Int): Int = this[at].toInt() and 0xFF
internal fun ByteArray.u16(at: Int): Int = u8(at) or (u8(at + 1) shl 8)
internal fun ByteArray.u24(at: Int): Int = u16(at) or (u8(at + 2) shl 16)
