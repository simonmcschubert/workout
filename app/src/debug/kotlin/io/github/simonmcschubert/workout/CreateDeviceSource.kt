package io.github.simonmcschubert.workout

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.simonmcschubert.workout.core.Csafe
import io.github.simonmcschubert.workout.core.FakePm5
import io.github.simonmcschubert.workout.core.FakeStrap
import io.github.simonmcschubert.workout.core.HeartRate
import io.github.simonmcschubert.workout.core.Signal
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** The emulator has no rower nearby, so it gets a fake one. */
fun createDeviceSource(context: Context, recorder: Recorder, onSignal: (Signal) -> Unit): DeviceSource =
    if (Build.HARDWARE == "ranchu") FakeDevices(context, recorder, onSignal) else BluetoothDevices(context, recorder, onSignal)

/**
 * `adb shell am broadcast -a workout.PM5` takes the fake PM5 out of reach or
 * brings it back, `-a workout.STRAP` the strap, and `-a workout.REFUSE` gives a
 * PM5 that takes no workout.
 */
private class FakeDevices(
    context: Context,
    private val recorder: Recorder,
    private val onSignal: (Signal) -> Unit,
) : DeviceSource {
    private val handler = Handler(Looper.getMainLooper())
    private var pm5 = FakePm5()
    private val strap = FakeStrap(145)
    private val names = mapOf(Kind.PM5 to "PM5 430000000 Row", Kind.STRAP to "Fake strap 0A1B2C3D")
    private var running = false

    override val state = MutableStateFlow(DevicesState())

    init {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val kind = Kind.entries.find { intent.action == "workout.${it.name}" }
                if (kind == null) pm5 = FakePm5(refuses = true) else toggle(kind)
            }
        }
        val filter = IntentFilter("workout.REFUSE")
        Kind.entries.forEach { filter.addAction("workout.${it.name}") }
        context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
    }

    override fun start() {
        if (running) return
        running = true
        // The strap is remembered, the rower waits for a tap.
        if (state.value.links[Kind.STRAP] == Link.Searching) show(Kind.STRAP, true)
        if (state.value.links[Kind.PM5] == Link.Searching) forget(Kind.PM5)
        handler.post(::tick)
    }

    override fun stop() {
        running = false
        handler.removeCallbacksAndMessages(null)
    }

    override fun choose(found: Found) {
        state.update { it.copy(found = it.found - found) }
        show(found.kind, true)
    }

    override fun forget(kind: Kind) {
        state.update { it.with(kind, Link.Searching).copy(found = listOf(Found(kind, "00:00:00:00:00:00", names.getValue(kind)))) }
    }

    private fun toggle(kind: Kind) = show(kind, !state.value.connected(kind))

    private fun show(kind: Kind, connected: Boolean) {
        val name = names.getValue(kind)
        recorder.note(kind.name.lowercase(), if (connected) "connected" else "disconnected")
        state.update { it.with(kind, if (connected) Link.Connected(name) else Link.Lost(name)) }
        if (kind == Kind.PM5) onSignal(Signal.Monitor(connected))
    }

    override suspend fun send(frame: ByteArray): Csafe.Reply? {
        recorder.packet("app", "0021", frame)
        delay(40)
        val (answer, packets) = pm5.receive(frame)
        deliver(packets)
        return Csafe.Replies().add(answer)
    }

    private fun deliver(packets: List<Pair<Int, ByteArray>>) {
        if (!state.value.connected(Kind.PM5)) return
        for ((id, bytes) in packets) {
            recorder.packet("pm5", "%04x".format(id), bytes)
            Signal.parse(id, bytes)?.let(::received)
        }
    }

    private fun received(signal: Signal) {
        state.update { it.with(signal) }
        onSignal(signal)
    }

    private fun tick() {
        deliver(pm5.advance(250))
        if (state.value.connected(Kind.STRAP)) {
            val beat = strap.packet(SystemClock.elapsedRealtime())
            recorder.packet("strap", "2a37", beat)
            HeartRate.parse(beat)?.let { received(Signal.Strap(it, names.getValue(Kind.STRAP))) }
        }
        handler.postDelayed(::tick, 250)
    }
}
