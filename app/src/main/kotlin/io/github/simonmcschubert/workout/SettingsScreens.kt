package io.github.simonmcschubert.workout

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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.simonmcschubert.workout.core.Plan
import io.github.simonmcschubert.workout.core.SpeedUnit
import io.github.simonmcschubert.workout.core.Zones
import io.github.simonmcschubert.workout.core.clock
import kotlinx.coroutines.launch

/** Short times in small steps, long ones in large steps. */
private fun next(seconds: Int): Int = if (seconds < 60) seconds + 10 else if (seconds < 300) seconds + 30 else seconds + 60

private fun previous(seconds: Int): Int = if (seconds <= 60) seconds - 10 else if (seconds <= 300) seconds - 30 else seconds - 60

/** [onChanged] tells whether leaving now would lose something. */
@Composable
fun EditScreen(app: WorkoutApp, plan: Plan?, onChanged: (Boolean) -> Unit, onCancel: () -> Unit, onClose: () -> Unit) {
    var rounds by remember { mutableIntStateOf(plan?.rounds ?: 4) }
    var work by remember { mutableIntStateOf(plan?.workS ?: 240) }
    var rest by remember { mutableIntStateOf(plan?.restS?.takeIf { it > 0 } ?: 180) }
    val note = rememberTextFieldState(plan?.note.orEmpty())
    var deleting by remember { mutableStateOf(false) }

    val id = remember { plan?.id ?: "own-${System.currentTimeMillis()}" }
    val draft = Plan(id, rounds, work, if (rounds > 1) rest else 0, note.text.trim().toString())
    val start = remember { draft }
    LaunchedEffect(draft) { onChanged(draft != start) }

    fun close(chosen: String?) {
        app.store.chosenPlan = chosen
        onChanged(false)
        onClose()
    }
    Page(
        if (plan == null) "Custom workout" else "Edit workout", onCancel, cancels = true,
        action = if (plan == null) null else ({ IconButton(Icons.Delete, "Delete workout") { deleting = true } }),
        foot = {
            BigButton("Cancel", Modifier.weight(1f), main = false, onClick = onCancel)
            BigButton("Save", Modifier.weight(1f)) {
                app.scope.launch {
                    app.store.save(draft)
                    close(draft.id)
                }
            }
        },
    ) {
        PlanShape(draft, 64.dp, Modifier.padding(top = 10.dp))
        Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 20.dp), Arrangement.SpaceBetween) {
            Label(draft.title, 22, weight = FontWeight.Bold)
            Label("${(draft.totalS!! + 30) / 60} min", 22, weight = FontWeight.Bold)
        }
        val rows = listOfNotNull<@Composable () -> Unit>(
            {
                Item("Rounds") {
                    Stepper("Rounds", "$rounds", if (rounds > 1) ({ rounds-- }) else null, if (rounds < Plan.MAX_ROUNDS) ({ rounds++ }) else null)
                }
            },
            { Item("Work") { Seconds("Work", work, Plan.WORK_S) { work = it } } },
            if (rounds > 1) ({ Item("Rest") { Seconds("Rest", rest, Plan.REST_S) { rest = it } } }) else null,
        )
        Group(*rows.toTypedArray())
        Label("Note for the log", 16, Modifier.padding(top = 22.dp, bottom = 8.dp), color = Dim)
        BasicTextField(
            note, Modifier.fillMaxWidth().semantics { contentDescription = "Note for the log" },
            inputTransformation = InputTransformation.maxLengthTrim(60),
            textStyle = TextStyle(Light, 20.sp), lineLimits = TextFieldLineLimits.SingleLine, cursorBrush = SolidColor(Light),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            decorator = { inner ->
                Box(
                    Modifier.border(2.dp, Color(0xFF6B787C), RoundedCornerShape(14.dp)).heightIn(min = 56.dp).padding(horizontal = 16.dp),
                    Alignment.CenterStart,
                ) {
                    if (note.text.isEmpty()) Label("For example: VO2max", 20, color = Dim)
                    inner()
                }
            },
        )
    }
    if (deleting && plan != null) Ask(
        "Delete ${plan.title}?", "It disappears from the list. Workouts you have already rowed stay in the history.", "Delete",
        { deleting = false }, "Keep",
    ) {
        app.scope.launch { app.store.delete(plan) }
        close(null)
    }
}

@Composable
private fun Seconds(name: String, value: Int, range: IntRange, onChange: (Int) -> Unit) = Stepper(
    name, clock(value.toLong()),
    if (value > range.first) ({ onChange(previous(value).coerceAtLeast(range.first)) }) else null,
    if (value < range.last) ({ onChange(next(value).coerceAtMost(range.last)) }) else null,
)

private enum class Dialog { DEVICES, BACKUP, RESTORE }

@Composable
private fun Link(title: String, details: String?, icon: ImageVector, onClick: () -> Unit) =
    Item(title, Modifier.clickable(role = Role.Button, onClick = onClick), details, icon) { Icon(Icons.Next, size = 20.dp) }

/** Whether the rows reach other health apps. A tap turns it on, or tries again. */
@Composable
fun HealthLink(health: HealthConnect, onClick: () -> Unit) {
    val last = health.syncedAt?.let { "Last workout synced ${moment(it)}." }
    val status = when (health.state) {
        HealthConnect.State.OFF -> "Off. Turn it on to see your rows and heart rate in health apps."
        HealthConnect.State.PARTLY -> listOfNotNull("On, but not everything is allowed.", last).joinToString(" ")
        HealthConnect.State.ON -> "On. " + (last ?: "Every row goes there with its full heart rate.")
        HealthConnect.State.FAILED -> listOfNotNull("Not everything could be synced. The app tries again when you open it.", last).joinToString(" ")
    }
    Link("Health Connect", status, Icons.Heart, onClick)
}

@Composable
fun SettingsScreen(app: WorkoutApp, allowed: Boolean, onAllow: () -> Unit, onHealth: () -> Unit, onBackup: () -> Unit, onRestore: () -> Unit) {
    val settings by app.store.settings.collectAsState()
    val devices by app.devices.state.collectAsState()
    var open by remember { mutableStateOf<Dialog?>(null) }

    Page("Settings") {
        Section("Rowing", first = true)
        Group(
            {
                val connected = Kind.entries.filter { devices.connected(it) }.joinToString(" and ") { if (it == Kind.PM5) "PM5" else "heart rate strap" }
                val status = when {
                    !allowed -> "Bluetooth is not allowed yet"
                    !devices.bluetoothOn -> "Bluetooth is off"
                    connected.isEmpty() -> "Nothing connected"
                    else -> connected.replaceFirstChar { it.uppercase() } + " connected"
                }
                Link("Devices", status, Icons.Monitor) { if (allowed) open = Dialog.DEVICES else onAllow() }
            },
            {
                val starts = settings.zones.starts
                Link("Heart rate zones", "Zone 2 from ${starts.first()}, zone 5 from ${starts.last()} bpm", Icons.Heart) { app.screen = Screen.Zones }
            },
            { Item("Power or pace", icon = Icons.Power) { UnitChoice(settings.unit) { app.store.change(settings.copy(unit = it)) } } },
            {
                Item(
                    "Sound", Modifier.toggleable(settings.sound, role = Role.Switch) { app.store.change(settings.copy(sound = it)) },
                    "Before and at each change, at the volume of your music. The phone always vibrates.", Icons.Sound,
                ) {
                    Switch(
                        settings.sound, null,
                        colors = SwitchDefaults.colors(
                            checkedTrackColor = Light, checkedThumbColor = Ink, uncheckedTrackColor = Surface, uncheckedThumbColor = Dim, uncheckedBorderColor = Dim,
                        ),
                    )
                }
            },
        )
        Section("Your data")
        Group(
            *listOfNotNull<@Composable () -> Unit>(
                if (app.health.available) ({ HealthLink(app.health, onHealth) }) else null,
            ).toTypedArray(),
            { Link("Save backup", "One file with all workouts and settings", Icons.Save) { open = Dialog.BACKUP } },
            { Link("Restore backup", "Adds to what is on this phone", Icons.Open) { open = Dialog.RESTORE } },
        )
        Section("About")
        Group(
            { Link("Show the first steps again", null, Icons.Info) { app.screen = Screen.Guide(again = true) } },
            { Item("Workout ${BuildConfig.VERSION_NAME}", details = "No internet access. Your workouts stay on this phone.") },
        )
    }

    val close = { open = null }
    when (open) {
        Dialog.DEVICES -> DevicesSheet(app, close)
        Dialog.BACKUP -> Ask(
            "Save backup", "One file with all your workouts and settings. Next, Android asks where to put it.", "Choose folder", close, onAction = onBackup,
        )
        Dialog.RESTORE -> Ask(
            "Restore backup",
            "Pick a backup file. Its workouts are added, and nothing on this phone is deleted. Its settings replace yours.",
            "Choose file", close, onAction = onRestore,
        )
        null -> {}
    }
}

@Composable
private fun UnitChoice(chosen: SpeedUnit, onChoose: (SpeedUnit) -> Unit) =
    Row(Modifier.clip(RoundedCornerShape(14.dp)).background(Raised).selectableGroup()) {
        for (unit in SpeedUnit.entries) {
            val on = unit == chosen
            Box(
                Modifier.clip(RoundedCornerShape(14.dp)).background(if (on) Light else Raised)
                    .selectable(on, role = Role.RadioButton) { onChoose(unit) }.heightIn(min = 48.dp).padding(horizontal = 12.dp),
                Alignment.Center,
            ) { Label(unit.title, 17, weight = FontWeight.Bold, color = if (on) Ink else Light) }
        }
    }

@Composable
fun ZonesScreen(app: WorkoutApp, onBack: () -> Unit) {
    val settings by app.store.settings.collectAsState()
    Page("Heart rate zones", onBack) {
        Label("The heart rate at which each zone starts. Older workouts adapt to a change.", 17, Modifier.padding(bottom = 16.dp), color = Dim)
        val rows = settings.zones.starts.mapIndexed<Int, @Composable () -> Unit> { i, start ->
            {
                fun set(bpm: Int): (() -> Unit)? {
                    val starts = settings.zones.starts.toMutableList().also { it[i] = bpm }
                    return if (Zones.valid(starts)) ({ app.store.change(settings.copy(zones = Zones(starts))) }) else null
                }
                Row(Modifier.fillMaxWidth().padding(18.dp, 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    Spacer(Modifier.size(14.dp, 34.dp).background(ZoneColors[i + 1], RoundedCornerShape(4.dp)))
                    Label("Zone ${i + 2}", 18, Modifier.weight(1f), FontWeight.Medium)
                    Stepper("Zone ${i + 2}", "$start", set(start - 1), set(start + 1))
                }
            }
        }
        Group(*rows.toTypedArray())
    }
}
