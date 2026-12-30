package io.github.simonmcschubert.workout

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.unit.dp
import io.github.simonmcschubert.workout.core.Plan
import io.github.simonmcschubert.workout.core.duration

@Composable
fun StartScreen(app: WorkoutApp, allowed: Boolean, onAllow: () -> Unit) {
    val devices by app.devices.state.collectAsState()
    val settings by app.store.settings.collectAsState()
    val own by app.store.plans.collectAsState(emptyList())
    var chosen by remember { mutableStateOf(app.store.chosenPlan) }
    var showDevices by remember { mutableStateOf(false) }

    val plans = Plan.BUILT_IN.map { if (it.id == Plan.ZONE_2) it.copy(workS = settings.zone2Min * 60) else it } + own
    val plan = plans.find { it.id == chosen } ?: plans[0]

    Page(
        "Workouts",
        action = { IconButton(Icons.Plus, "New workout") { app.screen = Screen.Edit(null) } },
        foot = {
            BigButton(if (allowed && devices.connected(Kind.PM5)) "Start" else "Start without PM5", Modifier.weight(1f), Icons.Play) {
                app.store.chosenPlan = plan.id
                app.runner.start(plan)
            }
        },
    ) {
        if (allowed) {
            DeviceChips(devices) { showDevices = true }
        } else {
            SmallButton("Allow Bluetooth for PM5 and heart rate", Modifier.fillMaxWidth(), Icons.Bluetooth, onClick = onAllow)
        }
        Column(Modifier.padding(top = 18.dp).selectableGroup(), Arrangement.spacedBy(10.dp)) {
            for (p in plans) {
                PlanCard(p, p == plan, onChoose = { chosen = p.id; app.store.chosenPlan = p.id }) {
                    if (p.id == Plan.ZONE_2) {
                        fun set(min: Int): () -> Unit = { app.store.change(settings.copy(zone2Min = min)) }
                        val min = settings.zone2Min
                        CardLine("Length") {
                            Stepper("Length", "$min min", if (min > 15) set(min - 5) else null, if (min < 60) set(min + 5) else null)
                        }
                    }
                    if (p in own) CardLine("Your workout") { SmallButton("Edit", icon = Icons.Edit) { app.screen = Screen.Edit(p.id) } }
                }
            }
        }
    }
    if (showDevices) DevicesSheet(app) { showDevices = false }
}

private val CardShape = RoundedCornerShape(18.dp)

/** The chosen workout opens in place and shows its shape. */
@Composable
private fun PlanCard(plan: Plan, on: Boolean, onChoose: () -> Unit, more: @Composable () -> Unit) = Column(
    Modifier.fillMaxWidth().clip(CardShape).background(if (on) Color(0xFF222B2E) else Surface)
        .then(if (on) Modifier.border(2.5.dp, Light, CardShape) else Modifier)
        .selectable(on, role = Role.RadioButton, onClick = onChoose),
) {
    Row(Modifier.fillMaxWidth().heightIn(min = 76.dp).padding(18.dp, 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Label(plan.title, 23, weight = FontWeight.Bold)
            Label(details(plan), 16, color = Dim)
        }
        Label(plan.totalS?.let { "${(it + 30) / 60} min" } ?: "Open end", 18, weight = FontWeight.Bold)
    }
    AnimatedVisibility(on) {
        Column(Modifier.padding(start = 18.dp, end = 18.dp, bottom = 18.dp)) {
            PlanShape(plan, if (plan.rounds > 1) 46.dp else 20.dp)
            more()
        }
    }
}

private fun details(plan: Plan): String = when {
    plan.id == Plan.ZONE_2 -> "Steady"
    plan.workS == null -> "Ends when you stop"
    plan.rounds > 1 -> listOf("${duration(plan.restS)} rest", plan.note).filter { it.isNotEmpty() }.joinToString()
    else -> plan.note.ifEmpty { "Steady" }
}

@Composable
private fun CardLine(text: String, control: @Composable () -> Unit) =
    Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(text, 17, Modifier.weight(1f), color = Dim)
        control()
    }
