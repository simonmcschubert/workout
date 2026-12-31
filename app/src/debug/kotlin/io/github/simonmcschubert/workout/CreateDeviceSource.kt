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
import io.github.simonmcschubert.workout.core.Kind
import io.github.simonmcschubert.workout.core.KnownDevice
import io.github.simonmcschubert.workout.core.KnownDevices
import io.github.simonmcschubert.workout.core.Signal
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** The emulator has no rower nearby, so it gets fake ones. */
fun createDeviceSource(context: Context, recorder: Recorder, remembered: Remembered, onSignal: (Signal) -> Unit): DeviceSource =
    if (Build.HARDWARE == "ranchu") FakeDevices(context, recorder, remembered, onSignal) else BluetoothDevices(context, recorder, remembered, onSignal)

/**
 * `adb shell am broadcast -a workout.PM5` takes the fake PM5 out of reach or
 * brings it back, `-a workout.STRAP` the strap, and `-a workout.REFUSE` gives a
 * PM5 that takes no workout. `-a workout.NEARBY --ei n 2` has the third device
 * disappear or show up.
 */
private class FakeDevices(
    context: Context,
    private val recorder: Recorder,
    private val remembered: Remembered,
    private val onSignal: (Signal) -> Unit,
) : DeviceSource {
    private val handler = Handler(Looper.getMainLooper())
    private var pm5 = FakePm5()
    private val strap = FakeStrap(145)
    private val nearby = listOf(
        Found(Kind.PM5, "00:00:00:00:00:01", "PM5 430000000 Row"), Found(Kind.PM5, "00:00:00:00:00:02", "PM5 430000001 Row"),
        Found(Kind.STRAP, "00:00:00:00:00:03", "Fake strap 0A1B2C3D"), Found(Kind.STRAP, "00:00:00:00:00:04", "Fake strap 0A1B2C3E"),
    )
    private var running = false
    private var held = false
    private val byHand = mutableSetOf<Kind>()

    override val state = MutableStateFlow(DevicesState(found = nearby))

    init {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == "workout.NEARBY") return appear(nearby[intent.getIntExtra("n", 0)])
                val kind = Kind.entries.find { intent.action == "workout.${it.name}" }
                if (kind == null) pm5 = FakePm5(refuses = true) else toggle(kind)
            }
        }
        val filter = IntentFilter("workout.REFUSE")
        filter.addAction("workout.NEARBY")
        Kind.entries.forEach { filter.addAction("workout.${it.name}") }
        context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
    }

    override fun start() {
        if (running) return
        running = true
        Kind.entries.forEach(::connectKnown)
        handler.post(::tick)
    }

    override fun stop() {
        running = false
        held = false
        byHand.clear()
        handler.removeCallbacksAndMessages(null)
    }

    override fun look(on: Boolean) = Unit

    override fun hold(on: Boolean) {
        held = on
        if (!on) Kind.entries.forEach(::connectKnown)
    }

    override fun choose(found: Found) {
        byHand += found.kind
        connect(found)
    }

    private fun appear(device: Found) {
        val gone = device in state.value.found
        state.update { if (gone) it.copy(found = it.found - device) else it.with(device) }
        if (gone && linked(device.kind) == device) state.update { it.with(device.kind, Link.Searching) }
        connectKnown(device.kind)
    }

    private fun connect(found: Found) {
        remembered.change { it.with(found.kind, found.address, found.name).used(found.kind, found.address, System.currentTimeMillis()) }
        show(found, true)
    }

    override fun forget(device: KnownDevice) {
        remembered.change { it.without(device) }
        if (linked(device.kind)?.address != device.address) return
        byHand -= device.kind
        state.update { it.with(device.kind, Link.Searching) }
        connectKnown(device.kind)
    }

    private fun connectKnown(kind: Kind) {
        val devices = remembered.devices.value
        val present = linked(kind)
        val there = devices.of(kind).filter { device -> state.value.found.any { it.address == device.address } }
        val next = if (present == null) KnownDevices.first(there) else devices.successor(kind, present.address, kind in byHand, held)?.takeIf { it in there }
        nearby.find { it.address == next?.address }?.let(::connect)
    }

    private fun linked(kind: Kind): Found? = nearby.find { it.address == state.value.links[kind]?.address }

    private fun toggle(kind: Kind) = linked(kind)?.let { show(it, !state.value.connected(kind)) }

    private fun show(device: Found, connected: Boolean) {
        val kind = device.kind
        recorder.note(kind.name.lowercase(), if (connected) "connected" else "disconnected")
        state.update { it.with(kind, if (connected) Link.Connected(device.address) else Link.Lost(device.address)) }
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
            HeartRate.parse(beat)?.let { received(Signal.Strap(it, linked(Kind.STRAP)?.name.orEmpty())) }
        }
        handler.postDelayed(::tick, 250)
    }
}
