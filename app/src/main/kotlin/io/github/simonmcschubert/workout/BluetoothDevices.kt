package io.github.simonmcschubert.workout

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import io.github.simonmcschubert.workout.core.Csafe
import io.github.simonmcschubert.workout.core.HeartRate
import io.github.simonmcschubert.workout.core.Kind
import io.github.simonmcschubert.workout.core.KnownDevice
import io.github.simonmcschubert.workout.core.KnownDevices
import io.github.simonmcschubert.workout.core.Pm5
import io.github.simonmcschubert.workout.core.Signal
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Finds the PM5 and the strap, remembers them and keeps one of each connected. A
 * device that is not remembered waits for a tap: in a gym there are several.
 */
@SuppressLint("MissingPermission") // start() checks the permissions first.
class BluetoothDevices(
    private val context: Context,
    private val recorder: Recorder,
    private val remembered: Remembered,
    private val onSignal: (Signal) -> Unit,
) : DeviceSource {
    private val adapter: BluetoothAdapter? = context.getSystemService(BluetoothManager::class.java).adapter
    private val handler = Handler(HandlerThread("bluetooth").apply { start() }.looper)

    // Everything below is only touched on the handler.
    private val links = mutableMapOf<Kind, GattLink>()
    private val nearby = mutableMapOf<String, Nearby>()

    /** Kinds of which a known device is there, but not yet the one to prefer. */
    private val waiting = mutableMapOf<Kind, Runnable>()

    /** What devices call themselves in the scan, by address: Android does not always know the name yet. */
    private val names = mutableMapOf<String, String>()
    private var started = false
    private var scanning = false

    /** How many screens search right now. A new one may open before the old one is gone. */
    private var looking = 0

    /** Whether the search after opening the app still runs. */
    private var opening = false

    /** Set at once from the main thread: a workout must not start with a device that is just being replaced. */
    @Volatile
    private var held = false

    /** Kinds whose device the rower chose since the app was opened. */
    private val byHand = mutableSetOf<Kind>()
    private val lookedEnough = Runnable { stopScanIfDone() }
    private val opened = Runnable {
        opening = false
        stopScanIfDone()
    }
    private val sweep: Runnable = object : Runnable {
        override fun run() {
            if (!scanning) return
            removeGone()
            handler.postDelayed(this, 2000)
        }
    }
    private var replies = Csafe.Replies()
    private var answer: CompletableDeferred<Csafe.Reply>? = null

    private class Nearby(val device: BluetoothDevice, val seenAt: Long)

    override val state = MutableStateFlow(DevicesState())

    private val bluetoothSwitch = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                BluetoothAdapter.STATE_ON -> {
                    recorder.note("app", "Bluetooth on")
                    state.update { it.copy(bluetoothOn = true) }
                    links.values.forEach { it.connect(wait = true) }
                    searchForNow()
                }
                BluetoothAdapter.STATE_TURNING_OFF -> {
                    recorder.note("app", "Bluetooth off")
                    scanning = false
                    stopWaiting()
                    links.forEach { (kind, link) ->
                        link.drop()
                        show(kind, Link.Lost(link.device.address))
                    }
                    state.update { it.copy(bluetoothOn = false, found = emptyList()) }
                }
            }
        }
    }

    override fun start() {
        handler.post {
            if (PERMISSIONS.any { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) return@post
            if (!started) {
                started = true
                context.registerReceiver(
                    bluetoothSwitch, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), null, handler,
                    Context.RECEIVER_EXPORTED,
                )
                state.update { it.copy(bluetoothOn = adapter?.isEnabled == true) }
                Kind.entries.filter { it !in links }.forEach(::showMissing)
            }
            searchForNow()
        }
    }

    override fun stop() {
        held = false
        handler.post {
            if (!started) return@post
            started = false
            context.unregisterReceiver(bluetoothSwitch)
            handler.removeCallbacks(opened)
            opening = false
            stopScan()
            links.values.forEach { it.close() }
            links.clear()
            byHand.clear()
            nearby.clear()
            stopWaiting()
            state.value = DevicesState()
        }
    }

    override fun look(on: Boolean) {
        handler.post {
            looking += if (on) 1 else -1
            if (on) scan() else stopScanSoon()
        }
    }

    override fun hold(on: Boolean) {
        held = on
        handler.post {
            if (on) stopScanSoon() else scan()
        }
    }

    override fun choose(found: Found) {
        handler.post {
            val device = nearby[found.address]?.device ?: return@post
            byHand += found.kind
            if (links[found.kind]?.device?.address != found.address) replace(found.kind, device)
        }
    }

    override fun forget(device: KnownDevice) {
        handler.post {
            val kind = device.kind
            val linked = links[kind]?.device
            // It may have connected with a new address since the screen has read it.
            val drop = linked != null && device.matches(kind, linked.address, ownName(linked))
            remembered.change { it.without(device) }
            if (!drop) {
                // It may have been the one that a workout waits for.
                if (linked == null && kind !in waiting) showMissing(kind)
                return@post
            }
            links.remove(kind)?.close()
            byHand -= kind
            showMissing(kind)
            scan()
        }
    }

    private fun replace(kind: Kind, device: BluetoothDevice) {
        links.remove(kind)?.close()
        connect(kind, device)
    }

    private fun connect(kind: Kind, device: BluetoothDevice) {
        if (links.containsKey(kind)) return
        waiting.remove(kind)?.let(handler::removeCallbacks)
        val address = device.address
        remembered.change { it.with(kind, address, ownName(device)) }
        val source = kind.name.lowercase()
        val link = GattLink(
            context, handler, device,
            // The PM5 sends four times a second, a strap once, but perhaps only while it is worn.
            silenceMs = if (kind == Kind.PM5) 10_000 else 30_000,
            wanted = { if (kind == Kind.PM5) isWanted(it) else it.uuid == UUID.fromString(HeartRate.MEASUREMENT) },
            listener = object : GattLink.Listener {
                override fun onLink(connected: Boolean) {
                    if (connected) remembered.change { it.used(kind, address, System.currentTimeMillis()) }
                    show(kind, if (connected) Link.Connected(address) else Link.Lost(address))
                    if (connected && kind == Kind.PM5) {
                        links[kind]?.write(UUID.fromString(Pm5.uuid(Pm5.STATUS_RATE)), Pm5.FASTER_STATUS)
                    }
                }

                override fun onPacket(uuid: UUID, bytes: ByteArray) = received(kind, uuid, bytes)

                override fun onNote(text: String) = recorder.note(source, text)
            },
        )
        links[kind] = link
        show(kind, Link.Connecting(address))
        link.connect(wait = false)
        stopScanIfDone()
    }

    override suspend fun send(frame: ByteArray): Csafe.Reply? {
        val answer = CompletableDeferred<Csafe.Reply>()
        handler.post {
            this.answer = answer
            replies = Csafe.Replies()
            recorder.packet("app", "%04x".format(Pm5.COMMAND), frame)
            links[Kind.PM5]?.write(UUID.fromString(Pm5.uuid(Pm5.COMMAND)), frame)
        }
        return withTimeoutOrNull(2000) { answer.await() }
    }

    /**
     * All data the PM5 offers and its answers to commands. Only the combined channel
     * is left out, because it repeats the rest.
     */
    private fun isWanted(c: BluetoothGattCharacteristic): Boolean {
        val id = Pm5.shortId(c.uuid.toString()) ?: return false
        if (id == Pm5.ANSWER) {
            return c.properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
        }
        return Pm5.shortId(c.service.uuid.toString()) == Pm5.ROWING_SERVICE &&
            id != Pm5.MULTIPLEXED &&
            c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0
    }

    private fun received(kind: Kind, uuid: UUID, bytes: ByteArray) {
        val text = uuid.toString()
        recorder.packet(kind.name.lowercase(), text.substring(4, 8), bytes)
        val id = Pm5.shortId(text)
        if (kind == Kind.PM5 && id == Pm5.ANSWER) {
            replies.add(bytes)?.let { answer?.complete(it) }
            return
        }
        val signal = (if (kind == Kind.STRAP) HeartRate.parse(bytes)?.let { Signal.Strap(it, links[kind]?.device?.let(::ownName).orEmpty()) } else id?.let { Signal.parse(it, bytes) }) ?: return
        state.update { it.with(signal) }
        onSignal(signal)
    }

    private fun show(kind: Kind, link: Link) {
        state.update { it.with(kind, link) }
        if (kind == Kind.PM5) onSignal(Signal.Monitor(link is Link.Connected))
    }

    /** A known PM5 may only be asleep. A workout waits for it and searches until it wakes up. */
    private fun showMissing(kind: Kind) {
        val known = KnownDevices.first(remembered.devices.value.of(kind)).takeIf { kind == Kind.PM5 }
        show(kind, if (known != null) Link.Lost(known.address) else Link.Searching)
    }

    private fun searchForNow() {
        opening = true
        handler.removeCallbacks(opened)
        handler.postDelayed(opened, OPENING_MS)
        scan()
    }

    /** Does nothing when nobody needs a search right now. */
    private fun scan() {
        if (!started || scanning || adapter?.isEnabled != true || complete()) return
        val scanner = adapter.bluetoothLeScanner ?: return
        handler.removeCallbacks(sweep)
        nearby.clear()
        state.update { it.copy(found = emptyList(), problem = null) }
        scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scanCallback)
        scanning = true
        handler.postDelayed(sweep, GONE_MS)
    }

    private fun stopScan() {
        if (!scanning) return
        scanning = false
        handler.removeCallbacks(sweep)
        if (adapter?.isEnabled == true) adapter.bluetoothLeScanner?.stopScan(scanCallback)
    }

    /** Searching costs power, so it ends a while after opening the app, even when a device is missing. */
    private fun complete(): Boolean = looking == 0 && (!opening || Kind.entries.all { it in links && successor(it) == null })

    private fun successor(kind: Kind): KnownDevice? = links[kind]?.let {
        remembered.devices.value.successor(kind, it.device.address, kind in byHand, held)
    }

    private fun stopScanIfDone() {
        if (complete()) stopScan()
    }

    /** Android refuses the sixth search within 30 seconds, so one does not end right away. */
    private fun stopScanSoon() {
        handler.removeCallbacks(lookedEnough)
        handler.postDelayed(lookedEnough, 10_000)
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handler.post { seen(result) }
        }

        override fun onScanFailed(errorCode: Int) {
            handler.post {
                scanning = false
                recorder.note("app", "scan failed, code $errorCode")
                state.update { it.copy(problem = "Search failed (code $errorCode). Close the app, wait 30 seconds, open it again.") }
            }
        }
    }

    private fun seen(result: ScanResult) {
        if (!scanning) return
        val services = result.scanRecord?.serviceUuids.orEmpty().map { it.toString() }
        val name = result.scanRecord?.deviceName ?: result.device.name
        val kind = when {
            Pm5.isMonitor(name, services) -> Kind.PM5
            HeartRate.SERVICE in services -> Kind.STRAP
            else -> return
        }
        val address = result.device.address
        val new = nearby.put(address, Nearby(result.device, SystemClock.elapsedRealtime())) == null
        if (name != null) names[address] = name
        if (new) recorder.note("app", "found $kind \"$name\", signal ${result.rssi}, services $services")
        state.update { it.with(Found(kind, address, name ?: names[address] ?: address)) }
        val devices = remembered.devices.value
        val known = devices.find(kind, address, name) ?: return
        if (links.containsKey(kind)) {
            if (known == successor(kind)) {
                recorder.note("app", "the favorite $kind takes over")
                replace(kind, result.device)
            }
        } else if (known == KnownDevices.first(devices.of(kind))) {
            connect(kind, result.device)
        } else if (kind !in waiting) {
            // A workout started now waits for it.
            show(kind, Link.Connecting(known.address))
            waiting[kind] = Runnable {
                waiting.remove(kind)
                connectBest(kind)
            }.also { handler.postDelayed(it, PREFER_MS) }
        }
    }

    /** The preferred device did not show up in time, so the best of the others takes its place. */
    private fun connectBest(kind: Kind) {
        removeGone()
        val there = state.value.found.filter { it.kind == kind }.mapNotNull { found ->
            val device = nearby[found.address]?.device ?: return@mapNotNull null
            remembered.devices.value.find(kind, found.address, found.name)?.let { it to device }
        }.toMap()
        val best = there[KnownDevices.first(there.keys.toList())]
        if (best != null) connect(kind, best) else showMissing(kind)
    }

    /** Takes devices off the list that were not heard for a while. */
    private fun removeGone() {
        val now = SystemClock.elapsedRealtime()
        nearby.values.removeIf { now - it.seenAt > GONE_MS }
        state.update { it.copy(found = it.found.filter { device -> device.address in nearby }) }
    }

    private fun stopWaiting() {
        waiting.forEach { (kind, choice) ->
            handler.removeCallbacks(choice)
            showMissing(kind)
        }
        waiting.clear()
    }

    private fun ownName(device: BluetoothDevice): String? = device.name ?: names[device.address]

    companion object {
        /** How long to search after the app was opened. */
        private const val OPENING_MS = 60_000L

        /** How long another known device waits for the favorite, or for the one used last. */
        private const val PREFER_MS = 3000L

        /** A device not heard for this long has probably gone. Most call every second. */
        private const val GONE_MS = 10_000L

        val PERMISSIONS = listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    }
}
