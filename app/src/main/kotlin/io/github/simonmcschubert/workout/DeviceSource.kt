package io.github.simonmcschubert.workout

import io.github.simonmcschubert.workout.core.AdditionalStatus
import io.github.simonmcschubert.workout.core.GeneralStatus
import io.github.simonmcschubert.workout.core.HeartRate
import kotlinx.coroutines.flow.StateFlow

enum class Kind(val label: String) { PM5("PM5"), STRAP("Chest strap") }

data class Found(val kind: Kind, val address: String, val name: String)

sealed interface Link {
    data object Searching : Link
    data class Connecting(val name: String) : Link
    data class Connected(val name: String) : Link
    data class Lost(val name: String) : Link
}

data class DevicesState(
    val bluetoothOn: Boolean = true,
    val links: Map<Kind, Link> = Kind.entries.associateWith { Link.Searching },
    /** Devices nearby that wait for a tap, because they are not remembered. */
    val found: List<Found> = emptyList(),
    val general: GeneralStatus? = null,
    val additional: AdditionalStatus? = null,
    val heartRate: HeartRate? = null,
    val problem: String? = null,
)

/** The rower and the strap: real ones, or fakes in a debug build on the emulator. */
interface DeviceSource {
    val state: StateFlow<DevicesState>

    /** Searches and connects until [stop]. Safe to call again. */
    fun start()

    fun stop()

    /** Connects to this device and remembers it. */
    fun choose(found: Found)

    /** Drops this device and shows all others nearby. */
    fun forget(kind: Kind)
}
