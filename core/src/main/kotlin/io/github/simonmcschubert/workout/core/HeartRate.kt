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

        /** "Polar H10" for "Polar H10 1A2B3C4D": without the serial number that many straps have in their name. Empty if nothing else is left. */
        fun nameWithoutSerial(name: String): String = name.trim().replace(ADDRESS, "").replace(SERIAL, "").trim()

        private val ADDRESS = Regex("([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}")

        private val SERIAL = Regex("(^|[ :_-]+)([0-9A-Fa-f]{8}|[0-9A-F]{4,}|(?=[A-Fa-f]*[0-9])[0-9A-Fa-f]{4,})$")
    }
}
