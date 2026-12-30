package io.github.simonmcschubert.workout

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.simonmcschubert.workout.core.Workout
import io.github.simonmcschubert.workout.core.Zones
import io.github.simonmcschubert.workout.core.averageBpm
import io.github.simonmcschubert.workout.core.clock
import io.github.simonmcschubert.workout.core.maxBpm
import io.github.simonmcschubert.workout.core.pace
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

/** "Wed, 30 Dec 2026, 18:05" */
fun Workout.day(): String =
    Instant.ofEpochMilli(startedAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("EEE, d MMM yyyy, HH:mm", Locale.ENGLISH))

@Composable
fun SummaryScreen(app: WorkoutApp, workout: Workout, zones: Zones, rawData: Boolean, onRawData: () -> Unit, onClose: () -> Unit) {
    var editing by remember { mutableStateOf(workout.meters == null) }
    var copied by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }

    Page(
        foot = {
            BigButton(if (copied) "Copied. Done" else "Copy log entry", Modifier.padding(top = 10.dp)) {
                if (copied) return@BigButton onClose()
                val clipboard = app.getSystemService(ClipboardManager::class.java)
                clipboard.setPrimaryClip(ClipData.newPlainText("Workout", workout.logEntry()))
                copied = true
            }
        },
    ) {
        Label(workout.plan.title, 28, weight = FontWeight.Bold)
        Label(workout.day(), 18, Modifier.padding(bottom = 20.dp), color = Muted)
        if (editing) {
            DistanceField(workout.meters) { meters ->
                app.scope.launch { app.store.save(workout.copy(corrected = meters.takeIf { it != workout.measured })) }
                editing = false
                copied = false
            }
        } else {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.Bottom) {
                Row(Modifier.weight(1f), Arrangement.spacedBy(8.dp), Alignment.Bottom) {
                    Num(workout.meters.toString(), 80.dp, Modifier.weight(1f, fill = false))
                    Label("m", 32, weight = FontWeight.Bold)
                }
                TextButton("Correct") { editing = true }
            }
        }
        val hint = when {
            !workout.pm5 && workout.meters == null -> "Read the distance off the monitor."
            workout.corrected != null && workout.measured != null -> "Corrected. Measured: ${workout.measured} m"
            workout.gaps && workout.corrected == null -> "The connection to the PM5 was lost. Compare this distance with the monitor."
            else -> null
        }
        if (hint != null) Label(hint, 17, Modifier.padding(top = 10.dp), color = Muted)

        Row(Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 16.dp), Arrangement.SpaceBetween) {
            Fact(workout.paceMs?.let(::pace) ?: "–", "/500 m")
            Fact(workout.beats.averageBpm?.toString() ?: "–", "avg bpm")
            Fact(workout.beats.maxBpm?.toString() ?: "–", "max bpm")
        }
        if (workout.rounds.size > 1) Rounds(workout)
        if (workout.beats.isNotEmpty()) ZoneTimes(zones.times(workout.beats))
        SelectionContainer(Modifier.padding(top = 16.dp)) {
            Card {
                BasicText(
                    workout.logEntry(), style = TextStyle(Ink, 17.sp, FontWeight.Medium, fontFamily = FontFamily.Monospace, lineHeight = 25.sp),
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceBetween) {
            if (rawData) TextButton("Save raw data", onClick = onRawData)
            if (!deleting) TextButton("Delete workout") { deleting = true }
        }
        if (deleting) {
            Label("Delete this workout for good?", 18, Modifier.padding(vertical = 8.dp), FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SmallButton("Delete") {
                    app.scope.launch { app.store.delete(workout) }
                    onClose()
                }
                TextButton("Keep") { deleting = false }
            }
        }
    }
}

@Composable
private fun DistanceField(meters: Int?, onSave: (Int) -> Unit) {
    val start = meters?.toString().orEmpty()
    val field = rememberTextFieldState(start, TextRange(0, start.length))
    val focus = remember { FocusRequester() }
    fun save() {
        field.text.toString().toIntOrNull()?.takeIf { it > 0 }?.let(onSave)
    }
    // Correcting starts with the keyboard; an empty field first shows what it is for.
    LaunchedEffect(Unit) { if (meters != null) focus.requestFocus() }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        BasicTextField(
            field, Modifier.weight(1f).focusRequester(focus),
            textStyle = TextStyle(Ink, 44.sp, FontWeight.Bold, fontFeatureSettings = "tnum"),
            lineLimits = TextFieldLineLimits.SingleLine,
            inputTransformation = { if (length > 6 || asCharSequence().any { it !in '0'..'9' }) revertAllChanges() },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            onKeyboardAction = { save() },
            decorator = { inner ->
                Box(
                    Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White).border(2.dp, Ink, RoundedCornerShape(12.dp))
                        .heightIn(min = 80.dp).padding(horizontal = 14.dp),
                    Alignment.CenterStart,
                ) {
                    if (field.text.isEmpty()) Label("Distance in m", 24, color = Muted)
                    inner()
                }
            },
        )
        SmallButton("Save", Modifier.heightIn(min = 80.dp), ::save)
    }
}

@Composable
private fun Fact(value: String, unit: String) = Column {
    Num(value, 38.dp)
    Label(unit, 17, Modifier.padding(top = 6.dp), color = Muted)
}

@Composable
private fun Rounds(workout: Workout) {
    val distance = workout.pm5
    Column(Modifier.fillMaxWidth()) {
        @Composable
        fun Cells(cells: List<String>, header: Boolean) = Row(Modifier.fillMaxWidth().padding(vertical = if (header) 3.dp else 6.dp)) {
            cells.forEachIndexed { i, text ->
                Label(
                    text, if (header) 16 else 20, Modifier.weight(if (i == 0) 0.8f else 1f), if (header) FontWeight.Normal else FontWeight.SemiBold,
                    if (header) Muted else Ink, if (i == 0) TextAlign.Start else TextAlign.End,
                )
            }
        }
        Cells(listOfNotNull("Round", "Meters".takeIf { distance }, "/500 m".takeIf { distance }, "Avg", "Max"), true)
        workout.rounds.forEachIndexed { i, round ->
            Spacer(Modifier.fillMaxWidth().height(1.5.dp).background(Line))
            val meters = round.meters
            Cells(
                listOfNotNull(
                    "${i + 1}",
                    (meters?.let { "${it.toInt()}" } ?: "–").takeIf { distance },
                    (meters?.takeIf { it > 0 }?.let { pace((round.ms * 500 / it).toLong()) } ?: "–").takeIf { distance },
                    round.beats.averageBpm?.toString() ?: "–",
                    round.beats.maxBpm?.toString() ?: "–",
                ),
                false,
            )
        }
    }
}

@Composable
private fun ZoneTimes(times: List<Long>) {
    val used = times.withIndex().filter { it.value >= 1000 }
    if (used.isEmpty()) return
    Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp).height(28.dp), Arrangement.spacedBy(3.dp)) {
        for ((i, ms) in used) Spacer(Modifier.weight(ms.toFloat()).height(28.dp).clip(RoundedCornerShape(4.dp)).background(ZoneColors[i]))
    }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        for ((i, ms) in used) Column {
            Label("Zone ${i + 1}", 16, color = Muted)
            Label(clock(ms / 1000), 19, weight = FontWeight.Bold)
        }
    }
}

@Composable
fun HistoryScreen(workouts: List<Workout>?, onOpen: (Workout) -> Unit, onBack: () -> Unit) = Page {
    Title("History", onBack)
    if (workouts?.isEmpty() == true) Label("Your workouts appear here.", 18, color = Muted)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (workout in workouts.orEmpty()) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White).clickable { onOpen(workout) }.padding(18.dp, 12.dp),
                Arrangement.SpaceBetween, Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Label(workout.plan.title, 22, weight = FontWeight.Bold)
                    Label(workout.day(), 16, color = Muted)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Label(workout.meters?.let { "$it m" } ?: "– m", 20, weight = FontWeight.Bold)
                    workout.paceMs?.let { Label(pace(it), 16, color = Muted) }
                }
            }
        }
    }
}
