package io.github.simonmcschubert.workout

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.simonmcschubert.workout.core.AppJson
import io.github.simonmcschubert.workout.core.Kind
import io.github.simonmcschubert.workout.core.KnownDevices
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The devices that were connected before, kept on the phone. The screens and the Bluetooth thread both change them. */
class Remembered(context: Context) {
    private val preferences = context.getSharedPreferences("devices", Context.MODE_PRIVATE)
    private val _devices = MutableStateFlow(
        preferences.getString(KNOWN, null)?.let { AppJson.decodeFromString<KnownDevices>(it) } ?: fromOldVersion(preferences),
    )
    val devices: StateFlow<KnownDevices> = _devices

    @Synchronized
    fun change(change: (KnownDevices) -> KnownDevices) {
        val new = change(_devices.value)
        if (new == _devices.value) return
        _devices.value = new
        preferences.edit { putString(KNOWN, AppJson.encodeToString(new)) }
    }

    private companion object {
        const val KNOWN = "known"

        /** Up to 0.3.0-beta.5 the app remembered one device of each kind. */
        fun fromOldVersion(preferences: SharedPreferences) = Kind.entries.fold(KnownDevices()) { devices, kind ->
            val address = preferences.getString("$kind.address", null) ?: return@fold devices
            devices.with(kind, address, preferences.getString("$kind.name", null))
        }
    }
}
