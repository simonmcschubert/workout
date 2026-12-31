package io.github.simonmcschubert.workout.core

/**
 * Runs a [recording] through a [Session] again. This gives a workout what the app
 * did not keep at the time, because it was older or because it was killed. What
 * the workout already holds stays.
 */
fun replay(workout: Workout, recording: List<Entry>): Pair<Workout, Trace> {
    val entries = recording.filter { it.atMs >= 0 }
    val notes = entries.filterIsInstance<Entry.Note>()
    val ready = notes.find { it.source == "app" && (it.text == Recording.TAKEN || it.text == Recording.REFUSED) }
    val mode = if (ready == null) Mode.ALONE else if (ready.text == Recording.TAKEN) Mode.PM5_LEADS else Mode.APP_LEADS
    val session = Session(workout.plan, mode, workout.startedAt, ready?.atMs ?: 0, origin = 0)
    val terminate = Csafe.TERMINATE.toHex()

    var now = 0L
    for (entry in entries) {
        while (now + TICK_MS <= entry.atMs) {
            now += TICK_MS
            session.tick(now)
        }
        when (entry) {
            is Entry.Note -> if (entry.source == "pm5") {
                if (entry.text == Recording.CONNECTED) session.receive(Signal.Monitor(true), entry.atMs)
                if (entry.breaksOff) session.receive(Signal.Monitor(false), entry.atMs)
            }
            is Entry.Packet -> when {
                entry.source == "app" -> if (entry.hex == terminate && entry.atMs > (ready?.atMs ?: 0)) session.stop(entry.atMs)
                else -> entry.signal()?.let { session.receive(it, entry.atMs) }
            }
        }
    }
    session.stop(now)
    val found = session.workout() ?: return workout to session.trace()
    return workout.copy(
        rounds = workout.rounds.mapIndexed { i, round -> round.copy(at = round.at ?: found.rounds.getOrNull(i)?.at) },
        splits = workout.splits.ifEmpty { found.splits },
        totals = workout.totals ?: found.totals,
    ) to session.trace()
}

private val Entry.Note.breaksOff get() = text.startsWith("disconnected") || text.startsWith("no answer")

private fun Entry.Packet.signal(): Signal? {
    val bytes = hex.hexToBytes()
    if (source == "strap") return HeartRate.parse(bytes)?.let(Signal::Strap)
    return channel.toIntOrNull(16)?.let { Signal.parse(it, bytes) }
}

private const val TICK_MS = 100L
