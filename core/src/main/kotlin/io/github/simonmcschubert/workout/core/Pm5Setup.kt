package io.github.simonmcschubert.workout.core

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** The connection to the PM5, as far as setting a workout needs it. */
interface Pm5Port {
    val status: GeneralStatus?

    /** Sends one frame and waits for the answer; null when none came. */
    suspend fun send(frame: ByteArray): Csafe.Reply?
}

/**
 * Sets the plan on the PM5. True once the PM5 shows it and waits for the first
 * stroke. Without an answer to the commands, only a change of the status counts:
 * the PM5 may still wait with another plan of the same type.
 */
suspend fun Pm5Port.setUp(plan: Plan): Boolean {
    // Right after connecting, the first status is still on its way.
    withTimeoutOrNull(3000) { while (status == null) delay(100) }
    repeat(2) { attempt ->
        val status = status ?: return false
        if (attempt > 0 || !status.waiting && !status.ended) {
            send(Csafe.TERMINATE)
            delay(1500)
        }
        val looksSet = isSetTo(plan)
        val replies = Csafe.program(plan).map { frame ->
            // The PM5 needs 50 ms between frames.
            send(frame).also { delay(60) }
        }
        val credible = Csafe.Reply.REFUSED !in replies && (null !in replies || !looksSet)
        if (credible && withTimeoutOrNull(3000) { while (!isSetTo(plan)) delay(100) } != null) return true
    }
    return false
}

private fun Pm5Port.isSetTo(plan: Plan): Boolean =
    status.let { it != null && !it.ended && it.elapsedMs == 0L && it.workoutType == Csafe.workoutType(plan) }
