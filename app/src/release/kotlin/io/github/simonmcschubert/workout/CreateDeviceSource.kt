package io.github.simonmcschubert.workout

import android.content.Context

fun createDeviceSource(context: Context, recorder: Recorder): DeviceSource = BluetoothDevices(context, recorder)
