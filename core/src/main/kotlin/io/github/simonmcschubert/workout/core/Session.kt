package io.github.simonmcschubert.workout.core

import kotlin.math.abs

/** What the devices report while a workout runs. */
sealed interface Signal {
    data class General(val status: GeneralStatus) : Signal
    data class Additional(val status: AdditionalStatus) : Signal
    data class Interval(val result: IntervalResult) : Signal
    data class End(val summary: EndSummary) : Signal
    data class Strap(val rate: HeartRate) : Signal
    data class Monitor(val connected: Boolean) : Signal

    companion object {
        /** Reads a packet of the PM5; null for one that no workout needs. */
        fun parse(id: Int, bytes: ByteArray): Signal? = when (id) {
            Pm5.GENERAL_STATUS -> GeneralStatus.parse(bytes)?.let(::General)
            Pm5.ADDITIONAL_STATUS -> AdditionalStatus.parse(bytes)?.let(::Additional)
            Pm5.INTERVAL -> IntervalResult.parse(bytes)?.let(::Interval)
            Pm5.SUMMARY -> EndSummary.parse(bytes)?.let(::End)
            else -> null
        }
    }
}

enum class Mode {
    /** The PM5 has taken the plan. It leads, the app follows. */
    PM5_LEADS,

    /** The PM5 did not take the plan. The app keeps the time, the PM5 only measures. */
    APP_LEADS,

    /** No PM5: time and heart rate only. */
    ALONE,
}

enum class Cue { TICK, CHANGE }

/** What the live screen shows. */
data class Live(
    val mode: Mode,
    val stage: Stage,
    /** Null before the first stroke. */
    val phase: Phase?,
    val phaseIndex: Int,
    /** Time left, or time rowed when the phase has no planned end. */
    val clockMs: Long,
    /** 0 to 1 */
    val progress: Float,
    val bpm: Int?,
    /** While resting, the average of the round before. */
    val paceMs: Long?,
    val strokeRate: Int?,
    val meters: Int,
    val lost: Boolean,
) {
    enum class Stage { READY, RUNNING, ENDING, DONE }
}

/**
 * One workout from start to finish. All times are milliseconds of one steady
 * clock. Call [tick] several times a second and [receive] for each signal.
 */
class Session(val plan: Plan, val mode: Mode, private val startedAt: Long, now: Long) {
    private class RoundData {
        var ms = 0L
        var measuredDm = 0
        var gap = false
        var result: Int? = null
        val beats = mutableMapOf<Int, Long>()
    }

    private class Timed<T>(val value: T, val at: Long)

    private val phases = plan.phases
    private val rounds = mutableListOf<RoundData>()
    private val beats = mutableMapOf<Int, Long>()
    private val cues = mutableListOf<Cue>()

    var stage = Live.Stage.READY
        private set
    private var index = -1
    private var phaseStart = 0L
    private val countdownEnd = now + COUNTDOWN_MS
    private var lastTick = now
    private var endingSince = 0L

    /** The round that was cut short, or 0. */
    private var stoppedIn = 0

    private var connected = mode != Mode.ALONE
    private var general: Timed<GeneralStatus>? = null
    private var additional: Timed<AdditionalStatus>? = null
    private var strap: Timed<Int>? = null
    private var end: Timed<EndSummary>? = null

    /** Round by interval number of the PM5: it sends a result again when the rest is over. */
    private val resultRounds = mutableMapOf<Int, RoundData>()

    // The distance counter of the PM5 may start again with each interval or go on.
    private var counterDm: Int? = null
    private var counterRestarts = false

    /** The phase at the last status packet; -1 before the first. */
    private var seenIndex = -1

    /** What the PM5's clock showed when the phase began. */
    private var clockBase: Long? = null

    private val phase get() = phases[index]

    /** The sounds due since the last call. */
    fun takeCues(): List<Cue> = cues.toList().also { cues.clear() }

    fun receive(signal: Signal, now: Long) {
        if (stage == Live.Stage.DONE) return
        when (signal) {
            is Signal.Strap -> if (signal.rate.contact != false && signal.rate.bpm > 0) strap = Timed(signal.rate.bpm, now)
            is Signal.Additional -> if (mode != Mode.ALONE || signal.status.heartRate != null) {
                additional = Timed(signal.status, now)
                followRest(signal.status, now)
            }
            is Signal.General -> if (mode != Mode.ALONE) general(signal.status, now)
            is Signal.Interval -> if (mode == Mode.PM5_LEADS && plan.rounds > 1) result(signal.result)
            is Signal.End -> end = Timed(signal.summary, now)
            is Signal.Monitor -> if (mode != Mode.ALONE) connected = signal.connected
        }
    }

    fun tick(now: Long) {
        val last = lastTick
        lastTick = now
        when (stage) {
            Live.Stage.READY -> if (mode == Mode.ALONE) {
                beep(countdownEnd, last, now)
                if (now >= countdownEnd) enter(0, countdownEnd)
            }
            Live.Stage.RUNNING -> {
                countBeats(last, now)
                val ends = phase.ms?.let { phaseStart + it }
                if (ends != null) beep(ends, last, now)
                advance(now)
                keepTime(now)
            }
            Live.Stage.ENDING -> {
                val complete = end != null && (plan.rounds == 1 || mode != Mode.PM5_LEADS || rounds.last().result != null)
                if (complete || now - endingSince >= RESULTS_MS) stage = Live.Stage.DONE
            }
            Live.Stage.DONE -> Unit
        }
    }

    /** Ends the workout early. Results of the PM5 may still follow, so go on with [tick]. */
    fun stop(now: Long) {
        when (stage) {
            Live.Stage.READY -> stage = Live.Stage.DONE
            Live.Stage.RUNNING -> finish(now, completed = false)
            else -> Unit
        }
    }

    private fun enter(next: Int, at: Long) {
        // The app may skip a phase when it finds the PM5 further on.
        for (i in (index + 1)..next) if (phases[i].work && phases[i].round > rounds.size) rounds += RoundData()
        index = next
        phaseStart = at
        clockBase = null
        stage = Live.Stage.RUNNING
        cues += Cue.CHANGE
    }

    private fun finish(now: Long, completed: Boolean) {
        keepTime(now)
        if (completed) phase.ms?.let { rounds.last().ms = it }
        // The PM5 may still send the final heart rate of the workout before.
        end = end?.takeIf { now - it.at < RESULTS_MS }
        // A free row has no planned end, so it cannot be cut short.
        if (!completed && phase.work && phase.ms != null) stoppedIn = phase.round
        endingSince = now
        cues += Cue.CHANGE
        val results = connected && (mode == Mode.PM5_LEADS || mode == Mode.APP_LEADS && plan.rounds == 1)
        stage = if (results) Live.Stage.ENDING else Live.Stage.DONE
    }

    private fun beep(ends: Long, last: Long, now: Long) {
        if ((1..3).any { ends - it * 1000 in (last + 1)..now }) cues += Cue.TICK
    }

    /** Whether the PM5 currently tells which phase it is in. */
    private fun follows(now: Long): Boolean {
        val status = general ?: return false
        return mode == Mode.PM5_LEADS && connected && now - status.at < FRESH_MS && !status.value.waiting
    }

    /** Moves on by the app's own clock when no PM5 leads. */
    private fun advance(now: Long) {
        while (stage == Live.Stage.RUNNING) {
            val ms = phase.ms ?: return
            // The PM5 says when a round ends. Past the last one the app only waits a moment for it.
            val patience = if (!follows(now)) 0 else if (index == phases.lastIndex) PATIENCE_MS else return
            if (now < phaseStart + ms + patience) return
            if (index == phases.lastIndex) finish(now, completed = true) else enter(index + 1, phaseStart + ms)
        }
    }

    private fun keepTime(now: Long) {
        if (index < 0 || stage != Live.Stage.RUNNING) return
        rounds.forEachIndexed { i, round -> if (i < phase.round - 1 || !phase.work) round.ms = plan.workS!! * 1000L }
        if (phase.work) rounds[phase.round - 1].ms = (now - phaseStart).coerceIn(0, phase.ms ?: Long.MAX_VALUE)
    }

    private fun countBeats(from: Long, now: Long) {
        val bpm = bpm(now) ?: return
        val ms = (now - from).coerceIn(0, FRESH_MS)
        beats.merge(bpm, ms, Long::plus)
        if (phase.work) rounds[phase.round - 1].beats.merge(bpm, ms, Long::plus)
    }

    /** The strap directly, otherwise what the PM5 receives from it. */
    private fun bpm(now: Long): Int? =
        strap?.takeIf { now - it.at < FRESH_MS }?.value
            ?: additional?.takeIf { now - it.at < FRESH_MS }?.value?.heartRate

    private fun general(status: GeneralStatus, now: Long) {
        val before = general
        general = Timed(status, now)
        if (stage == Live.Stage.ENDING) return
        if (index >= 0 && status.waiting) {
            // The PM5 was switched off and on, or shows its menu. The app goes on alone.
            rounds.last().gap = true
            return
        }
        if (mode == Mode.PM5_LEADS) follow(status, now) else startWithFirstMeters(status, now)
        if (index < 0) return
        measure(status, quiet = before != null && now - before.at > QUIET_MS)
        if (mode == Mode.PM5_LEADS && stage == Live.Stage.RUNNING) followClock(status, now)
        val over = status.ended && (mode == Mode.PM5_LEADS || plan.rounds == 1)
        if (over && stage == Live.Stage.RUNNING) {
            // Ended by itself, or by someone pressing Menu on the PM5?
            val left = phase.ms?.let { phaseStart + it - now } ?: 0
            finish(now, completed = index == phases.lastIndex && left < PATIENCE_MS)
        }
    }

    private fun startWithFirstMeters(status: GeneralStatus, now: Long) {
        if (index >= 0) return
        val seen = counterDm
        counterDm = status.distanceDm
        if (seen != null && status.distanceDm > seen && !status.ended) enter(0, now)
    }

    /** Takes over the phase the PM5 is in. */
    private fun follow(status: GeneralStatus, now: Long) {
        val work = if (status.working) true else if (status.resting) false else return
        if (index < 0) {
            if (work && status.elapsedMs > 0) enter(0, now - status.elapsedMs)
            return
        }
        if (phase.work == work) return
        // Usually the next phase. After a lost connection it is the closest one of that kind.
        var start = phaseStart - phases.take(index).sumOf { it.ms ?: 0 }
        var best = -1
        var bestStart = 0L
        var bestDistance = Long.MAX_VALUE
        phases.forEachIndexed { i, p ->
            val stop = start + (p.ms ?: 0)
            val distance = if (now < start) start - now else if (now > stop) now - stop else 0
            if (p.work == work && distance <= bestDistance) {
                best = i
                bestStart = start
                bestDistance = distance
            }
            start = stop
        }
        if (best >= 0) enter(best, if (best == index + 1) now else bestStart.coerceAtMost(now))
    }

    private fun measure(status: GeneralStatus, quiet: Boolean) {
        val counter = status.distanceDm
        val last = counterDm ?: 0
        val restarted = counter < last
        val seen = seenIndex
        counterDm = counter
        seenIndex = index
        if (restarted) counterRestarts = true
        val round = rounds[phase.round - 1]
        val new = if (restarted) counter else counter - last
        if (quiet && seen in 0 until index) {
            // Phases went by unseen. Rounds whose end was among them miss meters.
            val from = phases[seen].let { if (it.work) it.round else it.round + 1 }
            val until = if (phase.work) phase.round - 1 else phase.round
            for (i in from..until) rounds[i - 1].gap = true
            if (phase.work) {
                // A counter that restarts with each interval still knows this one.
                if (counterRestarts) round.measuredDm = counter else round.measuredDm += new
                round.gap = !counterRestarts && seen < index - 1
            }
            return
        }
        // The meters since the last packet belong to the round even if the rest has just begun.
        val wasWork = seen >= 0 && phases[seen].work
        if (phase.work || wasWork && !restarted) round.measuredDm += new
    }

    /** Keeps the shown time in step with the PM5 without jumping at every packet. */
    private fun followClock(status: GeneralStatus, now: Long) {
        if (!phase.work || !status.working) return
        val mine = now - phaseStart
        var base = clockBase
        if (base == null || status.elapsedMs < base) {
            // Per interval the clock is near zero here, otherwise it goes on from before.
            base = if (plan.rounds == 1 || status.elapsedMs <= mine + SLACK_MS) 0 else status.elapsedMs - mine
            clockBase = base
        }
        follow(status.elapsedMs - base, now, anyDistance = plan.rounds == 1)
    }

    private fun followRest(status: AdditionalStatus, now: Long) {
        if (mode != Mode.PM5_LEADS || stage != Live.Stage.RUNNING || phase.work || status.restTimeMs == 0L) return
        follow(phase.ms!! - status.restTimeMs, now, anyDistance = false)
    }

    private fun follow(elapsed: Long, now: Long, anyDistance: Boolean) {
        val off = abs(now - elapsed - phaseStart)
        if (off > JITTER_MS && (anyDistance || off <= SLACK_MS)) phaseStart = now - elapsed
    }

    private fun result(result: IntervalResult) {
        val round = resultRounds[result.number] ?: listOf(result.number, result.number + 1)
            .mapNotNull { rounds.getOrNull(it - 1) }
            .filter { it !in resultRounds.values }
            .firstOrNull { it.gap || abs(it.measuredDm / 10.0 - result.meters) <= RESULT_METERS }
            ?: return
        resultRounds[result.number] = round
        round.result = result.meters
    }

    fun live(now: Long): Live {
        val running = index >= 0
        val ms = if (running) phase.ms else null
        val elapsed = (if (running) now - phaseStart else 0).coerceAtLeast(0)
        val clock = when {
            !running && mode == Mode.ALONE -> countdownEnd - now
            !running -> phases[0].ms ?: 0
            ms != null -> ms - elapsed
            else -> elapsed
        }
        val lost = mode != Mode.ALONE && !connected
        val status = additional?.takeIf { !lost && now - it.at < FRESH_MS }?.value
        val pace = if (running && !phase.work) {
            rounds[phase.round - 1].let { r -> meters(r)?.takeIf { it > 0 }?.let { (r.ms * 500 / it).toLong() } }
        } else {
            status?.paceMs?.takeIf { it > 0 }
        }
        return Live(
            mode = mode,
            stage = stage,
            phase = if (running) phase else null,
            phaseIndex = index,
            clockMs = clock.coerceAtLeast(0),
            progress = if (ms != null) (elapsed.toFloat() / ms).coerceIn(0f, 1f) else 0f,
            bpm = bpm(now),
            paceMs = pace,
            strokeRate = status?.strokeRate,
            meters = rounds.sumOf { it.result?.times(10) ?: it.measuredDm } / 10,
            lost = lost,
        )
    }

    private fun meters(round: RoundData): Double? = round.result?.toDouble() ?: if (round.gap) null else round.measuredDm / 10.0

    /** The workout so far, or null when nothing was rowed yet. */
    fun workout(): Workout? {
        if (rounds.isEmpty()) return null
        val total = total()
        val each = rounds.map(::meters)
        val missing = each.count { it == null }
        val open = if (missing == 1 && total.second) (total.first - each.sumOf { it ?: 0.0 }).coerceAtLeast(0.0) else null
        return Workout(
            startedAt = startedAt,
            plan = plan,
            rounds = rounds.mapIndexed { i, r ->
                Round(r.ms, if (mode == Mode.ALONE) null else each[i] ?: open, r.beats.toMap())
            },
            beats = beats.toMap(),
            pm5 = mode != Mode.ALONE,
            measured = if (mode == Mode.ALONE) null else total.first,
            gaps = mode != Mode.ALONE && !total.second,
            stoppedIn = if (stage == Live.Stage.RUNNING && phase.work && phase.ms != null) phase.round else stoppedIn,
        )
    }

    /** Meters, and whether they are complete. */
    private fun total(): Pair<Int, Boolean> {
        val each = rounds.map(::meters)
        val sum = each.sumOf { it ?: 0.0 }
        val complete = null !in each && (connected || stage == Live.Stage.RUNNING)
        val end = end?.takeIf { mode == Mode.PM5_LEADS || plan.rounds == 1 }?.let { it.value.distanceDm / 10.0 }
        // The PM5's own total counts, unless it holds something else, such as meters rowed in the rest.
        val room = 1 + rounds.sumOf { if (it.result != null) 1.0 else 3.0 }
        if (end != null && (if (complete) abs(end - sum) <= room else end >= sum - room)) return end.toInt() to true
        return sum.toInt() to complete
    }

    private companion object {
        const val COUNTDOWN_MS = 5000L

        /** Older values no longer count as current. */
        const val FRESH_MS = 5000L

        /** A gap between status packets, which normally come four times a second. */
        const val QUIET_MS = 1500L

        /** How long the PM5 gets to send its results. */
        const val RESULTS_MS = 3000L
        const val PATIENCE_MS = 4000L

        /** The clocks of app and PM5 may differ by this much within an interval. */
        const val SLACK_MS = 1500L
        const val JITTER_MS = 300L
        const val RESULT_METERS = 6.0
    }
}
