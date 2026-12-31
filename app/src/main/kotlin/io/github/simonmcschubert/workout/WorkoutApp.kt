package io.github.simonmcschubert.workout

import android.app.Application
import android.content.pm.PackageManager
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.simonmcschubert.workout.core.Recording
import io.github.simonmcschubert.workout.core.Workout
import io.github.simonmcschubert.workout.core.replay
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    val health by lazy { HealthConnect(this, store) }
    val runner by lazy { Runner(this, scope) }
    val remembered by lazy { Remembered(this) }
    val devices: DeviceSource by lazy { createDeviceSource(this, recorder, remembered, runner::receive) }

    /** Done when older workouts have what [addTraces] adds. Before that they would go to Health Connect incomplete. */
    private lateinit var ready: Job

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
        ready = scope.launch {
            store.recover()?.let { if (!runner.active) screen = Screen.Summary(it) }
            addTraces()
        }
        syncHealth()
    }

    /** Reads the course of older workouts, and of one whose app was killed, from their raw data, and who measured their heart rate. */
    suspend fun addTraces() = withContext(Dispatchers.IO) {
        for (workout in store.withoutTrace()) {
            if (recorder.name(workout.startedAt) == null) continue
            try {
                val (found, trace) = replay(workout, Recording.parse(recorder.read(workout.startedAt).decodeToString()))
                store.enrich(found, trace)
            } catch (e: IOException) {
                Log.w("Workout", "raw data of ${workout.startedAt}", e)
            }
        }
        for (workout in store.withoutHeartFrom()) {
            if (recorder.name(workout.startedAt) == null) continue
            try {
                val from = replay(workout, Recording.parse(recorder.read(workout.startedAt).decodeToString())).second.heartFrom
                if (from != null) store.heartFrom(workout.startedAt, from)
            } catch (e: IOException) {
                Log.w("Workout", "raw data of ${workout.startedAt}", e)
            }
        }
        store.heartFromAdded = true
        recorder.pack()
    }

    fun syncHealth() {
        scope.launch(Dispatchers.Default) {
            ready.join()
            health.sync()
        }
    }

    /** Only this workout, also when it is already there. Returns whether Health Connect took it. */
    suspend fun syncHealth(startedAt: Long): Boolean = withContext(Dispatchers.Default) {
        ready.join()
        health.sync(startedAt)
    }

    /** Everywhere, also its raw data and what Health Connect got. */
    fun delete(workout: Workout) {
        scope.launch(Dispatchers.IO) {
            store.delete(workout)
            recorder.delete(workout.startedAt)
            syncHealth()
        }
    }

    fun releaseDevices() {
        if (runner.listening) return
        if (visible == 0) devices.stop() else devices.hold(false)
    }
}
