package io.github.simonmcschubert.workout.core

/**
 * Runs a [recording] through a [Session] again. This gives a workout what the app
 * did not keep at the time, because it was older or because it was killed. What
 * the workout already holds stays.
 */
fun replay(workout: Workout, recording: List<Entry>): Pair<Workout, Trace> {
    val entries = recording.filter { it.atMs >= 0 }
    val notes = entries.filterIsInstance<Entry.Note>()
    val ready = notes.find { it.source == "app" && it.text in MODES }
    val mode = MODES[ready?.text] ?: Mode.ALONE
    val session = Session(workout.plan, mode, workout.startedAt, ready?.atMs ?: 0, origin = 0)
    // Found before the start too. With several straps nearby it is not known which one was chosen, and one without a name is noted as null.
    val strap = recording.filterIsInstance<Entry.Note>().mapNotNull { FOUND.find(it.text)?.groupValues?.get(1) }.distinct().singleOrNull()?.takeIf { it != "null" }.orEmpty()
    val terminate = Csafe.TERMINATE.toHex()
    // Older versions did not note it. The command comes later when the PM5 was away, and may be repeated.
    val stopNoted = notes.any { it.isStop }

    var now = 0L
    for (entry in entries) {
        // While the app sets the workout, the PM5 may still report the one before.
        if (ready != null && entry.atMs < ready.atMs && (entry as? Entry.Packet)?.source != "strap") continue
        while (now + TICK_MS <= entry.atMs) {
            now += TICK_MS
            session.tick(now)
        }
        when (entry) {
            is Entry.Note -> if (entry.isStop) {
                session.stop(entry.atMs)
            } else if (entry.source == "pm5") {
                if (entry.text == Recording.CONNECTED) session.receive(Signal.Monitor(true), entry.atMs)
                if (entry.breaksOff) session.receive(Signal.Monitor(false), entry.atMs)
            }
            is Entry.Packet -> when {
                entry.source == "app" -> if (!stopNoted && entry.hex == terminate && entry.atMs > (ready?.atMs ?: 0)) {
                    if (session.stage != Live.Stage.ENDING) session.stop(entry.atMs)
                }
                else -> entry.signal(strap)?.let { session.receive(it, entry.atMs) }
            }
        }
    }
    session.stop(now)
    val found = session.workout() ?: return workout to session.trace()
    return workout.withDetailsOf(found) to session.trace()
}

private val MODES = mapOf(Recording.TAKEN to Mode.PM5_LEADS, Recording.REFUSED to Mode.APP_LEADS, Recording.ALONE to Mode.ALONE)

private val Entry.Note.isStop get() = source == "app" && text == Recording.STOPPED

private val Entry.Note.breaksOff get() = listOf("disconnected", "no answer", "silent").any(text::startsWith)

private fun Entry.Packet.signal(strap: String): Signal? {
    val bytes = hex.hexToBytes()
    if (source == "strap") return HeartRate.parse(bytes)?.let { Signal.Strap(it, strap) }
    return channel.toIntOrNull(16)?.let { Signal.parse(it, bytes) }
}

/** What the app notes about a strap nearby. */
private val FOUND = Regex("^found STRAP \"(.*)\", signal ")

private const val TICK_MS = 100L
