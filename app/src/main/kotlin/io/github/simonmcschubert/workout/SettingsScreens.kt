package io.github.simonmcschubert.workout

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.simonmcschubert.workout.core.Plan
import io.github.simonmcschubert.workout.core.Zones
import io.github.simonmcschubert.workout.core.clock
import kotlinx.coroutines.launch

@Composable
private fun Setting(name: String, control: @Composable () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Label(name, 20, Modifier.weight(1f).padding(end = 8.dp), FontWeight.SemiBold)
        control()
    }

/** Short times in small steps, long ones in large steps. */
private fun next(seconds: Int): Int = if (seconds < 60) seconds + 10 else if (seconds < 300) seconds + 30 else seconds + 60

private fun previous(seconds: Int): Int = if (seconds <= 60) seconds - 10 else if (seconds <= 300) seconds - 30 else seconds - 60

@Composable
fun EditScreen(app: WorkoutApp, plan: Plan?, onClose: () -> Unit) {
    var rounds by remember { mutableIntStateOf(plan?.rounds ?: 4) }
    var work by remember { mutableIntStateOf(plan?.workS ?: 240) }
    var rest by remember { mutableIntStateOf(plan?.restS?.takeIf { it > 0 } ?: 180) }
    val note = rememberTextFieldState(plan?.note.orEmpty())

    fun close(chosen: String?) {
        app.store.chosenPlan = chosen
        onClose()
    }
    Page(
        foot = {
            BigButton("Save") {
                val new = Plan(plan?.id ?: "own-${System.currentTimeMillis()}", rounds, work, if (rounds > 1) rest else 0, note.text.trim().toString())
                app.scope.launch {
                    app.store.save(new)
                    close(new.id)
                }
            }
        },
    ) {
        Title(if (plan == null) "New workout" else "Edit workout", onClose)
        Card {
            Setting("Rounds") {
                Stepper("Rounds", "$rounds", if (rounds > 1) ({ rounds-- }) else null, if (rounds < Plan.MAX_ROUNDS) ({ rounds++ }) else null)
            }
            Setting("Work") {
                Stepper(
                    "Work", clock(work.toLong()),
                    if (work > Plan.WORK_S.first) ({ work = previous(work).coerceAtLeast(Plan.WORK_S.first) }) else null,
                    if (work < Plan.WORK_S.last) ({ work = next(work).coerceAtMost(Plan.WORK_S.last) }) else null,
                )
            }
            if (rounds > 1) Setting("Rest") {
                Stepper(
                    "Rest", clock(rest.toLong()),
                    if (rest > Plan.REST_S.first) ({ rest = previous(rest).coerceAtLeast(Plan.REST_S.first) }) else null,
                    if (rest < Plan.REST_S.last) ({ rest = next(rest).coerceAtMost(Plan.REST_S.last) }) else null,
                )
            }
            Setting("Note for the log") {
                BasicTextField(
                    note, Modifier.weight(1.2f), inputTransformation = InputTransformation.maxLength(60),
                    textStyle = TextStyle(Ink, 20.sp), lineLimits = TextFieldLineLimits.SingleLine,
                    decorator = { inner ->
                        Box(
                            Modifier.clip(RoundedCornerShape(10.dp)).background(Paper).border(1.5.dp, Muted, RoundedCornerShape(10.dp))
                                .heightIn(min = 52.dp).padding(horizontal = 12.dp),
                            Alignment.CenterStart,
                        ) {
                            if (note.text.isEmpty()) Label("VO2max", 20, color = Muted)
                            inner()
                        }
                    },
                )
            }
        }
        if (plan != null) TextButton("Delete workout from the list", Modifier.padding(top = 8.dp)) {
            app.scope.launch {
                app.store.delete(plan)
                close(null)
            }
        }
    }
}

@Composable
fun SettingsScreen(app: WorkoutApp, message: String?, onBackup: () -> Unit, onRestore: () -> Unit, onBack: () -> Unit) {
    val settings by app.store.settings.collectAsState()
    val devices by app.devices.state.collectAsState()
    Page {
        Title("Settings", onBack)
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Card {
                Label("Heart rate zones", 22, weight = FontWeight.Bold)
                Label("The heart rate at which each zone starts. Older workouts adapt to a change.", 17, color = Muted)
                settings.zones.starts.forEachIndexed { i, start ->
                    fun set(bpm: Int): (() -> Unit)? {
                        val starts = settings.zones.starts.toMutableList().also { it[i] = bpm }
                        return if (Zones.valid(starts)) ({ app.store.change(settings.copy(zones = Zones(starts))) }) else null
                    }
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        Box(Modifier.clip(RoundedCornerShape(4.dp)).background(ZoneColors[i + 1]).padding(9.dp, 14.dp))
                        Label("Zone ${i + 2}", 20, Modifier.weight(1f), FontWeight.SemiBold)
                        Stepper("Zone ${i + 2}", "$start", set(start - 1), set(start + 1))
                    }
                }
            }
            Card {
                Setting("Sound") {
                    SmallButton(if (settings.sound) "On" else "Off") { app.store.change(settings.copy(sound = !settings.sound)) }
                }
                Label("Before and at each change, at the volume of your music. The phone always vibrates.", 17, color = Muted)
            }
            Card {
                Label("Devices", 22, weight = FontWeight.Bold)
                for (kind in Kind.entries) {
                    val name = when (val link = devices.links.getValue(kind)) {
                        is Link.Connected -> link.name
                        is Link.Connecting -> link.name
                        is Link.Lost -> link.name
                        Link.Searching -> null
                    }
                    Label("${kind.label}: ${name ?: "none nearby"}", 19)
                    if (name != null) TextButton("Use another one") {
                        app.devices.forget(kind)
                        onBack()
                    }
                }
            }
            Card {
                Label("Backup", 22, weight = FontWeight.Bold)
                Label("One file with all workouts and settings. Restoring adds to what is here.", 17, color = Muted)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SmallButton("Save backup", onClick = onBackup)
                    SmallButton("Restore", onClick = onRestore)
                }
                if (message != null) Label(message, 18, weight = FontWeight.SemiBold)
            }
            Label("Version ${BuildConfig.VERSION_NAME}", 17, color = Muted)
        }
    }
}
