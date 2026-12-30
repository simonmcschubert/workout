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
 * stroke. A missing answer is no failure, because the status tells for certain.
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
        val taken = Csafe.program(plan).all { frame ->
            val reply = send(frame)
            delay(60) // The PM5 needs 50 ms between frames.
            reply != Csafe.Reply.REFUSED
        }
        if (taken && withTimeoutOrNull(3000) { while (!isSetTo(plan)) delay(100) } != null) return true
    }
    return false
}

private fun Pm5Port.isSetTo(plan: Plan): Boolean =
    status.let { it != null && !it.ended && it.elapsedMs == 0L && it.workoutType == Csafe.workoutType(plan) }
