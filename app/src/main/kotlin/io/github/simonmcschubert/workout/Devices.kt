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
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import io.github.simonmcschubert.workout.core.Kind
import io.github.simonmcschubert.workout.core.KnownDevice
import io.github.simonmcschubert.workout.core.KnownDevices

/** What is connected, in two words each. A tap shows more. */
@Composable
fun DeviceChips(app: WorkoutApp, state: DevicesState, onClick: () -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    val known by app.remembered.devices.collectAsState()
    if (!state.bluetoothOn) {
        Chip(false, "Bluetooth is off", onClick)
        return@Row
    }
    for (kind in Kind.entries) {
        val on = state.connected(kind)
        val text = when {
            on && kind == Kind.PM5 -> "PM5 ready"
            on -> bpm(state)?.let { "$it bpm" } ?: "Strap ready"
            state.links[kind] !is Link.Connecting && new(state, known, kind).isNotEmpty() -> if (kind == Kind.PM5) "Connect PM5" else "Connect strap"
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
    KeepSearching(app)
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

/** Devices nearby that wait for a tap, because they were never connected or are forgotten. */
private fun new(state: DevicesState, known: KnownDevices, kind: Kind): List<Found> =
    state.found.filter { it.kind == kind && known.find(kind, it.address, it.name) == null }

/** The app searches as long as this is on the screen, and not only for what is missing. */
@Composable
fun KeepSearching(app: WorkoutApp) = LifecycleStartEffect(Unit) {
    app.devices.look(true)
    onStopOrDispose { app.devices.look(false) }
}

private enum class Change { MENU, RENAME, FORGET }

/** The known devices of a kind, always in the same order, then the new ones nearby. */
@Composable
fun DeviceLines(app: WorkoutApp, state: DevicesState, kind: Kind, side: Dp = 0.dp) {
    val known by app.remembered.devices.collectAsState()
    val icon = if (kind == Kind.PM5) Icons.Monitor else Icons.Heart
    val link = state.links.getValue(kind)
    val near = state.found.filter { it.kind == kind }
    var chosen by remember { mutableStateOf<KnownDevice?>(null) }
    var change by remember { mutableStateOf(Change.MENU) }

    val rows = buildList<@Composable () -> Unit> {
        for (device in known.of(kind)) {
            val found = near.find { device.matches(kind, it.address, it.name) }.takeIf { link.address != device.address }
            val status = when {
                link.address == device.address -> when (link) {
                    is Link.Connected -> bpm(state)?.takeIf { kind == Kind.STRAP }?.let { "Connected, $it bpm" } ?: "Connected"
                    is Link.Lost -> "Out of reach. It connects again by itself."
                    else -> "Connecting…"
                }
                found != null -> "Nearby"
                device.usedAt > 0 -> "Last connected ${moment(device.usedAt)}"
                else -> "Not nearby"
            }
            add {
                Item(device.title, details = if (device.favorite) "Favorite. $status" else status, icon = icon, side = side) {
                    if (found != null) SmallButton("Connect", main = !state.connected(kind)) { app.devices.choose(found) }
                    IconButton(Icons.More, "Change ${device.title}") {
                        change = Change.MENU
                        chosen = device
                    }
                }
            }
        }
        for (device in new(state, known, kind)) add {
            Item(device.name, details = "New, nearby", icon = icon, side = side) {
                SmallButton("Connect", main = !state.connected(kind)) { app.devices.choose(device) }
            }
        }
        if (link == Link.Searching && near.isEmpty()) add {
            val hint = if (kind == Kind.PM5) "Searching. Wake it with its Menu button." else "Searching. Put it on, slightly wet."
            Item(kind.label, details = hint, icon = icon, side = side)
        }
    }
    rows.forEachIndexed { i, row ->
        if (i > 0) Divider()
        row()
    }

    val device = chosen ?: return
    val close = { chosen = null }
    when (change) {
        Change.MENU -> Sheet(device.title, close) { hide ->
            fun open(next: Change) = hide {
                change = next
                chosen = device
            }
            Action("Rename", if (device.label.isEmpty()) null else "It calls itself ${device.name}", Icons.Edit) { open(Change.RENAME) }
            Divider()
            val others = if (kind == Kind.PM5) "PM5s" else "straps"
            Action(
                if (device.favorite) "Remove as favorite" else "Make favorite", "The favorite connects first when several $others are nearby", Icons.Star,
            ) { hide { app.remembered.change { it.favor(device, !device.favorite) } } }
            Divider()
            Action("Forget device", null, Icons.Delete) { open(Change.FORGET) }
            SheetButtons("Cancel", { hide {} })
        }
        Change.RENAME -> RenameSheet(device, close) { label -> app.remembered.change { it.rename(device, label) } }
        Change.FORGET -> Ask(
            "Forget ${device.title}?", "It leaves this list and no longer connects by itself. To use it again, connect it here.", "Forget", close, "Keep",
        ) { app.devices.forget(device) }
    }
}

@Composable
private fun RenameSheet(device: KnownDevice, onClose: () -> Unit, onSave: (String) -> Unit) = Sheet("Rename device", onClose) { close ->
    val field = rememberTextFieldState(device.title, TextRange(0, device.title.length))
    val focus = remember { FocusRequester() }
    fun save() = close { onSave(field.text.toString()) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Label("Only this app shows the new name. Leave it empty to go back to the device's own.", 17, color = Dim)
    TextLine(field, "Name", 40, Modifier.padding(top = 16.dp).focusRequester(focus), hint = device.name, onDone = ::save)
    SheetButtons("Cancel", { close {} }, "Save", ::save)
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
