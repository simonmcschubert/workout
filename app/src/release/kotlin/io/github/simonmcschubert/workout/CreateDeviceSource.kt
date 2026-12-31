package io.github.simonmcschubert.workout

import android.content.Context
import io.github.simonmcschubert.workout.core.Signal

fun createDeviceSource(context: Context, recorder: Recorder, remembered: Remembered, onSignal: (Signal) -> Unit): DeviceSource =
    BluetoothDevices(context, recorder, remembered, onSignal)
