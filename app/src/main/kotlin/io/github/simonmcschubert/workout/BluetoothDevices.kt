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
import androidx.core.content.edit
import io.github.simonmcschubert.workout.core.Csafe
import io.github.simonmcschubert.workout.core.HeartRate
import io.github.simonmcschubert.workout.core.Pm5
import io.github.simonmcschubert.workout.core.Signal
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Finds the PM5 and the strap, remembers both and keeps them connected. A
 * device that is not remembered waits for a tap: in a gym there are several.
 */
@SuppressLint("MissingPermission") // start() checks the permissions first.
class BluetoothDevices(
    private val context: Context,
    private val recorder: Recorder,
    private val onSignal: (Signal) -> Unit,
) : DeviceSource {
    private val adapter: BluetoothAdapter? = context.getSystemService(BluetoothManager::class.java).adapter
    private val remembered = context.getSharedPreferences("devices", Context.MODE_PRIVATE)
    private val handler = Handler(HandlerThread("bluetooth").apply { start() }.looper)

    // Everything below is only touched on the handler.
    private val links = mutableMapOf<Kind, GattLink>()
    private val nearby = mutableMapOf<String, BluetoothDevice>()

    /** What devices call themselves in the scan, by address: Android does not always know the name yet. */
    private val names = mutableMapOf<String, String>()
    private var started = false
    private var scanning = false
    private var replies = Csafe.Replies()
    private var answer: CompletableDeferred<Csafe.Reply>? = null

    override val state = MutableStateFlow(DevicesState())

    private val bluetoothSwitch = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                BluetoothAdapter.STATE_ON -> {
                    recorder.note("app", "Bluetooth on")
                    state.update { it.copy(bluetoothOn = true) }
                    links.values.forEach { it.connect(wait = true) }
                    scan()
                }
                BluetoothAdapter.STATE_TURNING_OFF -> {
                    recorder.note("app", "Bluetooth off")
                    scanning = false
                    links.forEach { (kind, link) ->
                        link.drop()
                        show(kind, Link.Lost(nameOf(link.device)))
                    }
                    state.update { it.copy(bluetoothOn = false, found = emptyList()) }
                }
            }
        }
    }

    override fun start() {
        handler.post {
            if (started || PERMISSIONS.any { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) return@post
            started = true
            context.registerReceiver(
                bluetoothSwitch, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), null, handler,
                Context.RECEIVER_EXPORTED,
            )
            state.update { it.copy(bluetoothOn = adapter?.isEnabled == true) }
            // It may still be asleep. A workout waits for it, and the scan connects it once it wakes up.
            remembered.getString("${Kind.PM5}.name", null)?.let { show(Kind.PM5, Link.Lost(it)) }
            scan()
        }
    }

    override fun stop() {
        handler.post {
            if (!started) return@post
            started = false
            context.unregisterReceiver(bluetoothSwitch)
            stopScan()
            links.values.forEach { it.close() }
            links.clear()
            nearby.clear()
            state.value = DevicesState()
        }
    }

    override fun choose(found: Found) {
        handler.post {
            val device = nearby[found.address] ?: return@post
            remembered.edit {
                putString("${found.kind}.address", found.address)
                putString("${found.kind}.name", found.name)
            }
            connect(found.kind, device)
        }
    }

    override fun forget(kind: Kind) {
        handler.post {
            remembered.edit {
                remove("$kind.address")
                remove("$kind.name")
            }
            links.remove(kind)?.close()
            show(kind, Link.Searching)
            // A fresh scan reports devices again that it has already seen.
            stopScan()
            scan()
        }
    }

    private fun connect(kind: Kind, device: BluetoothDevice) {
        if (links.containsKey(kind)) return
        val source = kind.name.lowercase()
        val name = nameOf(device)
        val link = GattLink(
            context, handler, device,
            // The PM5 sends four times a second, a strap once, but perhaps only while it is worn.
            silenceMs = if (kind == Kind.PM5) 10_000 else 30_000,
            wanted = { if (kind == Kind.PM5) isWanted(it) else it.uuid == UUID.fromString(HeartRate.MEASUREMENT) },
            listener = object : GattLink.Listener {
                override fun onLink(connected: Boolean) {
                    show(kind, if (connected) Link.Connected(name) else Link.Lost(name))
                    if (connected && kind == Kind.PM5) {
                        links[kind]?.write(UUID.fromString(Pm5.uuid(Pm5.STATUS_RATE)), Pm5.FASTER_STATUS)
                    }
                }

                override fun onPacket(uuid: UUID, bytes: ByteArray) = received(kind, uuid, bytes)

                override fun onNote(text: String) = recorder.note(source, text)
            },
        )
        links[kind] = link
        state.update { it.copy(found = it.found.filter { f -> f.kind != kind }) }
        show(kind, Link.Connecting(name))
        link.connect(wait = false)
        if (links.size == Kind.entries.size) stopScan()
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

    private fun scan() {
        if (!started || scanning || adapter?.isEnabled != true || links.size == Kind.entries.size) return
        val scanner = adapter.bluetoothLeScanner ?: return
        nearby.clear()
        state.update { it.copy(found = emptyList(), problem = null) }
        scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scanCallback)
        scanning = true
    }

    private fun stopScan() {
        if (!scanning) return
        scanning = false
        if (adapter?.isEnabled == true) adapter.bluetoothLeScanner?.stopScan(scanCallback)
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
        val new = nearby.put(address, result.device) == null
        if (name != null) names[address] = name
        if (new) recorder.note("app", "found $kind \"$name\", signal ${result.rssi}, services $services")
        if (links.containsKey(kind)) return
        val found = Found(kind, address, name ?: address)
        val known = address == remembered.getString("$kind.address", null) ||
            (kind == Kind.PM5 && name != null && name == remembered.getString("$kind.name", null))
        when {
            known -> connect(kind, result.device)
            else -> state.update { it.copy(found = it.found.filter { f -> f.address != address } + found) }
        }
    }

    private fun ownName(device: BluetoothDevice): String? = device.name ?: names[device.address]

    private fun nameOf(device: BluetoothDevice): String = ownName(device) ?: device.address

    companion object {
        val PERMISSIONS = listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    }
}
