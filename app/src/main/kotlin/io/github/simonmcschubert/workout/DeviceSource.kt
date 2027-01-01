package io.github.simonmcschubert.workout

import io.github.simonmcschubert.workout.core.GeneralStatus
import io.github.simonmcschubert.workout.core.HeartRate
import io.github.simonmcschubert.workout.core.Kind
import io.github.simonmcschubert.workout.core.KnownDevice
import io.github.simonmcschubert.workout.core.Pm5Port
import io.github.simonmcschubert.workout.core.Signal
import kotlinx.coroutines.flow.StateFlow

data class Found(val kind: Kind, val address: String, val name: String)

sealed interface Link {
    /** The device this is about. */
    val address: String? get() = null

    data object Searching : Link
    data class Connecting(override val address: String) : Link
    data class Connected(override val address: String) : Link
    data class Lost(override val address: String) : Link
}

data class DevicesState(
    val bluetoothOn: Boolean = true,
    val links: Map<Kind, Link> = Kind.entries.associateWith { Link.Searching },
    /** Devices nearby, known and new ones, in the order in which they showed up. */
    val found: List<Found> = emptyList(),
    val general: GeneralStatus? = null,
    val heartRate: HeartRate? = null,
    val problem: String? = null,
) {
    fun connected(kind: Kind): Boolean = links[kind] is Link.Connected

    /** Whether the PM5 is there or remembered, so that a workout waits for it. */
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

    /** Devices report many times a second. Each keeps its place, so that the list on the screen does not jump. */
    fun with(device: Found): DevicesState = copy(
        found = if (found.any { it.address == device.address }) found.map { if (it.address == device.address) device else it } else found + device,
    )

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

    /** Searches for a minute and keeps what it finds connected until [stop]. Called again, it searches again. */
    fun start()

    fun stop()

    /**
     * Searches without an end, even when everything is connected, because the rower may
     * want another device. Every call with true needs one with false.
     */
    fun look(on: Boolean)

    /** Whether a workout needs the devices as they are. Otherwise the favorite takes over when a search finds it. */
    fun hold(on: Boolean)

    /** Connects to this device instead of the present one of its kind, and remembers it. */
    fun choose(found: Found)

    /** Drops this device. From now on it waits for a tap again. */
    fun forget(device: KnownDevice)
}
