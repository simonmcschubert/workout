package io.github.simonmcschubert.workout

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.simonmcschubert.workout.core.Live
import io.github.simonmcschubert.workout.core.Mode
import io.github.simonmcschubert.workout.core.Plan
import io.github.simonmcschubert.workout.core.SpeedUnit
import io.github.simonmcschubert.workout.core.Zones
import io.github.simonmcschubert.workout.core.clock
import kotlinx.coroutines.launch

private val RestBackground = Color(0xFFD5DDDB)

/** Sizes are drawn for a phone of 412 x 880 and scale with the screen, not with the text size setting. */
private val LocalScale = compositionLocalOf { 1f }

@Composable
private fun u(size: Number) = (size.toFloat() * LocalScale.current).dp

@Composable
private fun statusBar() = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

@Composable
private fun Text(
    text: String,
    size: Int,
    color: Color,
    modifier: Modifier = Modifier,
    weight: FontWeight = FontWeight.Bold,
    align: TextAlign = TextAlign.Start,
) {
    val fontSize = with(LocalDensity.current) { u(size).toSp() }
    BasicText(
        text, modifier,
        TextStyle(color = color, fontSize = fontSize, lineHeight = fontSize * 1.1f, fontWeight = weight, textAlign = align, fontFeatureSettings = "tnum"),
    )
}

@Composable
fun LiveScreen(run: Run, zones: Zones, unit: SpeedUnit, onStop: () -> Unit, onStartAlone: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Night)) {
        CompositionLocalProvider(LocalScale provides minOf(maxWidth.value / 412, maxHeight.value / 880)) {
            Column(Modifier.fillMaxSize()) {
                when (run) {
                    is Run.Running -> Running(run.plan, run.live, zones, unit)
                    is Run.Preparing -> Column(Modifier.weight(1f).padding(horizontal = u(20)), Arrangement.Center) {
                        if (run.waiting) {
                            Text("Waiting for the PM5…", 46, Light)
                            Text("${run.plan.title} starts as soon as it is connected.", 26, Dim, Modifier.padding(top = u(10)), FontWeight.Medium)
                        } else {
                            Text("Setting up ${run.plan.title} on the PM5…", 40, Light)
                        }
                    }
                    Run.Idle -> Spacer(Modifier.weight(1f))
                }
                val live = (run as? Run.Running)?.live
                if ((run as? Run.Preparing)?.waiting == true) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = u(20)).height(u(58))) { Tap("Start without PM5", onStartAlone) }
                }
                Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(u(20), u(8), u(20), u(8)).height(u(58)), Alignment.Center) {
                    when (live?.stage ?: Live.Stage.READY) {
                        // Nothing is lost yet, so one tap is enough.
                        Live.Stage.READY -> Tap("Cancel", onStop)
                        Live.Stage.RUNNING -> HoldToEnd(onStop)
                        else -> if (live?.lost == true) Tap("Finish now", onStop) else Text("Saving…", 21, Dim)
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.Running(plan: Plan, live: Live, zones: Zones, unit: SpeedUnit) {
    val alone = live.mode == Mode.ALONE
    Top(plan, live, if (alone) Modifier.weight(1.2f) else Modifier.height(statusBar() + u(270)))
    HeartRate(live.bpm, zones, if (alone) Modifier.weight(1f) else Modifier.height(u(160)))
    if (alone) return
    val notice = when {
        live.phase == null && live.mode == Mode.PM5_LEADS && !live.lost -> "Start rowing" to "The time starts with your first stroke."
        live.lost && live.stage != Live.Stage.RUNNING && live.phase != null ->
            "PM5 lost" to "Waiting a moment for its final distance. Everything else is saved."
        live.lost -> "PM5 lost" to "Reconnecting. Time and heart rate keep recording."
        live.phase == null && live.mode == Mode.APP_LEADS && plan.workS == null ->
            "Choose Just Row" to "The PM5 did not take the workout. Start Just Row on it, then row."
        live.phase == null && live.mode == Mode.APP_LEADS ->
            "Choose Just Row" to "The PM5 did not take the workout. Start Just Row on it. This app counts the rounds."
        else -> null
    }
    if (notice != null) {
        Column(Modifier.weight(1f).padding(horizontal = u(20)), Arrangement.Center) {
            Text(notice.first, 46, Light)
            Text(notice.second, 26, Dim, Modifier.padding(top = u(10)), FontWeight.Medium)
        }
    } else {
        Metrics(live, unit, Modifier.weight(1f))
    }
}

/** Phase and time. It turns light in the rest, so the change shows from the corner of the eye. */
@Composable
private fun Top(plan: Plan, live: Live, modifier: Modifier) {
    val phase = live.phase
    val rest = phase?.work == false
    val ink = if (rest) Ink else Light
    Column(modifier.fillMaxWidth().background(if (rest) RestBackground else Night).padding(u(20), statusBar() + u(8), u(20), u(8))) {
        if (plan.workS != null) Bar(plan, live, rest)
        Row(Modifier.fillMaxWidth().padding(top = u(16)), Arrangement.SpaceBetween, Alignment.Bottom) {
            val left = when {
                phase == null -> if (live.mode == Mode.ALONE) "Get ready" else plan.title
                rest -> "Rest"
                plan.rounds > 1 -> "Round ${phase.round} of ${plan.rounds}"
                else -> plan.title
            }
            val right = when {
                rest -> "then ${phase.round + 1} of ${plan.rounds}"
                phase != null && plan.rounds == 1 && plan.workS != null -> "of ${clock(plan.workS!!.toLong())}"
                else -> ""
            }
            Text(left, 34, ink)
            Text(right, 26, if (rest) Color(0xFF3E4A4D) else Dim, weight = FontWeight.SemiBold)
        }
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            // Time left counts to zero, so it shows the second that has begun; time rowed shows full ones.
            val down = phase == null || phase.ms != null
            Num(clock(if (down) (live.clockMs + 999) / 1000 else live.clockMs / 1000), u(172), color = ink)
        }
    }
}

@Composable
private fun Bar(plan: Plan, live: Live, rest: Boolean) {
    val phases = remember(plan) { plan.phases }
    val track = if (rest) Color(0xFFA6B2B0) else Color(0xFF3A4447)
    val fill = if (rest) Ink else Light
    Row(Modifier.fillMaxWidth().height(u(12)), Arrangement.spacedBy(if (phases.size > 20) u(1) else u(4)), Alignment.CenterVertically) {
        phases.forEachIndexed { i, phase ->
            val done = if (i < live.phaseIndex) 1f else if (i == live.phaseIndex) live.progress else 0f
            Spacer(
                Modifier.weight(phase.ms!!.toFloat()).height(if (phase.work) u(12) else u(4)).clip(RoundedCornerShape(u(3)))
                    .background(track).drawBehind { drawRect(fill, size = Size(size.width * done, size.height)) },
            )
        }
    }
}

@Composable
private fun HeartRate(bpm: Int?, zones: Zones, modifier: Modifier) {
    val zone = bpm?.let(zones::of)
    Row(
        modifier.fillMaxWidth().background(zone?.let { ZoneColors[it - 1] } ?: Color(0xFF1D2527)).padding(horizontal = u(20)),
        Arrangement.SpaceBetween, Alignment.CenterVertically,
    ) {
        val ink = if (bpm == null) Dim else Color(0xFF050A0B)
        Num(bpm?.toString() ?: "– –", if (bpm == null) u(60) else u(118), color = ink)
        Column(horizontalAlignment = Alignment.End) {
            Text(zone?.let { "Zone $it" } ?: "No heart\nrate", 36, ink, align = TextAlign.End)
            if (zone != null) Text("bpm", 22, ink)
        }
    }
}

@Composable
private fun Metrics(live: Live, unit: SpeedUnit, modifier: Modifier) = Column(modifier.padding(horizontal = u(20))) {
    Row(Modifier.weight(1.25f).fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Num(live.paceMs?.let { unit.show(it, tenths = false) } ?: if (unit == SpeedUnit.WATTS) "0" else "0:00", u(104), color = Light)
        val round = live.phase?.takeIf { !it.work }?.round
        Text(if (round != null) "${unit.label}\nround $round" else unit.label, 24, Dim, weight = FontWeight.SemiBold, align = TextAlign.End)
    }
    Spacer(Modifier.fillMaxWidth().height(u(1.5f)).background(Color(0xFF3A4447)))
    Row(Modifier.weight(1f).fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Unit((live.strokeRate ?: 0).toString(), "spm")
        Unit(live.meters.toString(), "m")
    }
}

@Composable
private fun Unit(value: String, unit: String) = Row(horizontalArrangement = Arrangement.spacedBy(u(8)), verticalAlignment = Alignment.Bottom) {
    Num(value, u(68), color = Light)
    Text(unit, 24, Dim, weight = FontWeight.SemiBold)
}

@Composable
private fun Tap(text: String, onClick: () -> Unit) = Box(
    Modifier.fillMaxSize().clip(RoundedCornerShape(u(16))).background(Raised).clickable(role = Role.Button, onClick = onClick),
    Alignment.Center,
) { Text(text, 21, Light, weight = FontWeight.SemiBold) }

/** One second, so a sweaty hand or a towel does not end the workout. */
@Composable
private fun HoldToEnd(onStop: () -> Unit) {
    val scope = rememberCoroutineScope()
    val held = remember { Animatable(0f) }
    Box(
        Modifier.fillMaxSize().clip(RoundedCornerShape(u(16))).background(Raised)
            .drawBehind { drawRect(Color(0xFF6E7C80), size = Size(size.width * held.value, size.height)) }
            .semantics {
                role = Role.Button
                onClick("End the workout") { onStop(); true }
            }
            .pointerInput(onStop) {
                awaitEachGesture {
                    awaitFirstDown()
                    val holding = scope.launch {
                        held.animateTo(1f, tween(1000, easing = LinearEasing))
                        onStop()
                    }
                    waitForUpOrCancellation()
                    holding.cancel()
                    scope.launch { held.snapTo(0f) }
                }
            },
        Alignment.Center,
    ) { Text("Hold to end", 21, Light, weight = FontWeight.SemiBold) }
}
