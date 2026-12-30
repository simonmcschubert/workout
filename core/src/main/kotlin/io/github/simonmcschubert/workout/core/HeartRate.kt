package io.github.simonmcschubert.workout.core

/** The standard Bluetooth heart rate service, used by most chest straps. */
data class HeartRate(
    val bpm: Int,
    /** Whether the strap touches skin; null when it does not report this. */
    val contact: Boolean?,
) {
    companion object {
        const val SERVICE = "0000180d-0000-1000-8000-00805f9b34fb"
        const val MEASUREMENT = "00002a37-0000-1000-8000-00805f9b34fb"

        fun parse(b: ByteArray): HeartRate? {
            if (b.size < 2) return null
            val flags = b.u8(0)
            val wide = flags and 0x01 != 0
            if (wide && b.size < 3) return null
            return HeartRate(
                bpm = if (wide) b.u16(1) else b.u8(1),
                contact = if (flags and 0x04 != 0) flags and 0x02 != 0 else null,
            )
        }
    }
}
