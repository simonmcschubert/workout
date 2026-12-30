package io.github.simonmcschubert.workout

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.simonmcschubert.workout.core.AdditionalStatus
import io.github.simonmcschubert.workout.core.FakeRower
import io.github.simonmcschubert.workout.core.FakeStrap
import io.github.simonmcschubert.workout.core.GeneralStatus
import io.github.simonmcschubert.workout.core.HeartRate
import io.github.simonmcschubert.workout.core.Pm5
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** The emulator has no rower nearby, so it gets a fake one. */
fun createDeviceSource(context: Context, recorder: Recorder): DeviceSource =
    if (Build.HARDWARE == "ranchu") FakeDevices(recorder) else BluetoothDevices(context, recorder)

private class FakeDevices(private val recorder: Recorder) : DeviceSource {
    private val handler = Handler(Looper.getMainLooper())
    private val rower = FakeRower()
    private val strap = FakeStrap()
    private val names = mapOf(Kind.PM5 to "PM5 430000000 Row", Kind.STRAP to "Fake strap")
    private var startedAt = 0L
    private var running = false

    override val state = MutableStateFlow(DevicesState())

    override fun start() {
        if (running) return
        running = true
        startedAt = SystemClock.elapsedRealtime()
        // The strap is remembered, the rower waits for a tap.
        connect(Kind.STRAP)
        if (state.value.links[Kind.PM5] == Link.Searching) forget(Kind.PM5)
        handler.post(::tick)
    }

    override fun stop() {
        running = false
        handler.removeCallbacksAndMessages(null)
    }

    override fun choose(found: Found) = connect(found.kind)

    override fun forget(kind: Kind) = state.update {
        val found = listOf(Found(kind, "00:00:00:00:00:0${kind.ordinal}", names.getValue(kind)))
        it.copy(links = it.links + (kind to Link.Searching), found = found)
    }

    private fun connect(kind: Kind) {
        recorder.note(kind.name.lowercase(), "connected")
        state.update {
            it.copy(
                links = it.links + (kind to Link.Connected(names.getValue(kind))),
                found = it.found.filter { f -> f.kind != kind },
            )
        }
    }

    private fun tick() {
        val at = SystemClock.elapsedRealtime() - startedAt
        if (state.value.links[Kind.PM5] is Link.Connected) {
            val packets = rower.packets(at)
            packets.forEach { (id, bytes) -> recorder.packet("pm5", "%04x".format(id), bytes) }
            state.update {
                it.copy(
                    general = GeneralStatus.parse(packets.getValue(Pm5.GENERAL_STATUS)),
                    additional = AdditionalStatus.parse(packets.getValue(Pm5.ADDITIONAL_STATUS)),
                )
            }
        }
        val beat = strap.packet(at)
        recorder.packet("strap", "2a37", beat)
        state.update { it.copy(heartRate = HeartRate.parse(beat)) }
        handler.postDelayed(::tick, 500)
    }
}
