package io.github.simonmcschubert.workout

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.simonmcschubert.workout.core.Plan
import io.github.simonmcschubert.workout.core.duration

@Composable
fun StartScreen(app: WorkoutApp, allowed: Boolean, onAllow: () -> Unit) {
    val devices by app.devices.state.collectAsState()
    val settings by app.store.settings.collectAsState()
    val own by app.store.plans.collectAsState(emptyList())
    var chosen by remember { mutableStateOf(app.store.chosenPlan) }

    val plans = Plan.BUILT_IN.map { if (it.id == Plan.ZONE_2) it.copy(workS = settings.zone2Min * 60) else it } + own
    val plan = plans.find { it.id == chosen } ?: plans[0]
    val pm5 = allowed && devices.connected(Kind.PM5)

    Page(
        foot = {
            Label(
                if (pm5) "Time starts with the first stroke" else "Time starts after 5 seconds",
                17, Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp), color = Muted, align = TextAlign.Center,
            )
            BigButton(if (pm5) "Start" else "Start without PM5") {
                app.store.chosenPlan = plan.id
                app.runner.start(plan)
            }
        },
    ) {
        if (allowed) Connections(app, devices) else SmallButton("Allow Bluetooth for PM5 and heart rate", Modifier.fillMaxWidth(), onAllow)
        Column(Modifier.padding(top = 18.dp).selectableGroup(), Arrangement.spacedBy(8.dp)) {
            for (p in plans) {
                PlanRow(p, p == plan, onChoose = { chosen = p.id }) { on ->
                    val color = if (on) Color(0xFFB9C4C6) else Muted
                    when {
                        on && p.id == Plan.ZONE_2 -> {
                            fun set(min: Int): () -> Unit = { app.store.change(settings.copy(zone2Min = min)) }
                            val min = settings.zone2Min
                            Stepper(
                                "Zone 2", "$min min", if (min > 15) set(min - 5) else null, if (min < 60) set(min + 5) else null,
                                color = Color.White,
                            )
                        }
                        on && p in own -> SmallButton("Edit", Modifier.background(Slate, RoundedCornerShape(12.dp))) { app.screen = Screen.Edit(p.id) }
                        else -> p.totalS?.let { Label("${(it + 30) / 60} min", 20, weight = FontWeight.SemiBold, color = color) }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceBetween) {
            TextButton("New workout") { app.screen = Screen.Edit(null) }
            TextButton("History") { app.screen = Screen.History }
            TextButton("Settings") { app.screen = Screen.Settings }
        }
    }
}

@Composable
private fun PlanRow(plan: Plan, on: Boolean, onChoose: () -> Unit, right: @Composable (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (on) Ink else Color.White)
        .selectable(on, role = Role.RadioButton, onClick = onChoose).heightIn(min = 82.dp).padding(18.dp, 8.dp),
    Arrangement.spacedBy(12.dp),
    Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Label(plan.title, 27, weight = FontWeight.Bold, color = if (on) Color.White else Ink)
        val details = when {
            plan.id == Plan.ZONE_2 -> "Steady"
            plan.workS == null -> "Ends when you stop"
            plan.rounds > 1 -> listOf("${duration(plan.restS)} rest", plan.note).filter { it.isNotEmpty() }.joinToString()
            else -> plan.note.ifEmpty { "Steady" }
        }
        Label(details, 17, color = if (on) Color(0xFFB9C4C6) else Muted)
    }
    right(on)
}

@Composable
private fun Connections(app: WorkoutApp, state: DevicesState) {
    if (!state.bluetoothOn) {
        Label("Bluetooth is off. Turn it on in the quick settings.", 18, weight = FontWeight.SemiBold)
        return
    }
    for (kind in Kind.entries) {
        val on = state.connected(kind)
        val bpm = state.heartRate?.takeIf { kind == Kind.STRAP && it.contact != false && it.bpm > 0 }?.bpm
        Row(Modifier.heightIn(min = 32.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Dot(on)
            when {
                !on -> Label(if (kind == Kind.PM5) "Looking for the PM5…" else "Looking for the heart rate strap…", 18, color = Muted)
                bpm != null -> Label("${kind.label}, $bpm bpm", 18, weight = FontWeight.SemiBold)
                else -> Label("${kind.label} connected", 18, weight = FontWeight.SemiBold)
            }
        }
        for (found in state.found.filter { it.kind == kind }) {
            SmallButton("Connect ${found.name}", Modifier.padding(vertical = 6.dp)) { app.devices.choose(found) }
        }
    }
    state.problem?.let { Label(it, 17, weight = FontWeight.SemiBold) }
}
