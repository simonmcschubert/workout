package io.github.simonmcschubert.workout

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Handler
import android.os.SystemClock
import io.github.simonmcschubert.workout.core.toHex
import java.util.UUID

/**
 * One device that stays connected until [close]. After a drop it calls the
 * device for a while, then waits for it to come back. A device that sends
 * nothing for [silenceMs] is connected again. Everything runs on [handler],
 * including the callbacks.
 */
@SuppressLint("MissingPermission") // BluetoothDevices checks before it starts.
class GattLink(
    private val context: Context,
    private val handler: Handler,
    val device: BluetoothDevice,
    private val silenceMs: Long,
    private val wanted: (BluetoothGattCharacteristic) -> Boolean,
    private val listener: Listener,
) {
    interface Listener {
        fun onLink(connected: Boolean)

        fun onPacket(uuid: UUID, bytes: ByteArray)

        fun onNote(text: String)
    }

    private var gatt: BluetoothGatt? = null
    private var closed = false

    /** Whether this connection got as far as delivering data. */
    private var ready = false

    /** Until then a lost device is looked for all the time. */
    private var callUntil = 0L

    /** Grows while connecting again does not help: the device may just have nothing to say. */
    private var patienceMs = silenceMs

    /** Android runs one request per device at a time; the next starts when the last is answered. */
    private val requests = ArrayDeque<Request>()
    private var running: Request? = null

    private class Request(val name: String, val run: (BluetoothGatt) -> Boolean)

    private val unanswered = Runnable {
        listener.onNote("no answer to ${running?.name}, connecting again")
        reconnect(HANG_UP_MS)
    }

    private val silent = Runnable {
        listener.onNote("silent for $patienceMs ms, connecting again")
        patienceMs *= 2
        reconnect(HANG_UP_MS)
    }

    private val unreachable = Runnable {
        listener.onNote("not reached")
        reconnect()
    }

    /**
     * With [wait], Android connects as soon as the device appears, however long
     * that takes, but looks for it only now and then. Without, it looks all the time.
     */
    fun connect(wait: Boolean) {
        if (closed) return
        drop()
        gatt = device.connectGatt(
            context, wait, callback, BluetoothDevice.TRANSPORT_LE, BluetoothDevice.PHY_LE_1M_MASK, handler,
        )
        if (!wait) handler.postDelayed(unreachable, (callUntil - SystemClock.elapsedRealtime()).takeIf { it > 0 } ?: CALL_MS)
    }

    /** Lets go of the connection but keeps the device, for example while Bluetooth is off. */
    fun drop() {
        listOf(unanswered, unreachable, silent, call, waitForIt).forEach(handler::removeCallbacks)
        ready = false
        requests.clear()
        running = null
        gatt?.let {
            it.disconnect()
            it.close()
        }
        gatt = null
    }

    fun close() {
        closed = true
        drop()
    }

    private val call = Runnable { connect(wait = false) }
    private val waitForIt = Runnable { connect(wait = true) }

    /** Writes in pieces of 20 bytes, the most a PM5 is sure to take. */
    fun write(uuid: UUID, bytes: ByteArray) {
        val c = gatt?.services?.firstNotNullOfOrNull { it.getCharacteristic(uuid) }
        if (c == null) {
            listener.onNote("cannot write to $uuid")
            return
        }
        val type = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        for (piece in bytes.asList().chunked(20)) {
            request("write to $uuid") { it.writeCharacteristic(c, piece.toByteArray(), type) == BluetoothStatusCodes.SUCCESS }
        }
    }

    private fun reconnect(pauseMs: Long = 500) {
        // A device that was just there is probably back in a moment.
        val start = SystemClock.elapsedRealtime() + pauseMs
        if (ready) callUntil = start + CALL_MS
        val next = if (start < callUntil) call else waitForIt
        drop()
        listener.onLink(false)
        handler.postDelayed(next, pauseMs)
    }

    private fun request(name: String, run: (BluetoothGatt) -> Boolean) {
        requests.addLast(Request(name, run))
        if (running == null) next()
    }

    private fun next() {
        handler.removeCallbacks(unanswered)
        running = null
        val gatt = gatt ?: return
        while (true) {
            val request = requests.removeFirstOrNull() ?: return
            running = request
            if (request.run(gatt)) {
                handler.postDelayed(unanswered, 10_000)
                return
            }
            listener.onNote("cannot ${request.name}")
            running = null
        }
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(from: BluetoothGatt, status: Int, newState: Int) {
            if (from !== gatt) return
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    listener.onNote("connected")
                    handler.removeCallbacks(unreachable)
                    request(PACKET_SIZE) { it.requestMtu(517) }
                    request("list services") { it.discoverServices() }
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    listener.onNote("disconnected, status $status")
                    reconnect()
                }
            }
        }

        override fun onMtuChanged(from: BluetoothGatt, mtu: Int, status: Int) {
            if (from !== gatt) return
            listener.onNote("packet size $mtu, status $status")
            // A device may also change it unasked, while another request is running.
            if (running?.name == PACKET_SIZE) next()
        }

        override fun onServicesDiscovered(from: BluetoothGatt, status: Int) {
            if (from !== gatt) return
            if (status != BluetoothGatt.GATT_SUCCESS || from.services.isEmpty()) {
                listener.onNote("no services, status $status")
                reconnect()
                return
            }
            for (service in from.services) {
                listener.onNote("service ${service.uuid}: " + service.characteristics.joinToString { "${it.uuid}/${it.properties}" })
            }
            val all = from.services.flatMap { it.characteristics }
            all.filter(wanted).forEach(::subscribe)
            all.filter(::isInformation).forEach { c -> request("read ${c.uuid}") { it.readCharacteristic(c) } }
            ready = true
            handler.postDelayed(silent, patienceMs)
            listener.onLink(true)
            next()
        }

        override fun onDescriptorWrite(from: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (from !== gatt) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                listener.onNote("cannot subscribe to ${descriptor.characteristic.uuid}, status $status")
            }
            next()
        }

        override fun onCharacteristicRead(from: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            if (from !== gatt) return
            val text = value.toString(Charsets.UTF_8).trim('\u0000', ' ').filter { it in ' '..'~' }
            listener.onNote("read ${c.uuid}: ${value.toHex()} \"$text\", status $status")
            next()
        }

        override fun onCharacteristicWrite(from: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            if (from !== gatt) return
            if (status != BluetoothGatt.GATT_SUCCESS) listener.onNote("write to ${c.uuid} failed, status $status")
            next()
        }

        override fun onCharacteristicChanged(from: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            if (from !== gatt) return
            patienceMs = silenceMs
            handler.removeCallbacks(silent)
            handler.postDelayed(silent, patienceMs)
            listener.onPacket(c.uuid, value)
        }
    }

    private fun subscribe(c: BluetoothGattCharacteristic) = request("subscribe to ${c.uuid}") { gatt ->
        val config = c.getDescriptor(CLIENT_CONFIG)
        val value = if (c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) {
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        } else {
            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        }
        config != null && gatt.setCharacteristicNotification(c, true) &&
            gatt.writeDescriptor(config, value) == BluetoothStatusCodes.SUCCESS
    }

    /** Model, firmware, battery: worth knowing once per connection. */
    private fun isInformation(c: BluetoothGattCharacteristic): Boolean =
        c.service.uuid.toString().take(8) in INFORMATION_SERVICES &&
            c.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0

    private companion object {
        /** How long to look for the device all the time. */
        const val CALL_MS = 30_000L

        /** Android hangs up 4 s after the app. Before that, connecting would return the same stuck connection. */
        const val HANG_UP_MS = 6000L
        const val PACKET_SIZE = "ask for large packets"
        val CLIENT_CONFIG: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        val INFORMATION_SERVICES = setOf("ce060010", "0000180a", "0000180f")
    }
}
