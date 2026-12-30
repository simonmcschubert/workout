package io.github.simonmcschubert.workout.core

/**
 * Bluetooth ids and byte layouts of the Concept2 PM5, from Concept2's "PM CSAFE
 * Communication Definition", revision 0.31. Numbers are little-endian.
 */
object Pm5 {
    const val DISCOVERY_SERVICE = 0x0000
    const val DEVICE_INFO_SERVICE = 0x0010
    const val ROWING_SERVICE = 0x0030

    const val GENERAL_STATUS = 0x0031
    const val ADDITIONAL_STATUS = 0x0032
    const val INTERVAL = 0x0037
    const val SUMMARY = 0x0039
    const val FORCE_CURVE = 0x003D
    const val MULTIPLEXED = 0x0080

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
    companion object {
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

internal fun ByteArray.u8(at: Int): Int = this[at].toInt() and 0xFF
internal fun ByteArray.u16(at: Int): Int = u8(at) or (u8(at + 1) shl 8)
internal fun ByteArray.u24(at: Int): Int = u16(at) or (u8(at + 2) shl 16)
