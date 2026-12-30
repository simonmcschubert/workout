package io.github.simonmcschubert.workout

import android.app.Application
import android.content.pm.PackageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

/** The screen in front. A running workout covers all of them. */
sealed interface Screen {
    /** Only while a workout runs; it is never the one to return to. */
    data object Live : Screen
    data object Start : Screen
    data object History : Screen
    data object Settings : Screen
    data object Zones : Screen

    /** The first steps. [again] when they were opened from the settings. */
    data class Guide(val step: Int = 0, val again: Boolean = false) : Screen

    /** [id] is null for a new plan. */
    data class Edit(val id: String?) : Screen
    data class Summary(val startedAt: Long, val fromHistory: Boolean = false) : Screen
}

/** Holds what outlives the activity. */
class WorkoutApp : Application() {
    val scope = MainScope()
    val recorder by lazy { Recorder(this) }
    val store by lazy { Store(this) }
    val runner by lazy { Runner(this, scope) }
    val devices: DeviceSource by lazy { createDeviceSource(this, recorder, runner::receive) }

    var screen by mutableStateOf<Screen>(Screen.Start)

    /**
     * The devices stay connected while an activity is visible or a workout runs.
     * A number, because a new activity may start before the old one stops.
     */
    var visible = 0

    val mayUseBluetooth: Boolean
        get() = BluetoothDevices.PERMISSIONS.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    override fun onCreate() {
        super.onCreate()
        // Whoever has already allowed Bluetooth knows the app.
        if (!store.guided && !mayUseBluetooth) screen = Screen.Guide()
        scope.launch {
            store.recover()?.let { if (!runner.active) screen = Screen.Summary(it) }
        }
    }

    fun releaseDevices() {
        if (visible == 0 && !runner.active) devices.stop()
    }
}
