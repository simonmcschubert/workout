package io.github.simonmcschubert.workout.core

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
)

@Serializable
data class Workout(
    /** Milliseconds since 1970; also identifies the workout. */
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
) {
    val meters: Int? get() = corrected ?: measured
    val workMs: Long get() = rounds.sumOf { it.ms }
    val paceMs: Long? get() = meters?.takeIf { it > 0 }?.let { workMs * 500 / it }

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
