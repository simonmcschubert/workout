package io.github.simonmcschubert.workout.core

import kotlin.math.abs

/** What the devices report while a workout runs. */
sealed interface Signal {
    data class General(val status: GeneralStatus) : Signal
    data class Additional(val status: AdditionalStatus) : Signal
    data class Stroke(val data: StrokeData) : Signal
    data class Power(val data: StrokePower) : Signal
    data class Interval(val result: IntervalResult) : Signal
    data class IntervalMore(val result: IntervalExtra) : Signal
    data class End(val summary: EndSummary) : Signal
    data class EndMore(val summary: EndExtra) : Signal
    /** [name]: what the strap calls itself, empty if that is not known. */
    data class Strap(val rate: HeartRate, val name: String = "") : Signal
    data class Monitor(val connected: Boolean) : Signal

    companion object {
        /** Reads a packet of the PM5; null for one that no workout needs. */
        fun parse(id: Int, bytes: ByteArray): Signal? = when (id) {
            Pm5.GENERAL_STATUS -> GeneralStatus.parse(bytes)?.let(::General)
            Pm5.ADDITIONAL_STATUS -> AdditionalStatus.parse(bytes)?.let(::Additional)
            Pm5.STROKE -> StrokeData.parse(bytes)?.let(::Stroke)
            Pm5.STROKE_POWER -> StrokePower.parse(bytes)?.let(::Power)
            Pm5.INTERVAL -> IntervalResult.parse(bytes)?.let(::Interval)
            Pm5.INTERVAL_MORE -> IntervalExtra.parse(bytes)?.let(::IntervalMore)
            Pm5.SUMMARY -> EndSummary.parse(bytes)?.let(::End)
            Pm5.SUMMARY_MORE -> EndExtra.parse(bytes)?.let(::EndMore)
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

    /** The clock in seconds. Time left counts to zero, so it is the second that has begun; time rowed shows full ones. */
    val clockS: Long get() = if (phase == null || phase.ms != null) (clockMs + 999) / 1000 else clockMs / 1000

    /**
     * Whether a screen that has had [shown] for [ageMs] has to be drawn again. While the clock runs, that is
     * once a second: the other numbers wait for its next step, because every drawing costs battery. They
     * don't wait for long, because the PM5 can hold the clock, such as in a pause of a free row.
     */
    fun replaces(shown: Live, ageMs: Long): Boolean = this != shown &&
        (clockMs == shown.clockMs || clockS != shown.clockS || stage != shown.stage || phaseIndex != shown.phaseIndex || lost != shown.lost || ageMs >= LONGEST_MS)

    private companion object {
        /** Longer than a step of the clock, so that the two don't take turns. */
        const val LONGEST_MS = 1500L
    }
}

/**
 * One workout from start to finish. All times are milliseconds of one steady
 * clock. Call [tick] several times a second and [receive] for each signal, also
 * for a while after the end: the heart rate goes on and the PM5 may add to its results.
 *
 * [startedAt] is the time of day and [origin] the same moment on the steady clock.
 */
class Session(val plan: Plan, val mode: Mode, private val startedAt: Long, now: Long, private val origin: Long = now) {
    private class RoundData {
        var at = 0L
        var ms = 0L
        var measuredDm = 0
        var gap = false
        var result: Int? = null
        val beats = mutableMapOf<Int, Long>()
    }

    /** The PM5 sends its summary in two halves, which may come in any order or get lost. */
    private class Summary {
        var at = 0L
        var first: EndSummary? = null
        var more: EndExtra? = null

        /** Whether it came while the status was up to date, so that both can be compared. */
        var heard = false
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

    /** Whether the PM5 was heard without a pause until the end, so that its status holds all meters. */
    private var heardToEnd = false

    /** How long the PM5 was silent in all, when it was longer than usual. */
    private var missedMs = 0L

    /** When the PM5 got its moment to send the results: at the end, or once it is back. */
    private var resultsSince = 0L

    /** Whether the PM5 has shown the finished workout, so that no meters can follow. */
    private var settled = false

    /** After the end: whether the PM5 has ended the workout as well, and has begun another one since. */
    private var over = false
    private var rowingAgain = false

    /** The round that was cut short, or 0. */
    private var stoppedIn = 0

    private var connected = mode != Mode.ALONE
    private var connectedAt = now
    private var general: Timed<GeneralStatus>? = null
    private var additional: Timed<AdditionalStatus>? = null
    private var strap: Timed<Int>? = null

    /** By [EndSummary.logged], because the workout before may still send its last heart rate. */
    private val summaries = mutableMapOf<Long, Summary>()

    /** When the PM5 last showed that the workout goes on. */
    private var goingOnAt = now

    private val heart = mutableMapOf<Long, Int>()
    private var heartFrom: String? = null
    private var heartAt = Long.MIN_VALUE / 2
    private val strokes = mutableListOf<Stroke>()
    private val splits = sortedMapOf<Int, Split>()

    /** What [live] showed last: a result of the PM5 without its decimals must not take a meter away again. */
    private var shownMeters = 0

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
        if (stage == Live.Stage.DONE) return afterwards(signal, now)
        when (signal) {
            is Signal.Strap -> strap(signal.rate, signal.name, now)
            is Signal.Additional -> if (mode != Mode.ALONE || signal.status.heartRate != null) {
                additional = Timed(signal.status, now)
                heart(signal.status, now)
                followRest(signal.status, now)
            }
            is Signal.General -> if (mode != Mode.ALONE) general(signal.status, now)
            is Signal.Stroke -> signal.data.let { data ->
                stroke(data.number, now) {
                    it.copy(
                        lengthCm = data.lengthCm, driveMs = data.driveMs, recoveryMs = data.recoveryMs, distanceCm = data.distanceCm,
                        peakForce = data.peakForce, averageForce = data.averageForce, work = data.work,
                    )
                }
            }
            is Signal.Power -> stroke(signal.data.number, now) { it.copy(watts = signal.data.watts) }
            is Signal.Interval -> {
                split(signal.result.number) { it.copy(ms = signal.result.ms, meters = signal.result.meters, restMeters = signal.result.restMeters) }
                if (mode == Mode.PM5_LEADS && plan.rounds > 1) result(signal.result)
            }
            is Signal.IntervalMore -> signal.result.let { more ->
                split(more.number) { it.copy(strokeRate = more.strokeRate, kcal = more.kcal, watts = more.watts, dragFactor = more.dragFactor) }
            }
            is Signal.End -> summary(signal.summary.logged, now).let {
                it.first = signal.summary
                it.heard = heard(now)
            }
            is Signal.EndMore -> summary(signal.summary.logged, now).more = signal.summary
            is Signal.Monitor -> if (mode != Mode.ALONE) {
                connected = signal.connected
                connectedAt = now
            }
        }
    }

    private fun summary(logged: Long, now: Long): Summary = summaries.getOrPut(logged, ::Summary).also { it.at = now }

    /** The summary of this workout. The workout before ended earlier, even if only the second half of this one is here. */
    private val end: Summary? get() = summaries.maxByOrNull { it.key }?.value?.takeIf { it.first != null }

    /** Only when it came around the end. An older one, followed by silence, may be of the workout before. */
    private val timelyEnd: Summary? get() = end?.takeIf { stage == Live.Stage.RUNNING || endingSince - it.at < RESULTS_MS }

    /** Good enough for the totals. */
    private val ownEnd: Summary? get() = end?.takeIf { it == timelyEnd || fits(it) }

    private fun fits(summary: Summary) = abs(summary.first!!.distanceDm - measuredDm()) <= roomDm()

    /** What still arrives once the workout is over: heart rate, and the PM5's summary with the one after a minute. */
    private fun afterwards(signal: Signal, now: Long) {
        when (signal) {
            is Signal.Strap -> strap(signal.rate, signal.name, now)
            is Signal.Additional -> heart(signal.status, now)
            // The first one may come late too, when the connection broke at the end.
            is Signal.End -> if (mayBeOwn(signal.summary.logged, signal.summary)) summary(signal.summary.logged, now).first = signal.summary
            is Signal.EndMore -> if (mayBeOwn(signal.summary.logged)) summary(signal.summary.logged, now).more = signal.summary
            is Signal.General -> watch(signal.status)
            else -> Unit
        }
    }

    /** Notices when someone rows on without the app. */
    private fun watch(status: GeneralStatus) {
        if (status.ended || status.waiting) over = true
        if (status.working && over) rowingAgain = true
    }

    /** Once someone rows on without the app, only what belongs to the summary here counts, or fits when there is none. */
    private fun mayBeOwn(logged: Long, summary: EndSummary? = null): Boolean {
        if (mode == Mode.ALONE) return false
        if (!rowingAgain) return true
        val known = if (end == null) summaries.keys.maxOrNull() else ownEnd?.first?.logged
        return if (known != null) logged == known else summary != null && abs(summary.distanceDm - measuredDm()) <= roomDm()
    }

    private fun strap(rate: HeartRate, name: String, now: Long) {
        if (rate.contact == false || rate.bpm <= 0) return
        strap = Timed(rate.bpm, now)
        heart[now - origin] = rate.bpm
        heartFrom = HeartRate.nameWithoutSerial(name)
    }

    /** Once a second what the PM5 receives, while the strap does not reach the phone. */
    private fun heart(status: AdditionalStatus, now: Long) {
        if (status.heartRate == null || strap.let { it != null && now - it.at < FRESH_MS } || now - heartAt < 1000) return
        heartAt = now
        heart[now - origin] = status.heartRate
        if (heartFrom == null) heartFrom = Trace.PM5
    }

    /** Several packets describe one stroke. */
    private fun stroke(number: Int, now: Long, change: (Stroke) -> Stroke) {
        if (number == 0 || stage != Live.Stage.RUNNING) return
        if (strokes.lastOrNull()?.number != number) {
            val status = additional?.takeIf { now - it.at < FRESH_MS }?.value
            strokes += Stroke(now - origin, number, strokeRate = status?.strokeRate?.takeIf { it > 0 }, speed = status?.speed?.takeIf { it > 0 })
        }
        strokes[strokes.lastIndex] = change(strokes.last())
    }

    private fun split(number: Int, change: (Split) -> Split) {
        // Before the first stroke it belongs to the workout before.
        if (index >= 0) splits[number] = change(splits[number] ?: Split(number))
    }

    /** The course of the workout so far. */
    fun trace() = Trace(heart.toMap(), strokes.toList(), heartFrom)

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
                // The one of the workout before may be the first to come.
                val complete = now - resultsSince >= FIRST_RESULTS_MS && timelyEnd.let { it?.more != null && fits(it) } && (plan.rounds == 1 || mode != Mode.PM5_LEADS || rounds.last().result != null)
                // A PM5 that dropped out at the finish may be back in a moment and knows the distance.
                if (away(now)) resultsSince = now
                if (complete || now - resultsSince >= RESULTS_MS || now - endingSince >= RETURN_MS) stage = Live.Stage.DONE
            }
            Live.Stage.DONE -> Unit
        }
    }

    /** Ends the workout early. Results of the PM5 may still follow, so go on with [tick]. A second call no longer waits for them. */
    fun stop(now: Long) {
        when (stage) {
            Live.Stage.READY -> stage = Live.Stage.DONE
            Live.Stage.RUNNING -> finish(now, completed = false)
            Live.Stage.ENDING -> stage = Live.Stage.DONE
            Live.Stage.DONE -> Unit
        }
    }

    private fun enter(next: Int, at: Long) {
        // The app may skip a phase when it finds the PM5 further on.
        for (i in (index + 1)..next) if (phases[i].work && phases[i].round > rounds.size) {
            rounds += RoundData().also { round -> round.at = at - phases.subList(i, next).sumOf { it.ms ?: 0 } }
        }
        index = next
        phaseStart = at
        clockBase = null
        stage = Live.Stage.RUNNING
        cues += Cue.CHANGE
    }

    private fun finish(now: Long, completed: Boolean) {
        keepTime(now)
        if (completed) phase.ms?.let { rounds.last().ms = it }
        // The PM5 sends the one of this workout after the last status with rowing.
        summaries.values.removeAll { if (mode == Mode.ALONE) now - it.at >= RESULTS_MS else it.at < goingOnAt }
        // A free row has no planned end, so it cannot be cut short.
        if (!completed && phase.work && phase.ms != null) stoppedIn = phase.round
        endingSince = now
        // When the PM5 still has to answer, the first status after the end tells.
        heardToEnd = plan.rounds > 1 && heard(now)
        resultsSince = now
        cues += Cue.CHANGE
        val results = mode == Mode.PM5_LEADS || mode == Mode.APP_LEADS && plan.rounds == 1 && connected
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

    /** Whether the PM5 is sending. A lost connection shows up here before Android reports it. */
    private fun heard(now: Long): Boolean =
        connected && general.let { it != null && it.at >= connectedAt && now - it.at <= QUIET_MS }

    /** Whether the PM5 still has to come back to tell the distance. */
    private fun away(now: Long): Boolean = !heard(now) && !settled && timelyEnd.let { it == null || it.heard && !fits(it) }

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
        if (phase.work) rounds[phase.round - 1].let {
            it.at = phaseStart
            it.ms = (now - phaseStart).coerceIn(0, phase.ms ?: Long.MAX_VALUE)
        }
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
        if (status.working || status.resting) goingOnAt = now
        val silentMs = now - (before?.at ?: now)
        if (index >= 0 && silentMs > QUIET_MS) missedMs += silentMs
        if (stage == Live.Stage.ENDING) {
            watch(status)
            if (before != null && before.at < endingSince) heardToEnd = silentMs <= QUIET_MS
            if (mode != Mode.PM5_LEADS || settled || status.waiting) return
            val known = rounds.last().measuredDm
            measure(status, silentMs)
            // Stopped while the PM5 was gone, and it went on into the rest or the next round: only its results are right.
            val over = index < phases.lastIndex && now > phaseStart + phase.ms!!
            if (phase.work && (status.resting || over)) {
                rounds.last().gap = true
                rounds.last().measuredDm = known
            }
            settled = status.ended
            return
        }
        if (index >= 0 && status.waiting) {
            // The PM5 was switched off and on, or shows its menu. The app goes on alone.
            rounds.last().gap = true
            return
        }
        if (mode == Mode.PM5_LEADS) follow(status, now) else startWithFirstMeters(status, now)
        if (index < 0) return
        measure(status, silentMs)
        if (mode == Mode.PM5_LEADS && stage == Live.Stage.RUNNING) followClock(status, now)
        val over = status.ended && (mode == Mode.PM5_LEADS || plan.rounds == 1)
        if (over && stage == Live.Stage.RUNNING) {
            // Ended by itself, or by someone pressing Menu on the PM5?
            val left = phase.ms?.let { phaseStart + it - now } ?: 0
            settled = true
            this.over = true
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

    /** [silentMs] is the time since the packet before. */
    private fun measure(status: GeneralStatus, silentMs: Long) {
        val counter = status.distanceDm
        val last = counterDm ?: 0
        val restarted = counter < last
        val seen = seenIndex
        counterDm = counter
        seenIndex = index
        if (restarted) counterRestarts = true
        val round = rounds[phase.round - 1]
        val new = if (restarted) counter else counter - last
        if (status.ended && new > MOST_DM + silentMs * MOST_DM_PER_S / 1000) {
            // No one rows that fast: the PM5 now shows something else, such as the total.
            round.gap = true
            return
        }
        if (silentMs > QUIET_MS && seen in 0 until index) {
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
        if (mode != Mode.PM5_LEADS || stage != Live.Stage.RUNNING || phase.work) return
        val rest = phase.ms!!
        // Until its first step it shows the whole rest, and so does a status from before.
        if (status.restTimeMs == 0L || status.restTimeMs >= rest) return
        // The PM5 counts whole seconds, one to two behind the rest it really gives. So the app's own clock
        // is the better one, unless it is far off because the start of the rest was seen late.
        val start = now - (rest - (status.restTimeMs - REST_LAG_MS))
        if (abs(start - phaseStart) > REST_LAG_MS) phaseStart = start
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
        val until = if (stage == Live.Stage.RUNNING) now else endingSince
        val elapsed = (if (running) until - phaseStart else 0).coerceAtLeast(0)
        val clock = when {
            !running && mode == Mode.ALONE -> countdownEnd - now
            !running -> phases[0].ms ?: 0
            ms != null -> ms - elapsed
            else -> elapsed
        }
        val lost = mode != Mode.ALONE && if (stage == Live.Stage.ENDING) away(now) else !connected
        val status = additional?.takeIf { !lost && now - it.at < FRESH_MS }?.value
        val pace = if (running && !phase.work) {
            rounds[phase.round - 1].let { r -> meters(r)?.takeIf { it > 0 }?.let { (r.ms * 500 / it).toLong() } }
        } else {
            status?.paceMs?.takeIf { it > 0 }
        }
        val meters = measuredDm() / 10
        shownMeters = if (stage == Live.Stage.RUNNING) maxOf(shownMeters, meters) else meters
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
            meters = shownMeters,
            lost = lost,
        )
    }

    /** The most meters that anyone rows while the PM5 is silent. */
    private fun unseen(): Double {
        val last = (timelyEnd?.at ?: lastTick) - (general?.at ?: lastTick)
        return (MOST_DM + (missedMs + last.coerceAtLeast(0)) * MOST_DM_PER_S / 1000) / 10.0
    }

    /** How far the PM5's total may be from the sum of the rounds. */
    private fun roomDm(): Int = 10 + rounds.sumOf { if (it.result != null) 10 else 30 }

    private fun measuredDm(): Int = rounds.sumOf { it.result?.times(10) ?: it.measuredDm }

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
                Round(r.ms, if (mode == Mode.ALONE) null else each[i] ?: open, r.beats.toMap(), r.at - origin)
            },
            beats = beats.toMap(),
            pm5 = mode != Mode.ALONE,
            measured = if (mode == Mode.ALONE) null else total.first,
            gaps = mode != Mode.ALONE && !total.second,
            stoppedIn = if (stage == Live.Stage.RUNNING && phase.work && phase.ms != null) phase.round else stoppedIn,
            splits = splits.values.toList(),
            totals = ownEnd?.takeIf { stage != Live.Stage.RUNNING }?.let {
                Totals(it.first!!.strokeRate, it.first!!.dragFactor, it.more?.kcal, it.more?.watts, it.more?.restMeters, it.first!!.recoveryBpm)
            },
        )
    }

    /** Meters, and whether they are complete. */
    private fun total(): Pair<Int, Boolean> {
        val each = rounds.map(::meters)
        val sum = each.sumOf { it ?: 0.0 }
        val final = when {
            stage == Live.Stage.RUNNING -> true
            mode == Mode.PM5_LEADS -> settled || timelyEnd.let { it != null && it.heard && fits(it) }
            else -> heardToEnd
        }
        val complete = null !in each && final
        val end = timelyEnd?.takeIf { mode == Mode.PM5_LEADS || plan.rounds == 1 }?.let { it.first!!.distanceDm / 10.0 }
        // The PM5's own total counts, unless it holds something else, such as meters rowed in the rest.
        val room = roomDm() / 10.0
        if (end != null && (if (complete) abs(end - sum) <= room else end in sum - room..sum + room + unseen())) return end.toInt() to true
        // Without a result, what was measured before the gap is better than nothing.
        return (if (complete) sum else rounds.sumOf { it.result?.toDouble() ?: (it.measuredDm / 10.0) }).toInt() to complete
    }

    private companion object {
        const val COUNTDOWN_MS = 5000L

        /** Older values no longer count as current. */
        const val FRESH_MS = 5000L

        /** A gap between status packets, which normally come four times a second. */
        const val QUIET_MS = 1500L

        /** How long the PM5 gets to send its results. */
        const val RESULTS_MS = 3000L

        /** Real ones take 0.3 seconds. */
        const val FIRST_RESULTS_MS = 1000L

        /** How long the app waits for a PM5 that is gone at the finish. */
        const val RETURN_MS = 20_000L

        /** More than anyone rows, in 0.1 m: 8 m a second, and 10 m of slack. */
        const val MOST_DM_PER_S = 80
        const val MOST_DM = 100
        const val PATIENCE_MS = 4000L

        /** The clocks of app and PM5 may differ by this much within an interval. */
        const val SLACK_MS = 1500L
        const val JITTER_MS = 300L

        /** How far the rest time of the PM5 is behind, between 0.8 and 2.1 seconds in real recordings. */
        const val REST_LAG_MS = 1500L
        const val RESULT_METERS = 6.0
    }
}
