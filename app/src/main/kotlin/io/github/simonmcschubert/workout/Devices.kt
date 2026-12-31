package io.github.simonmcschubert.workout

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** What is connected, in two words each. A tap shows more. */
@Composable
fun DeviceChips(state: DevicesState, onClick: () -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    if (!state.bluetoothOn) {
        Chip(false, "Bluetooth is off", onClick)
        return@Row
    }
    for (kind in Kind.entries) {
        val on = state.connected(kind)
        val text = when {
            on && kind == Kind.PM5 -> "PM5 ready"
            on -> bpm(state)?.let { "$it bpm" } ?: "Strap ready"
            state.found.any { it.kind == kind } -> if (kind == Kind.PM5) "Connect PM5" else "Connect strap"
            else -> if (kind == Kind.PM5) "No PM5" else "No heart rate"
        }
        Chip(on, text, onClick)
    }
}

private fun bpm(state: DevicesState): Int? = state.heartRate?.takeIf { it.contact != false && it.bpm > 0 }?.bpm

@Composable
private fun Chip(on: Boolean, text: String, onClick: () -> Unit) = Row(
    Modifier.heightIn(min = 48.dp).clip(CircleShape)
        .then(if (on) Modifier.background(Surface) else Modifier.border(1.5.dp, Line, CircleShape))
        .clickable(role = Role.Button, onClickLabel = "Show devices", onClick = onClick).padding(horizontal = 14.dp),
    Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
) {
    val color = if (on) Light else Dim
    Spacer(Modifier.size(10.dp).then(if (on) Modifier.background(color, CircleShape) else Modifier.border(2.dp, color, CircleShape)))
    Label(text, 16, weight = FontWeight.Medium, color = color)
}

@Composable
fun DevicesSheet(app: WorkoutApp, onClose: () -> Unit) = Sheet("Devices", onClose) { close ->
    val state by app.devices.state.collectAsState()
    DeviceList(app, state)
    SheetButtons("Close", { close {} })
}

/** Comes before a start without a PM5. It leads to one, and has the way to row without it. */
@Composable
fun ConnectSheet(app: WorkoutApp, allowed: Boolean, onAllow: () -> Unit, onStart: () -> Unit, onClose: () -> Unit) =
    Sheet("Connect your PM5", onClose) { close ->
        val state by app.devices.state.collectAsState()
        if (allowed) {
            DeviceList(app, state)
        } else {
            Label("The app needs Bluetooth to reach the PM5 and the strap.", 17, color = Dim)
            SmallButton("Allow Bluetooth", Modifier.padding(top = 14.dp), Icons.Bluetooth, main = true, onClick = onAllow)
        }
        if (allowed && state.expectsPm5) {
            SheetButtons("Cancel", { close {} }, "Start") { close(onStart) }
        } else {
            SheetButtons("Cancel", { close {} })
            Box(
                Modifier.padding(top = 6.dp).fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp))
                    .clickable(role = Role.Button) { close(onStart) },
                Alignment.Center,
            ) { Label("Row without PM5", 17, color = Dim) }
        }
    }

@Composable
private fun DeviceList(app: WorkoutApp, state: DevicesState) {
    if (state.bluetoothOn) {
        for (kind in Kind.entries) {
            DeviceLines(app, state, kind)
            if (kind != Kind.entries.last()) Divider()
        }
        state.problem?.let { Hint(it) }
    } else {
        BluetoothOff()
    }
}

/** The connected device, or the ones nearby to choose from. */
@Composable
fun DeviceLines(app: WorkoutApp, state: DevicesState, kind: Kind, side: Dp = 0.dp, change: Boolean = true) {
    val icon = if (kind == Kind.PM5) Icons.Monitor else Icons.Heart
    val (name, status) = when (val link = state.links.getValue(kind)) {
        is Link.Connected -> link.name to if (kind == Kind.STRAP) bpm(state)?.let { "Connected, $it bpm" } ?: "Connected" else "Connected"
        is Link.Connecting -> link.name to "Connecting…"
        is Link.Lost -> link.name to "Out of reach. It connects again by itself."
        Link.Searching -> null to null
    }
    if (name != null) {
        Item(name, details = status, icon = icon, side = side) { if (change) SmallButton("Change") { app.devices.forget(kind) } }
        return
    }
    val found = state.found.filter { it.kind == kind }
    for (device in found) {
        Item(device.name, details = "Nearby", icon = icon, side = side) { SmallButton("Connect", main = true) { app.devices.choose(device) } }
    }
    if (found.isEmpty()) {
        val hint = if (kind == Kind.PM5) "Searching. Wake it with its Menu button." else "Searching. Put it on, slightly wet."
        Item(kind.label, details = hint, icon = icon, side = side)
    }
}

@Composable
fun BluetoothOff() {
    val context = LocalContext.current
    Label("Bluetooth is off, so the PM5 and the strap can't connect.", 17, color = Dim)
    SmallButton("Turn on Bluetooth", Modifier.padding(top = 14.dp), Icons.Bluetooth, main = true) {
        try {
            context.startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } catch (_: SecurityException) {
            // The permission was taken away meanwhile; the workouts page asks for it again.
        }
    }
}
