package io.github.simonmcschubert.workout.core

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

/**
 * How long each heart rate lasted, in ms per bpm. Average, maximum and zones all
 * follow from it, so old workouts adapt when the zone limits change.
 */
typealias Beats = Map<Int, Long>

val Beats.averageBpm: Int?
    get() = values.sum().takeIf { it > 0 }?.let { total -> (entries.sumOf { it.key * it.value }.toDouble() / total).roundToInt() }

val Beats.maxBpm: Int? get() = keys.maxOrNull()

/** The first bpm of zones 2 to 5. */
@Serializable
data class Zones(val starts: List<Int> = listOf(114, 133, 152, 171)) {
    init {
        require(valid(starts)) { "zone limits must rise" }
    }

    /** 1 to 5 */
    fun of(bpm: Int): Int = 1 + starts.count { bpm >= it }

    /** Milliseconds in zones 1 to 5. */
    fun times(beats: Beats): List<Long> = (1..5).map { zone -> beats.entries.filter { of(it.key) == zone }.sumOf { it.value } }

    companion object {
        fun valid(starts: List<Int>): Boolean =
            starts.size == 4 && starts.all { it in 40..230 } && starts.zipWithNext().all { (a, b) -> a < b }
    }
}

@Serializable
data class Round(
    val ms: Long,
    /** Null when the PM5 was not there to measure all of it. */
    val meters: Double? = null,
    val beats: Beats = emptyMap(),
    /** When it began, in ms since [Workout.startedAt]; null in workouts from before this was kept. */
    val at: Long? = null,
)

/** What the PM5 reports for each round or, in a single one, for every few minutes. */
@Serializable
data class Split(
    val number: Int,
    val ms: Long = 0,
    val meters: Int = 0,
    val restMeters: Int = 0,
    val strokeRate: Int = 0,
    val kcal: Int = 0,
    val watts: Int = 0,
    val dragFactor: Int = 0,
)

/** What the PM5 reports for the whole workout, without the rests. */
@Serializable
data class Totals(
    val strokeRate: Int,
    val dragFactor: Int,
    val kcal: Int? = null,
    val watts: Int? = null,
    val restMeters: Int? = null,
    /** The heart rate one minute after the end, if the PM5 had one. */
    val recoveryBpm: Int? = null,
)

/** One stroke as the PM5 measured it. Null is what it did not send. */
@Serializable
data class Stroke(
    /** In ms since [Workout.startedAt]. */
    val at: Long,
    /** The PM5 counts from 1 in each round. */
    val number: Int,
    val watts: Int? = null,
    val strokeRate: Int? = null,
    /** Millimeters per second. */
    val speed: Int? = null,
    val lengthCm: Int? = null,
    val driveMs: Int? = null,
    val recoveryMs: Int? = null,
    val distanceCm: Int? = null,
    /** Forces in tenths of a pound, work in tenths of a joule, as the PM5 sends them. */
    val peakForce: Int? = null,
    val averageForce: Int? = null,
    val work: Int? = null,
)

/**
 * The course of a workout. It is kept apart from the [Workout], because lists of
 * workouts do not need it and it is a hundred times larger.
 */
@Serializable
data class Trace(
    /** Every reading of the heart rate: bpm by ms since [Workout.startedAt]. */
    val heart: Map<Long, Int> = emptyMap(),
    /** Those in the rests included. */
    val strokes: List<Stroke> = emptyList(),
    /**
     * Who measured the heart rate: the name of the strap, without its serial number and empty if it
     * is not known, or [PM5] if only the rower received it. Null if there is none, and in older workouts.
     */
    val heartFrom: String? = null,
) {
    /** The strokes that count for the result. */
    fun strokesIn(round: Round): List<Stroke> = round.at?.let { at -> strokes.filter { it.at in at..at + round.ms } }.orEmpty()

    /** One minute after the end, the usual measure of how fast the heart recovers. */
    fun recoveryBpm(workout: Workout): Int? {
        val then = (workout.endMs ?: return null) + 60_000
        return heart.keys.filter { abs(it - then) <= 3000 }.minByOrNull { abs(it - then) }?.let(heart::get)
    }

    companion object {
        const val PM5 = "PM5"
    }
}

@Serializable
data class Workout(
    /** The tap on Start, in ms since 1970; also identifies the workout. */
    val startedAt: Long,
    val plan: Plan,
    /** The rounds that were started. */
    val rounds: List<Round>,
    /** Of the whole workout, rests included. */
    val beats: Beats = emptyMap(),
    /** False when there was no PM5, so the distance has to be typed in. */
    val pm5: Boolean = true,
    /** What the PM5 measured. */
    val measured: Int? = null,
    /** True when the connection was lost and [measured] may miss meters. */
    val gaps: Boolean = false,
    /** What the rower typed in instead. */
    val corrected: Int? = null,
    /** The round that was not rowed to its end; 0 for none. */
    val stoppedIn: Int = 0,
    val splits: List<Split> = emptyList(),
    val totals: Totals? = null,
) {
    /** From the first stroke to the end of the last round, in ms since [startedAt]. */
    val beginMs: Long? get() = rounds.firstOrNull()?.at
    val endMs: Long? get() = rounds.lastOrNull()?.let { last -> last.at?.let { it + last.ms } }

    val meters: Int? get() = corrected ?: measured
    val workMs: Long get() = rounds.sumOf { it.ms }
    val paceMs: Long? get() = meters?.takeIf { it > 0 }?.let { workMs * 500 / it }

    /** Fills in from [other], the same workout, what was not kept at first. */
    fun withDetailsOf(other: Workout) = copy(
        rounds = rounds.mapIndexed { i, round -> round.copy(at = round.at ?: other.rounds.getOrNull(i)?.at) },
        splits = splits.ifEmpty { other.splits },
        totals = totals ?: other.totals,
    )

    /** The entry for the workout log, in the syntax its checker expects. */
    fun logEntry(): String {
        val full = if (stoppedIn > 0) stoppedIn - 1 else rounds.size
        val interval = plan.rounds > 1 && full > 0
        val note = when {
            plan.rounds == 1 || stoppedIn == 0 -> plan.note
            else -> listOf(plan.note, "stopped in round $stoppedIn").filter { it.isNotEmpty() }.joinToString()
        }
        return listOfNotNull(
            "## Rowing Machine",
            if (interval) "$full rounds of ${duration(plan.workS!!)}" else rounded(workMs),
            if (interval) "with ${duration(plan.restS)} rest" else null,
            meters?.let { "$it m" },
            note.takeIf { it.isNotEmpty() }?.let { "note: $it" },
        ).joinToString("\n")
    }

    private fun rounded(ms: Long): String {
        val seconds = (ms / 1000.0).roundToInt()
        return if (seconds >= 60) "${(seconds / 60.0).roundToInt()} min" else "${seconds.coerceAtLeast(1)} sec"
    }
}
