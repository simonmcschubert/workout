package io.github.simonmcschubert.workout

import io.github.simonmcschubert.workout.core.GeneralStatus
import io.github.simonmcschubert.workout.core.HeartRate
import io.github.simonmcschubert.workout.core.Pm5Port
import io.github.simonmcschubert.workout.core.Signal
import kotlinx.coroutines.flow.StateFlow

enum class Kind(val label: String) { PM5("PM5"), STRAP("Heart rate strap") }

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
    val heartRate: HeartRate? = null,
    val problem: String? = null,
) {
    fun connected(kind: Kind): Boolean = links[kind] is Link.Connected

    /** Whether the PM5 is there or was a moment ago, so that a workout waits for it. */
    val expectsPm5: Boolean get() = bluetoothOn && links[Kind.PM5] !is Link.Searching

    /** Old values must not look current once the connection is gone. */
    fun with(kind: Kind, link: Link): DevicesState {
        val gone = link !is Link.Connected
        return copy(
            links = links + (kind to link),
            general = if (kind == Kind.PM5 && gone) null else general,
            heartRate = if (kind == Kind.STRAP && gone) null else heartRate,
        )
    }

    fun with(signal: Signal): DevicesState = when (signal) {
        is Signal.General -> copy(general = signal.status)
        is Signal.Strap -> copy(heartRate = signal.rate)
        else -> this
    }
}

/** The rower and the strap: real ones, or fakes in a debug build on the emulator. */
interface DeviceSource : Pm5Port {
    val state: StateFlow<DevicesState>

    override val status: GeneralStatus? get() = state.value.general

    /** Searches and connects until [stop]. Safe to call again. */
    fun start()

    fun stop()

    /** Connects to this device and remembers it. */
    fun choose(found: Found)

    /** Drops this device and shows all others nearby. */
    fun forget(kind: Kind)
}
