package io.github.simonmcschubert.workout

import android.os.SystemClock
import io.github.simonmcschubert.workout.core.Csafe
import io.github.simonmcschubert.workout.core.Live
import io.github.simonmcschubert.workout.core.Mode
import io.github.simonmcschubert.workout.core.Plan
import io.github.simonmcschubert.workout.core.Session
import io.github.simonmcschubert.workout.core.Signal
import io.github.simonmcschubert.workout.core.Workout
import io.github.simonmcschubert.workout.core.setUp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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

/** Runs one workout at a time, on the main thread. */
class Runner(private val app: WorkoutApp, private val scope: CoroutineScope) {
    private val _run = MutableStateFlow<Run>(Run.Idle)
    val run: StateFlow<Run> = _run
    val active: Boolean get() = _run.value != Run.Idle

    private val cues by lazy { Cues(app) }
    private var session: Session? = null
    private var job: Job? = null

    fun start(plan: Plan) {
        if (active) return
        _run.value = Run.Preparing(plan)
        val startedAt = System.currentTimeMillis()
        app.recorder.start(startedAt)
        // Android ties this kind of service to the Bluetooth permission. Without it the app has to stay open.
        if (app.mayUseBluetooth) WorkoutService.start(app)
        job = scope.launch {
            val session = Session(plan, prepare(plan), startedAt, SystemClock.elapsedRealtime())
            this@Runner.session = session
            loop(plan, session)
            end(session.workout())
        }
    }

    private suspend fun prepare(plan: Plan): Mode {
        if (!app.devices.state.value.connected(Kind.PM5)) return Mode.ALONE
        val taken = app.devices.setUp(plan)
        app.recorder.note("app", if (taken) "the PM5 has the workout" else "the PM5 did not take the workout")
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

    private suspend fun end(workout: Workout?) {
        if (workout != null) save(workout, finished = true)
        session = null
        app.recorder.stop()
        WorkoutService.stop(app)
        app.screen = if (workout != null) Screen.Summary(workout.startedAt) else Screen.Start
        _run.value = Run.Idle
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
        scope.launch { session?.receive(signal, now) }
    }

    private companion object {
        const val TICK_MS = 100L

        /** A crash loses this much at most. */
        const val SAVE_MS = 2000L
    }
}
