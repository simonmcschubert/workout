package io.github.simonmcschubert.workout

import android.os.SystemClock
import io.github.simonmcschubert.workout.core.Csafe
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface Run {
    data object Idle : Run

    /** The PM5 is getting the plan. */
    data class Preparing(val plan: Plan) : Run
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
    val listening: Boolean get() = active || after?.isActive == true

    private val cues by lazy { Cues(app) }
    private var session: Session? = null

    /** Heart rate from before the PM5 has the plan. */
    private val early = mutableListOf<Pair<Signal.Strap, Long>>()
    private var job: Job? = null
    private var after: Job? = null

    fun start(plan: Plan) {
        if (active) return
        _run.value = Run.Preparing(plan)
        val before = after
        after = null
        session = null
        // Android ties this kind of service to the Bluetooth permission. Without it the app has to stay open.
        if (app.mayUseBluetooth) WorkoutService.start(app)
        job = scope.launch {
            before?.cancelAndJoin()
            val startedAt = System.currentTimeMillis()
            val origin = SystemClock.elapsedRealtime()
            early.clear()
            app.recorder.start(startedAt)
            val session = Session(plan, prepare(plan), startedAt, SystemClock.elapsedRealtime(), origin)
            early.forEach { (signal, at) -> session.receive(signal, at) }
            this@Runner.session = session
            loop(plan, session)
            end(session)
        }
    }

    private suspend fun prepare(plan: Plan): Mode {
        if (!app.devices.state.value.connected(Kind.PM5)) return Mode.ALONE
        val taken = app.devices.setUp(plan)
        app.recorder.note("app", if (taken) Recording.TAKEN else Recording.REFUSED)
        return if (taken) Mode.PM5_LEADS else Mode.APP_LEADS
    }

    private suspend fun loop(plan: Plan, session: Session) {
        var saved = 0L
        while (session.stage != Live.Stage.DONE) {
            val now = SystemClock.elapsedRealtime()
            session.tick(now)
            for (cue in session.takeCues()) cues.give(cue, app.store.settings.value.sound)
            _run.value = Run.Running(plan, session.live(now))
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
        if (workout != null && trace != null) withContext(Dispatchers.IO) { app.store.save(workout, trace) }
        app.screen = if (workout != null) Screen.Summary(workout.startedAt) else Screen.Start
        if (workout != null) {
            after = scope.launch { listen(session) }
            app.syncHealth()
            WorkoutService.update(app)
        }
        _run.value = Run.Idle
        if (workout == null) release()
    }

    private suspend fun listen(session: Session) {
        try {
            delay(AFTER_MS)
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

    private suspend fun save(workout: Workout, finished: Boolean) =
        withContext(Dispatchers.IO) { app.store.save(workout, finished) }

    /** Ends the workout on the PM5 as well. */
    fun stop() {
        val session = session
        if (session == null) {
            job?.cancel()
            scope.launch { end(null) }
        } else {
            session.stop(SystemClock.elapsedRealtime())
        }
        if (app.devices.state.value.connected(Kind.PM5)) scope.launch { app.devices.send(Csafe.TERMINATE) }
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

        /** A crash loses this much at most. */
        const val SAVE_MS = 2000L
    }
}
