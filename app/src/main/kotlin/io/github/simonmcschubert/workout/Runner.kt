package io.github.simonmcschubert.workout

import android.os.SystemClock
import io.github.simonmcschubert.workout.core.Csafe
import io.github.simonmcschubert.workout.core.Kind
import io.github.simonmcschubert.workout.core.Live
import io.github.simonmcschubert.workout.core.Mode
import io.github.simonmcschubert.workout.core.Plan
import io.github.simonmcschubert.workout.core.Recording
import io.github.simonmcschubert.workout.core.Session
import io.github.simonmcschubert.workout.core.Signal
import io.github.simonmcschubert.workout.core.Workout
import io.github.simonmcschubert.workout.core.setUp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

sealed interface Run {
    data object Idle : Run

    /** The PM5 is getting the plan, or has to come back first when [waiting]. */
    data class Preparing(val plan: Plan, val waiting: Boolean = false) : Run
    data class Running(val plan: Plan, val live: Live) : Run
}

/**
 * Runs one workout at a time, on the main thread. After the end it goes on
 * listening for a while: the heart rate one minute later shows how fast the heart
 * recovers, and the PM5 then sends its summary again.
 */
class Runner(private val app: WorkoutApp, private val scope: CoroutineScope) {
    private val _run = MutableStateFlow<Run>(Run.Idle)
    val run: StateFlow<Run> = _run
    val active: Boolean get() = _run.value != Run.Idle

    /** Whether a workout still needs the devices. */
    val listening: Boolean get() = active || after?.isActive == true || ending?.isActive == true

    private val cues by lazy { Cues(app) }
    private var session: Session? = null

    /** Heart rate from before the PM5 has the plan. */
    private val early = mutableListOf<Pair<Signal.Strap, Long>>()
    private var job: Job? = null
    private var after: Job? = null

    /** The rower does not want to wait for the PM5. */
    private val alone = MutableStateFlow(false)

    /** Tells the PM5 that the workout is over. */
    private var ending: Job? = null

    fun start(plan: Plan) {
        if (active) return
        app.devices.hold(true)
        _run.value = Run.Preparing(plan)
        val before = after
        after = null
        session = null
        early.clear()
        alone.value = false
        ending?.cancel()
        val startedAt = System.currentTimeMillis()
        val origin = SystemClock.elapsedRealtime()
        app.recorder.start(startedAt)
        // Android ties this kind of service to the Bluetooth permission. Without it the app has to stay open.
        if (app.mayUseBluetooth) WorkoutService.start(app)
        job = scope.launch {
            before?.cancelAndJoin()
            val session = Session(plan, prepare(plan), startedAt, SystemClock.elapsedRealtime(), origin)
            early.forEach { (signal, at) -> session.receive(signal, at) }
            this@Runner.session = session
            // It may have dropped out since it took the plan.
            session.receive(Signal.Monitor(pm5Connected), SystemClock.elapsedRealtime())
            loop(plan, session)
            end(session)
        }
    }

    private val pm5Connected get() = app.devices.state.value.connected(Kind.PM5)

    private suspend fun prepare(plan: Plan): Mode {
        while (waitForPm5(plan)) {
            val link = app.devices.state.value.links[Kind.PM5]
            val taken = app.devices.setUp(plan)
            // Every connection has its own object. Another one means that it dropped out meanwhile, so try again.
            if (taken || pm5Connected && app.devices.state.value.links[Kind.PM5] === link) {
                app.recorder.note("app", if (taken) Recording.TAKEN else Recording.REFUSED)
                return if (taken) Mode.PM5_LEADS else Mode.APP_LEADS
            }
            app.recorder.note("app", "the PM5 dropped out while getting the workout")
        }
        app.recorder.note("app", Recording.ALONE)
        return Mode.ALONE
    }

    /** False when there is no PM5, or the rower starts without it. */
    private suspend fun waitForPm5(plan: Plan): Boolean {
        if (!app.devices.state.value.expectsPm5) return false
        if (!pm5Connected || app.devices.status == null) _run.value = Run.Preparing(plan, waiting = true)
        if (!pm5Connected) {
            // It may be asleep, and the search after opening the app long over.
            app.devices.look(true)
            try {
                pm5 { it.connected(Kind.PM5) }
            } finally {
                app.devices.look(false)
            }
        }
        // Connected but silent: the link notices that and connects again.
        withTimeoutOrNull(STATUS_MS) { pm5 { it.general != null } }
        _run.value = Run.Preparing(plan)
        return !alone.value
    }

    private suspend fun pm5(reached: (DevicesState) -> Boolean) =
        combine(app.devices.state, alone) { devices, alone -> alone || reached(devices) }.first { it }

    fun startAlone() {
        alone.value = true
    }

    private suspend fun loop(plan: Plan, session: Session) {
        var saved = 0L
        var shownAt = 0L
        while (session.stage != Live.Stage.DONE) {
            val now = SystemClock.elapsedRealtime()
            session.tick(now)
            for (cue in session.takeCues()) cues.give(cue, app.store.settings.value.sound)
            val live = session.live(now)
            val shown = (_run.value as? Run.Running)?.live
            if (shown == null || live.replaces(shown, now - shownAt)) {
                shownAt = now
                _run.value = Run.Running(plan, live)
            }
            if (now - saved >= SAVE_MS) {
                saved = now
                session.workout()?.let { save(it, finished = false) }
            }
            delay(TICK_MS)
        }
        for (cue in session.takeCues()) cues.give(cue, app.store.settings.value.sound)
    }

    private suspend fun end(session: Session?) {
        val workout = session?.workout()
        // Taken here on the main thread, because the heart rate goes on.
        val trace = session?.trace()
        if (workout != null && trace != null) withContext(Dispatchers.IO) {
            app.store.save(workout, trace)
            app.recorder.sync()
        }
        app.screen = if (workout != null) Screen.Summary(workout.startedAt) else Screen.Start
        if (workout != null) {
            after = scope.launch { listen(session, workout) }
            app.syncHealth()
            WorkoutService.update(app)
        }
        _run.value = Run.Idle
        if (workout == null) release()
    }

    private suspend fun listen(session: Session, saved: Workout) {
        try {
            withTimeoutOrNull(AFTER_MS) {
                var totals = saved.totals
                while (true) {
                    delay(SAVE_MS)
                    val workout = session.workout()
                    if (workout == null || workout.totals == totals) continue
                    // The PM5 may have been away at the end. The battery may not last until the end of this.
                    totals = workout.totals
                    val trace = session.trace()
                    withContext(Dispatchers.IO) { app.store.complete(workout, trace) }
                }
            }
        } finally {
            // Also when the next workout cuts it short.
            withContext(NonCancellable) {
                val workout = session.workout()
                val trace = session.trace()
                if (workout != null) withContext(Dispatchers.IO) { app.store.complete(workout, trace) }
                after = null
                if (!active) release()
                app.syncHealth()
            }
        }
    }

    private fun release() {
        session = null
        app.recorder.stop()
        scope.launch(Dispatchers.IO) { app.recorder.pack() }
        WorkoutService.stop(app)
        app.releaseDevices()
    }

    private suspend fun save(workout: Workout, finished: Boolean) = withContext(Dispatchers.IO) {
        app.store.save(workout, finished)
        app.recorder.sync()
    }

    /** Ends the workout on the PM5 as well, at once or when it is back. */
    fun stop() {
        val session = session
        if (session == null) {
            job?.cancel()
            scope.launch { end(null) }
            if (pm5Connected) terminate()
        } else {
            app.recorder.note("app", Recording.STOPPED)
            // When it is ending already, the PM5 knows.
            if (session.stage != Live.Stage.ENDING && (pm5Connected || session.mode != Mode.ALONE)) terminate()
            session.stop(SystemClock.elapsedRealtime())
        }
    }

    /** Tries again until the PM5 answers or shows the end: the connection may be dead. Not for long, someone may row without the app. */
    private fun terminate() {
        ending?.cancel()
        ending = scope.launch {
            withTimeoutOrNull(TERMINATE_MS) {
                do {
                    app.devices.state.first { it.connected(Kind.PM5) }
                    val answer = app.devices.send(Csafe.TERMINATE)
                } while (answer == null && app.devices.status?.let { it.waiting || it.ended } != true)
            }
        }.also { it.invokeOnCompletion { app.releaseDevices() } }
    }

    /** Called from any thread. */
    fun receive(signal: Signal) {
        val now = SystemClock.elapsedRealtime()
        scope.launch {
            val session = session
            if (session != null) session.receive(signal, now) else if (active && signal is Signal.Strap) early += signal to now
        }
    }

    private companion object {
        const val TICK_MS = 100L

        /** The PM5 adds the recovery heart rate after one minute. */
        const val AFTER_MS = 75_000L

        /** Enough to notice a silent PM5 and connect again. */
        const val STATUS_MS = 20_000L
        const val TERMINATE_MS = 60_000L

        /** A crash or an empty battery loses about this much at most. */
        const val SAVE_MS = 2000L
    }
}
