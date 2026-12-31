package io.github.simonmcschubert.workout.core

import kotlinx.serialization.Serializable

enum class Kind(val label: String) { PM5("PM5"), STRAP("Heart rate strap") }

/**
 * A device that was connected before. [name] is what it calls itself, [label]
 * what the rower calls it. [usedAt] is when it last connected, in ms since 1970.
 */
@Serializable
data class KnownDevice(
    val kind: Kind,
    val address: String,
    val name: String,
    val label: String = "",
    val favorite: Boolean = false,
    val usedAt: Long = 0,
) {
    val title: String get() = label.ifEmpty { name }

    /** A PM5 may change its address, but its name holds its serial number. */
    fun matches(kind: Kind, address: String, name: String?): Boolean =
        kind == this.kind && (address == this.address || kind == Kind.PM5 && name == this.name)
}

/**
 * The known devices in the order in which they were first connected. It never
 * changes, so that a list on the screen stays as it is.
 */
@Serializable
data class KnownDevices(val all: List<KnownDevice> = emptyList()) {
    fun of(kind: Kind): List<KnownDevice> = all.filter { it.kind == kind }

    fun find(kind: Kind, address: String, name: String?): KnownDevice? =
        all.find { it.kind == kind && it.address == address } ?: all.find { it.matches(kind, address, name) }

    /** Adds a device, or updates what it calls itself. [name] is null when it has not said so yet. */
    fun with(kind: Kind, address: String, name: String?): KnownDevices {
        val known = find(kind, address, name) ?: return KnownDevices(all + KnownDevice(kind, address, name ?: address))
        return change(known) { it.copy(address = address, name = name ?: it.name) }
    }

    fun used(kind: Kind, address: String, at: Long): KnownDevices =
        KnownDevices(all.map { if (it.kind == kind && it.address == address) it.copy(usedAt = at) else it })

    /** An empty [label] brings back the device's own name. */
    fun rename(device: KnownDevice, label: String): KnownDevices =
        change(device) { it.copy(label = label.trim().takeIf { new -> new != it.name }.orEmpty()) }

    /** There is one favorite of each kind at most. */
    fun favor(device: KnownDevice, favorite: Boolean): KnownDevices = KnownDevices(
        all.map {
            when {
                it.isSame(device) -> it.copy(favorite = favorite)
                favorite && it.kind == device.kind -> it.copy(favorite = false)
                else -> it
            }
        },
    )

    fun without(device: KnownDevice): KnownDevices = KnownDevices(all.filterNot { it.isSame(device) })

    /**
     * The favorite, if it should take the place of the device connected at [address].
     * Not while a workout needs that one ([busy]), and not when the rower chose it [byHand].
     */
    fun successor(kind: Kind, address: String, byHand: Boolean, busy: Boolean): KnownDevice? =
        if (byHand || busy) null else of(kind).find { it.favorite && it.address != address }

    private fun change(device: KnownDevice, change: (KnownDevice) -> KnownDevice) =
        KnownDevices(all.map { if (it.isSame(device)) change(it) else it })

    /** The device may have connected since [other] was read. */
    private fun KnownDevice.isSame(other: KnownDevice) = matches(other.kind, other.address, other.name)

    companion object {
        /** Which one to connect when there are several: the favorite, then the one used last. */
        fun first(devices: List<KnownDevice>): KnownDevice? = devices.maxWithOrNull(compareBy({ it.favorite }, { it.usedAt }))
    }
}
