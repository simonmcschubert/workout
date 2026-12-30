package io.github.simonmcschubert.workout

import android.app.Application

/** Holds what the screen and the recording service share. */
class WorkoutApp : Application() {
    val recorder by lazy { Recorder(this) }
    val devices: DeviceSource by lazy { createDeviceSource(this, recorder) }

    /** The devices stay connected while the screen is visible or a recording runs. */
    var screenVisible = false
}
