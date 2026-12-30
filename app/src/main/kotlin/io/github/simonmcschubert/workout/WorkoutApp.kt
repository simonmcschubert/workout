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
    data object Start : Screen
    data object History : Screen
    data object Settings : Screen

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

    /** The devices stay connected while the app is visible or a workout runs. */
    var visible = false

    val mayUseBluetooth: Boolean
        get() = BluetoothDevices.PERMISSIONS.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    override fun onCreate() {
        super.onCreate()
        scope.launch {
            store.recover()?.let { if (!runner.active) screen = Screen.Summary(it) }
        }
    }

    fun releaseDevices() {
        if (!visible && !runner.active) devices.stop()
    }
}
