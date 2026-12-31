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
        // While the app sets the workout, the PM5 may still report the one before.
        if (ready != null && entry.atMs < ready.atMs && (entry as? Entry.Packet)?.source != "strap") continue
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
                entry.source == "app" -> if (entry.hex == terminate && entry.atMs > (ready?.atMs ?: 0)) {
                    // The app repeats it until the PM5 answers.
                    if (session.stage != Live.Stage.ENDING) session.stop(entry.atMs)
                }
                else -> entry.signal()?.let { session.receive(it, entry.atMs) }
            }
        }
    }
    session.stop(now)
    val found = session.workout() ?: return workout to session.trace()
    return workout.withDetailsOf(found) to session.trace()
}

private val Entry.Note.breaksOff get() = listOf("disconnected", "no answer", "silent").any(text::startsWith)

private fun Entry.Packet.signal(): Signal? {
    val bytes = hex.hexToBytes()
    if (source == "strap") return HeartRate.parse(bytes)?.let(Signal::Strap)
    return channel.toIntOrNull(16)?.let { Signal.parse(it, bytes) }
}

private const val TICK_MS = 100L
