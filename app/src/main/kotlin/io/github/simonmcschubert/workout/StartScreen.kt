package io.github.simonmcschubert.workout

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.simonmcschubert.workout.core.Plan
import io.github.simonmcschubert.workout.core.duration
import kotlin.math.roundToInt

@Composable
fun StartScreen(app: WorkoutApp, allowed: Boolean, onAllow: () -> Unit) {
    val devices by app.devices.state.collectAsState()
    val settings by app.store.settings.collectAsState()
    val own by app.store.plans.collectAsState(emptyList())
    var chosen by remember { mutableStateOf(app.store.chosenPlan) }
    var showDevices by remember { mutableStateOf(false) }
    var connecting by remember { mutableStateOf(false) }

    val plans = Plan.BUILT_IN.map { if (it.id == Plan.STEADY) it.copy(workS = settings.steadyMin * 60) else it } + own
    val plan = plans.find { it.id == chosen } ?: plans[0]

    fun start() {
        app.store.chosenPlan = plan.id
        app.runner.start(plan)
    }
    Page(
        "Workouts",
        foot = {
            BigButton("Start", Modifier.weight(1f), Icons.Play) { if (allowed && devices.expectsPm5) start() else connecting = true }
        },
    ) {
        if (allowed) {
            DeviceChips(app, devices) { showDevices = true }
        } else {
            SmallButton("Allow Bluetooth for PM5 and heart rate", Modifier.fillMaxWidth(), Icons.Bluetooth, onClick = onAllow)
        }
        Column(Modifier.padding(top = 18.dp).selectableGroup(), Arrangement.spacedBy(10.dp)) {
            for (p in plans) {
                val onChoose = { chosen = p.id; app.store.chosenPlan = p.id }
                if (p.id == Plan.STEADY) {
                    SteadyCard(p, p == plan, settings.steadyMin, onChoose) { app.store.change(settings.copy(steadyMin = it)) }
                } else PlanCard(p, p == plan, onChoose) {
                    PlanShape(p, if (p.rounds > 1) 46.dp else 20.dp)
                    if (p in own) CardLine("Your workout") { SmallButton("Edit", icon = Icons.Edit) { app.screen = Screen.Edit(p.id) } }
                }
            }
        }
        CustomCard { app.screen = Screen.Edit(null) }
    }
    if (showDevices) DevicesSheet(app) { showDevices = false }
    if (connecting) ConnectSheet(app, allowed, onAllow, ::start) { connecting = false }
}

private val CardShape = RoundedCornerShape(18.dp)
private val CardSide = 18.dp

/** The chosen workout opens in place and shows [more]. */
@Composable
private fun PlanCard(plan: Plan, on: Boolean, onChoose: () -> Unit, modifier: Modifier = Modifier, more: @Composable () -> Unit) = Column(
    modifier.fillMaxWidth().clip(CardShape).background(if (on) Color(0xFF222B2E) else Surface)
        .then(if (on) Modifier.border(2.5.dp, Light, CardShape) else Modifier)
        .selectable(on, role = Role.RadioButton, onClick = onChoose),
) {
    Row(Modifier.fillMaxWidth().heightIn(min = 76.dp).padding(CardSide, 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Label(plan.title, 23, weight = FontWeight.Bold)
            Label(details(plan), 16, color = Dim)
        }
        Label(plan.totalS?.let { "${(it + 30) / 60} min" } ?: "Open end", 18, weight = FontWeight.Bold)
    }
    AnimatedVisibility(on) {
        Column(Modifier.padding(start = CardSide, end = CardSide, bottom = 18.dp)) {
            more()
        }
    }
}

/** A swipe anywhere on the open card changes the length; the end of the bar moves as far as the finger. */
@Composable
private fun SteadyCard(plan: Plan, on: Boolean, min: Int, onChoose: () -> Unit, onLength: (Int) -> Unit) {
    val range = Plan.STEADY_MIN
    val haptics = LocalHapticFeedback.current
    val sides = with(LocalDensity.current) { (CardSide * 2).toPx() }
    var width by remember { mutableIntStateOf(0) }
    var swiped by remember { mutableFloatStateOf(0f) }
    val swipe = rememberDraggableState { px ->
        val before = nearestStep(swiped)
        swiped = (swiped + px / (width - sides) * range.last).coerceIn(range.first.toFloat(), range.last.toFloat())
        val now = nearestStep(swiped)
        if (now != before) {
            haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
            onLength(now)
        }
    }
    PlanCard(
        plan, on, onChoose,
        Modifier.onSizeChanged { width = it.width }.draggable(swipe, Orientation.Horizontal, on, onDragStarted = { swiped = min.toFloat() }),
    ) {
        LengthBar(min.toFloat() / range.last)
        CardLine("Swipe to change") {
            fun set(to: Int): (() -> Unit)? = if (to in range) ({ onLength(to) }) else null
            Stepper("Length", "$min min", set(min - Plan.STEADY_STEP), set(min + Plan.STEADY_STEP))
        }
    }
}

private fun nearestStep(min: Float): Int = (min / Plan.STEADY_STEP).roundToInt() * Plan.STEADY_STEP

/** Filled up to a handle at [part] of the width. */
@Composable
private fun LengthBar(part: Float) = Canvas(Modifier.fillMaxWidth().height(36.dp)) {
    val bar = 20.dp.toPx()
    val handle = 6.dp.toPx()
    val gap = 4.dp.toPx()
    val top = (size.height - bar) / 2
    val round = CornerRadius(3.dp.toPx())
    val at = (size.width * part).coerceIn(handle, size.width) - handle
    drawRoundRect(Light, Offset(0f, top), Size((at - gap).coerceAtLeast(0f), bar), round)
    drawRoundRect(Light, Offset(at, 0f), Size(handle, size.height), round)
    val rest = at + handle + gap
    drawRoundRect(Color(0xFF465054), Offset(rest, top), Size((size.width - rest).coerceAtLeast(0f), bar), round)
}

/** Opens the editor; what is saved there gets a card of its own above. */
@Composable
private fun CustomCard(onClick: () -> Unit) = Row(
    Modifier.padding(top = 10.dp).fillMaxWidth().clip(CardShape).background(Surface).clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 76.dp).padding(CardSide, 12.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Label("Custom workout", 23, weight = FontWeight.Bold)
        Label("Your own rounds, times and rests", 16, color = Dim)
    }
    Icon(Icons.Plus, size = 26.dp)
}

private fun details(plan: Plan): String = when {
    plan.id == Plan.STEADY -> "Even pace, no rests"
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
