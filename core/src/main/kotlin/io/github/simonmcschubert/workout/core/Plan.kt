package io.github.simonmcschubert.workout.core

import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

/** A workout to choose from. The limits are those of the PM5, so it accepts every plan. */
@Serializable
data class Plan(
    val id: String,
    val rounds: Int = 1,
    /** Seconds of work per round; null for a free row that ends when the rower stops. */
    val workS: Int? = null,
    val restS: Int = 0,
    /** Goes into the log entry. */
    val note: String = "",
    val name: String = "",
) {
    init {
        require(rounds in 1..MAX_ROUNDS && (workS == null || workS in WORK_S)) { "impossible plan" }
        require(if (rounds > 1) workS != null && restS in REST_S else restS == 0) { "impossible rest" }
    }

    val title: String
        get() = when {
            name.isNotEmpty() -> name
            workS == null -> "Free row"
            rounds > 1 -> "$rounds × ${duration(workS)}"
            else -> duration(workS)
        }

    /** Including the rests; none after the last round. */
    val totalS: Int? get() = workS?.let { rounds * it + (rounds - 1) * restS }

    val phases: List<Phase>
        get() = (1..rounds).flatMap { round ->
            val work = Phase(true, round, workS?.let { it * 1000L })
            if (round < rounds) listOf(work, Phase(false, round, restS * 1000L)) else listOf(work)
        }

    companion object {
        const val MAX_ROUNDS = 50
        val WORK_S = 20..5 * 3600
        val REST_S = 10..9 * 60 + 55

        /** The id from when it was called "Zone 2", so that it stays the chosen one. */
        const val STEADY = "zone2"

        /** Minutes to choose from for [STEADY], in steps of [STEADY_STEP]. */
        val STEADY_MIN = 5..120
        const val STEADY_STEP = 5

        val BUILT_IN = listOf(
            Plan("4x4", 4, 240, 180, "VO2max"),
            Plan("4x3", 4, 180, 180, "VO2max"),
            // The workout log calls these rows "Zone 2".
            Plan(STEADY, 1, 25 * 60, note = "Zone 2", name = "Steady"),
            Plan("free"),
        )
    }
}

/** [ms] is null when the phase has no planned end. */
data class Phase(val work: Boolean, val round: Int, val ms: Long?)

/** "4 min" or "90 sec", the two forms the workout log knows. */
fun duration(seconds: Int): String = if (seconds % 60 == 0) "${seconds / 60} min" else "$seconds sec"

/** "4:05", also above an hour, as the PM5 shows long times: "62:30". */
fun clock(seconds: Long): String = "%d:%02d".format(seconds / 60, seconds % 60)

/** How the app shows the speed of the boat. Stored is always the pace. */
@Serializable
enum class SpeedUnit(val title: String) {
    WATTS("Watts"),
    PACE("/500 m");

    /** As it stands behind a number. */
    val label: String get() = title.lowercase()

    /** [tenths] only counts for the pace; watts are always whole. */
    fun show(msPer500: Long, tenths: Boolean = true): String = when {
        this == WATTS -> watts(msPer500).toString()
        tenths -> pace(msPer500)
        else -> clock((msPer500 + 500) / 1000)
    }
}

/** Concept2's formula, which the PM5 uses too, also for averages. */
fun watts(msPer500: Long): Int = (2.8 / (msPer500 / 500_000.0).pow(3)).roundToInt()

/** "1:49.8" */
fun pace(msPer500: Long): String {
    val tenths = (msPer500 + 50) / 100
    return "%d:%02d.%d".format(tenths / 600, tenths % 600 / 10, tenths % 10)
}
