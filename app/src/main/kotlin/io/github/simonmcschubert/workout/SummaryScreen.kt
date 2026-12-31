package io.github.simonmcschubert.workout

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.simonmcschubert.workout.core.Plan
import io.github.simonmcschubert.workout.core.Totals
import io.github.simonmcschubert.workout.core.Trace
import io.github.simonmcschubert.workout.core.Workout
import io.github.simonmcschubert.workout.core.SpeedUnit
import io.github.simonmcschubert.workout.core.Zones
import io.github.simonmcschubert.workout.core.averageBpm
import io.github.simonmcschubert.workout.core.clock
import io.github.simonmcschubert.workout.core.maxBpm
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

/** "Wed, 30 Dec 2026, 18:05" */
fun Workout.day(): String = at(DAY)

private fun Workout.at(format: DateTimeFormatter): String = format(startedAt, format)

/** "today, 18:05" or "Wed, 30 Dec 2026, 18:05" */
fun moment(ms: Long): String {
    val today = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate() == LocalDate.now()
    return format(ms, if (today) TODAY else DAY)
}

// Reading a pattern takes longer than using it, and the history needs two for each workout.
private val DAY = pattern("EEE, d MMM yyyy, HH:mm")
private val TODAY = pattern("'today', HH:mm")
private val WEEKDAY = pattern("EEE d")
private val MONTH = pattern("MMMM yyyy")

private fun pattern(text: String) = DateTimeFormatter.ofPattern(text, Locale.ENGLISH)

private fun format(ms: Long, format: DateTimeFormatter): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(format)

private enum class Open { MENU, DISTANCE, RAW_DATA, DELETE }

/** One workout, right after rowing or opened from the history. [inHealth] when Health Connect has it as it is now. */
@Composable
fun SummaryScreen(
    app: WorkoutApp,
    workout: Workout,
    zones: Zones,
    unit: SpeedUnit,
    onRawData: (() -> Unit)?,
    inHealth: Boolean,
    onHealth: () -> Unit,
    onSync: () -> Unit,
    fromHistory: Boolean,
    onClose: () -> Unit,
) {
    var open by remember { mutableStateOf<Open?>(null) }
    val entry = workout.logEntry()
    val trace by remember(workout.startedAt) { app.store.trace(workout.startedAt) }.collectAsState(null)
    // A corrected distance changes the entry, so it has to be copied again.
    var copied by remember(entry) { mutableStateOf(false) }

    Page(
        if (fromHistory) workout.plan.title else "Well rowed",
        onBack = if (fromHistory) onClose else null,
        action = { IconButton(Icons.More, "More") { open = Open.MENU } },
        foot = {
            BigButton(if (copied) "Copied" else "Copy log entry", Modifier.weight(1f), if (copied) Icons.Check else Icons.Copy, main = fromHistory) {
                app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Workout", entry))
                copied = true
            }
            if (!fromHistory) BigButton("Done", Modifier.weight(0.55f), onClick = onClose)
        },
    ) {
        Label(if (fromHistory) workout.day() else "${workout.plan.title}, ${workout.day()}", 16, Modifier.padding(bottom = 24.dp), color = Dim)
        val meters = workout.meters
        if (meters == null) {
            BigButton("Add distance", Modifier.fillMaxWidth(), Icons.Edit, main = false) { open = Open.DISTANCE }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
                Num(meters.toString(), 84.dp, Modifier.weight(1f, fill = false))
                Label("m", 30, weight = FontWeight.Bold)
            }
        }
        val hint = when {
            meters == null -> "Read the distance off the monitor and add it here."
            workout.corrected != null && workout.measured != null -> "Corrected. The PM5 measured ${workout.measured} m."
            workout.gaps && workout.corrected == null -> "The connection to the PM5 was lost. Compare this distance with the monitor."
            else -> null
        }
        if (hint != null) Hint(hint)

        Row(Modifier.fillMaxWidth().padding(top = 28.dp), Arrangement.SpaceBetween) {
            Fact(workout.paceMs?.let { unit.show(it) } ?: "–", unit.label)
            Fact(workout.beats.averageBpm?.toString() ?: "–", "avg bpm")
            Fact(workout.beats.maxBpm?.toString() ?: "–", "max bpm")
        }
        // Otherwise nobody notices that the row is missing in the health app.
        if (app.health.available && (app.health.state == HealthConnect.State.OFF || app.health.state == HealthConnect.State.FAILED)) {
            Box(Modifier.padding(top = 28.dp)) { Group({ HealthLink(app.health, onHealth) }) }
        }
        trace?.let { HeartCurve(workout, it, zones) }
        if (workout.rounds.size > 1) {
            Section("Rounds")
            Table { Rounds(workout, unit) }
        }
        if (workout.beats.isNotEmpty()) ZoneTimes(zones.times(workout.beats))
        workout.totals?.let { Pm5Results(it) }
        Section("Log entry")
        SelectionContainer(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Surface).padding(18.dp, 16.dp)) {
            BasicText(entry, style = TextStyle(Light, 16.sp, FontWeight.Medium, fontFamily = FontFamily.Monospace, lineHeight = 24.sp))
        }
    }

    val close = { open = null }
    when (open) {
        Open.MENU -> Sheet(workout.plan.title, close) { hide ->
            val measured = workout.measured?.let { "The PM5 measured $it m" }
            Action(if (workout.meters == null) "Add distance" else "Correct distance", measured, Icons.Edit) { hide { open = Open.DISTANCE } }
            Divider()
            if (app.health.available) {
                val title = "Sync to Health Connect"
                when {
                    trace == null -> Action(title, "Not possible: this workout has no recorded heart rate or strokes", Icons.Sync, null)
                    app.health.busy -> Action(title, "Syncing…", Icons.Sync, null)
                    app.health.state == HealthConnect.State.OFF -> Action(title, "It is off. Next, Android asks for access.", Icons.Sync) { hide(onHealth) }
                    inHealth -> Action("Sync again", "Already in Health Connect. This replaces it.", Icons.Sync) { hide(onSync) }
                    else -> Action(title, null, Icons.Sync) { hide(onSync) }
                }
                Divider()
            }
            if (onRawData != null) {
                Action("Save raw data", "Everything the PM5 and strap sent, to find errors", Icons.Save) { hide { open = Open.RAW_DATA } }
                Divider()
            }
            Action("Delete workout", null, Icons.Delete) { hide { open = Open.DELETE } }
            SheetButtons("Cancel", { hide {} })
        }
        Open.DISTANCE -> DistanceSheet(workout.meters, close) { meters ->
            app.scope.launch {
                app.store.correct(workout.startedAt, meters.takeIf { it != workout.measured })
                app.syncHealth()
            }
        }
        Open.RAW_DATA -> Ask(
            "Save raw data",
            "A text file with everything the PM5 and strap sent during this workout. You only need it to look for errors. " +
                "It holds your heart rate and the serial number of the monitor.\n\nNext, Android asks where to put it.",
            "Choose folder", close,
        ) { onRawData?.invoke() }
        Open.DELETE -> Ask(
            "Delete this workout?", "${workout.plan.title}, ${workout.day()}. It can't be brought back.", "Delete", close, "Keep",
        ) {
            app.delete(workout)
            onClose()
        }
        null -> {}
    }
}

@Composable
private fun DistanceSheet(meters: Int?, onClose: () -> Unit, onSave: (Int) -> Unit) =
    Sheet(if (meters == null) "Add distance" else "Correct distance", onClose) { close ->
        val start = meters?.toString().orEmpty()
        val field = rememberTextFieldState(start, TextRange(0, start.length))
        val focus = remember { FocusRequester() }
        fun save() {
            val typed = field.text.toString().toIntOrNull()?.takeIf { it > 0 } ?: return
            close { onSave(typed) }
        }
        LaunchedEffect(Unit) { focus.requestFocus() }
        Label("In meters, as the monitor shows it.", 17, color = Dim)
        BasicTextField(
            field, Modifier.padding(top = 16.dp).fillMaxWidth().focusRequester(focus).semantics { contentDescription = "Distance in meters" },
            textStyle = TextStyle(Light, 44.sp, FontWeight.Bold, fontFeatureSettings = "tnum"),
            lineLimits = TextFieldLineLimits.SingleLine,
            cursorBrush = SolidColor(Light),
            inputTransformation = { if (length > 6 || asCharSequence().any { it !in '0'..'9' }) revertAllChanges() },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            onKeyboardAction = { save() },
            decorator = { inner ->
                Box(
                    Modifier.border(2.dp, Light, RoundedCornerShape(14.dp)).heightIn(min = 84.dp).padding(horizontal = 16.dp),
                    Alignment.CenterStart,
                ) { inner() }
            },
        )
        SheetButtons("Cancel", { close {} }, "Save", ::save)
    }

@Composable
private fun Pm5Results(totals: Totals) {
    Section("Measured by the PM5")
    Group(
        *listOfNotNull(
            totals.watts?.let { "Average power" to "$it W" },
            "Stroke rate" to "${totals.strokeRate} /min",
            totals.kcal?.let { "Calories" to "$it kcal" },
            "Drag factor" to "${totals.dragFactor}",
            totals.restMeters?.takeIf { it > 0 }?.let { "Rowed in the rests" to "$it m" },
        ).map<Pair<String, String>, @Composable () -> Unit> { (name, value) ->
            {
                Row(Modifier.fillMaxWidth().padding(18.dp, 12.dp), Arrangement.SpaceBetween) {
                    Label(name, 17, color = Dim)
                    Label(value, 17, weight = FontWeight.Bold)
                }
            }
        }.toTypedArray(),
    )
}

/** Every reading from the first stroke to the last one after the end, in the colors of the zones. The rests are light. */
@Composable
private fun HeartCurve(workout: Workout, trace: Trace, zones: Zones) {
    val begin = workout.beginMs ?: return
    val end = workout.endMs ?: return
    val readings = remember(trace, begin) { trace.heart.filterKeys { it >= begin }.toSortedMap().toList() }
    if (readings.size < 2) return
    val last = maxOf(end, readings.last().first)
    val low = readings.minOf { it.second }
    val high = readings.maxOf { it.second }
    Section("Heart rate")
    Canvas(
        // Drawn once into a layer of its own: it is thousands of lines, and scrolling would draw them for every frame.
        Modifier.fillMaxWidth().height(150.dp).graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).clip(RoundedCornerShape(18.dp)).background(Surface)
            .semantics { contentDescription = "Heart rate during the workout, from $low to $high bpm" },
    ) {
        val edge = 14.dp.toPx()
        fun x(ms: Long) = (ms - begin).toFloat() / (last - begin) * size.width
        fun y(bpm: Int) = size.height - edge - (bpm - low).toFloat() / (high - low).coerceAtLeast(1) * (size.height - 2 * edge)
        val rests = workout.rounds.mapIndexedNotNull { i, round -> round.at?.let { it + round.ms to (workout.rounds.getOrNull(i + 1)?.at ?: last) } }
        for ((from, to) in rests) if (to > from) drawRect(Raised, Offset(x(from), 0f), Size(x(to) - x(from), size.height))
        readings.zipWithNext { (t1, a), (t2, b) ->
            // Without readings there is no line.
            if (t2 - t1 <= GAP_MS) drawLine(ZoneColors[zones.of(b) - 1], Offset(x(t1), y(a)), Offset(x(t2), y(b)), 2.5.dp.toPx(), StrokeCap.Round)
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceBetween) {
        Label("$low to $high bpm", 15, color = Dim)
        trace.recoveryBpm(workout)?.let { Label("$it bpm one minute after", 15, color = Dim) }
    }
}

private const val GAP_MS = 5000L

@Composable
private fun Fact(value: String, unit: String) = Column {
    Num(value, 36.dp)
    Label(unit, 15, Modifier.padding(top = 6.dp), color = Dim)
}

@Composable
private fun Rounds(workout: Workout, unit: SpeedUnit) {
    val distance = workout.pm5
    Column(Modifier.fillMaxWidth()) {
        @Composable
        fun Cells(cells: List<String>, header: Boolean) = Row(Modifier.fillMaxWidth().padding(vertical = if (header) 3.dp else 9.dp)) {
            cells.forEachIndexed { i, text ->
                Label(
                    text, if (header) 15 else 18, Modifier.weight(if (i == 0) 0.8f else 1f), if (header) FontWeight.Normal else FontWeight.SemiBold,
                    if (header) Dim else Light, if (i == 0) TextAlign.Start else TextAlign.End,
                )
            }
        }
        Cells(listOfNotNull("Round", "Meters".takeIf { distance }, unit.title.takeIf { distance }, "Avg bpm", "Max"), true)
        workout.rounds.forEachIndexed { i, round ->
            Divider()
            val meters = round.meters
            Cells(
                listOfNotNull(
                    "${i + 1}",
                    (meters?.let { "${it.toInt()}" } ?: "–").takeIf { distance },
                    (meters?.takeIf { it > 0 }?.let { unit.show((round.ms * 500 / it).toLong()) } ?: "–").takeIf { distance },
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
    Section("Time in heart rate zones")
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).height(28.dp), Arrangement.spacedBy(3.dp)) {
        for ((i, ms) in used) Spacer(Modifier.weight(ms.toFloat()).height(28.dp).clip(RoundedCornerShape(4.dp)).background(ZoneColors[i]))
    }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        for ((i, ms) in used) Column {
            Label("Zone ${i + 1}", 15, color = Dim)
            Label(clock(ms / 1000), 18, weight = FontWeight.Bold)
        }
    }
}

/** One line per workout, in a card per month. Those in [notSynced] say so; the others need no mark. */
@Composable
fun HistoryScreen(
    workouts: List<Workout>?,
    notSynced: Set<Long>,
    unit: SpeedUnit,
    list: LazyListState,
    onOpen: (Workout) -> Unit,
    onStart: () -> Unit,
) = Page("History", scrolls = false) {
    if (workouts == null) return@Page
    if (workouts.isEmpty()) {
        Column(Modifier.fillMaxWidth().padding(top = 80.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            PlanShape(Plan.BUILT_IN[0], 64.dp, Modifier.width(130.dp))
            Label("No workouts yet", 22, Modifier.padding(top = 24.dp, bottom = 6.dp), FontWeight.Bold)
            Label("Your first row appears here as soon as you finish it.", 17, color = Dim, align = TextAlign.Center)
            SmallButton("Choose a workout", Modifier.padding(top = 22.dp), main = true, onClick = onStart)
        }
        return@Page
    }
    HistoryCells(listOf("Date", "Workout", "Meters", unit.title), Modifier.padding(horizontal = 16.dp, vertical = 6.dp), header = true)
    val months = remember(workouts) { workouts.groupBy { it.at(MONTH) } }
    LazyColumn(state = list) {
        for ((month, rows) in months) {
            item(month) { Section(month, first = month == months.keys.first()) }
            itemsIndexed(rows, { _, workout -> workout.startedAt }) { i, workout ->
                val top = if (i == 0) 18.dp else 0.dp
                val bottom = if (i == rows.lastIndex) 18.dp else 0.dp
                Column(Modifier.clip(RoundedCornerShape(top, top, bottom, bottom)).background(Surface)) {
                    if (i > 0) Divider()
                    Column(
                        Modifier.clickable(role = Role.Button) { onOpen(workout) }.fillMaxWidth().heightIn(min = 58.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                        Arrangement.Center,
                    ) {
                        HistoryCells(
                            listOf(
                                workout.at(WEEKDAY), workout.plan.title, workout.meters?.toString() ?: "–",
                                workout.paceMs?.let { unit.show(it, tenths = false) } ?: "–",
                            ),
                        )
                        if (workout.startedAt in notSynced) Label("Not synced to Health Connect", 14, color = Dim)
                    }
                }
            }
        }
        item { Spacer(Modifier.height(20.dp)) }
    }
}

@Composable
private fun HistoryCells(cells: List<String>, modifier: Modifier = Modifier, header: Boolean = false) = Table {
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        cells.forEachIndexed { i, text ->
            Label(
                text, if (header) 14 else 17, Modifier.weight(listOf(0.95f, 1.55f, 0.95f, 0.9f)[i]),
                if (!header && (i == 1 || i == 2)) FontWeight.Bold else FontWeight.Normal,
                if (header || i == 0 || i == 3) Dim else Light, if (i < 2) TextAlign.Start else TextAlign.End, lines = 1,
            )
        }
    }
}
