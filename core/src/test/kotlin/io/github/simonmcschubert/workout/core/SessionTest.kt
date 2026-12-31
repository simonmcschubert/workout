package io.github.simonmcschubert.workout.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionTest {
    private val v4 = Plan("4x4", 4, 240, 180, "VO2max")

    /** Runs app and fake PM5 side by side; packets arrive every 250 ms, ticks every 200 ms. */
    private inner class Sim(
        plan: Plan,
        mode: Mode = Mode.PM5_LEADS,
        val pm5: FakePm5 = FakePm5(),
        val strap: Boolean = true,
        /** Shifts packets against ticks, like the delay of a real connection. */
        delayMs: Long = 70,
        onPm5: Plan? = plan,
    ) {
        var now = 1_000_000L
        /** The setup took a second. */
        val session = Session(plan, mode, 0, now, origin = now - 1000)
        val cues = mutableListOf<Pair<Long, Cue>>()
        var connected = true
        val origin = now - 1000
        var recording: MutableList<Entry>? = null
        private val offset = delayMs
        private val start = now

        init {
            if (onPm5 != null) Csafe.program(onPm5).forEach(pm5::receive)
        }

        val live get() = session.live(now)
        val seconds get() = (now - start) / 1000.0

        fun run(ms: Long) {
            val end = now + ms
            while (now < end && session.stage != Live.Stage.DONE) {
                now += 10
                if ((now - offset) % 250 == 0L) deliver(pm5.advance(250))
                if (strap && now % 1000 == 0L) heartRate(150)
                if (now % 200 == 0L) {
                    session.tick(now)
                    session.takeCues().forEach { cues += now - start to it }
                }
            }
        }

        fun deliver(packets: List<Pair<Int, ByteArray>>) {
            if (!connected) return
            for ((id, bytes) in packets) {
                recording?.add(Entry.Packet(now - origin, "pm5", "%04x".format(id), bytes.toHex()))
                session.receive(Signal.parse(id, bytes)!!, now)
            }
        }

        private fun heartRate(bpm: Int) {
            recording?.add(Entry.Packet(now - origin, "strap", "2a37", byteArrayOf(6, bpm.toByte()).toHex()))
            session.receive(Signal.Strap(HeartRate(bpm, true)), now)
        }

        fun connect(on: Boolean) {
            connected = on
            session.receive(Signal.Monitor(on), now)
        }

        fun finish(): Workout {
            run(3 * 3600_000L)
            assertEquals(Live.Stage.DONE, session.stage)
            return session.workout()!!
        }
    }

    @Test
    fun `a whole interval workout matches the PM5, however it counts`() {
        for (restarts in listOf(true, false)) for (delay in listOf(0L, 70L, 240L)) {
            val sim = Sim(v4, pm5 = FakePm5(paceMs = 109_800, restarts = restarts), delayMs = delay)
            val workout = sim.finish()
            assertEquals((sim.pm5.meters + 1e-6).toInt(), workout.meters)
            assertEquals(sim.pm5.roundMeters.map { (it + 1e-6).toInt() }, workout.rounds.map { it.meters!!.toInt() })
            assertEquals(List(4) { 240_000L }, workout.rounds.map { it.ms })
            assertFalse(workout.gaps)
            assertEquals(0, workout.stoppedIn)
            assertEquals(
                "## Rowing Machine\n4 rounds of 4 min\nwith 3 min rest\n${sim.pm5.meters.toInt()} m\nnote: VO2max",
                workout.logEntry(),
            )
        }
    }

    @Test
    fun `every heart rate and every stroke is kept with its time`() {
        val sim = Sim(v4)
        val workout = sim.finish()
        val trace = sim.session.trace()
        // Once a second, also before the first stroke, in the rests, and while the results come.
        assertEquals((2..1505).toList(), trace.heart.keys.map { (it / 1000).toInt() })
        // Set after one second, first stroke three seconds later, then every seven minutes.
        assertEquals(listOf(4, 424, 844, 1264), workout.rounds.map { ((it.at!! + 250) / 1000).toInt() })
        assertEquals(4000.0, workout.beginMs!!.toDouble(), 400.0)
        assertEquals(1504_000.0, workout.endMs!!.toDouble(), 700.0)
        for (round in workout.rounds) {
            val strokes = trace.strokesIn(round)
            assertEquals((1..96).toList(), strokes.map { it.number })
            assertTrue(strokes.all { it.watts == 203 && it.strokeRate == 26 && it.speed == 4166 && it.lengthCm == 132 && it.recoveryMs == 1700 })
        }
    }

    @Test
    fun `the results of the PM5 are kept`() {
        val workout = Sim(v4).finish()
        assertEquals(List(4) { Split(it + 1, 240_000, 1000, 0, 26, 66, 203, 120) }, workout.splits)
        assertEquals(Totals(26, 120, 266, 203, 1125), workout.totals)
    }

    @Test
    fun `heart rate goes on after the end, and the PM5 adds the one after a minute`() {
        val sim = Sim(Plan("a", 1, 60))
        val workout = sim.finish()
        val end = sim.pm5.lastSummary
        for (s in 1..70) sim.session.receive(Signal.Strap(HeartRate(150 - s, true)), sim.now + s * 1000)
        assertEquals(90.0, sim.session.trace().recoveryBpm(workout)!!.toDouble(), 2.0)
        assertNull(sim.session.workout()!!.totals!!.recoveryBpm)
        val later = end.copyOf().also { it[16] = 95 }
        // Of another workout, which the PM5 may still send.
        sim.session.receive(Signal.parse(Pm5.SUMMARY, later.copyOf().also { it[0] = 1 })!!, sim.now)
        assertNull(sim.session.workout()!!.totals!!.recoveryBpm)
        sim.session.receive(Signal.parse(Pm5.SUMMARY, later)!!, sim.now)
        assertEquals(workout.copy(totals = workout.totals!!.copy(recoveryBpm = 95)), sim.session.workout())
    }

    @Test
    fun `a summary that comes late still counts`() {
        val sim = Sim(Plan("a", 1, 60))
        sim.run(55_000)
        sim.connect(false)
        assertNull(sim.finish().totals)
        repeat(40) { sim.pm5.advance(250) }
        val summary = EndSummary.parse(sim.pm5.lastSummary)!!
        sim.connect(true)
        sim.session.receive(Signal.End(summary), sim.now)
        sim.session.receive(Signal.EndMore(EndExtra(summary.logged - 1, 1, 1, 1)), sim.now)
        sim.session.receive(Signal.EndMore(EndExtra(summary.logged, 16, 203, 0)), sim.now)
        assertEquals(Totals(26, 120, 16, 203, 0), sim.session.workout()!!.totals)
    }

    @Test
    fun `the heart rate of the PM5 fills in while the strap does not reach the phone`() {
        val sim = Sim(v4, strap = false)
        val status = FakePm5().status().last().second.also { it[6] = 120 }
        for (i in 0..40) sim.session.receive(Signal.parse(Pm5.ADDITIONAL_STATUS, status)!!, sim.now + i * 250)
        assertEquals((0..10).map { 1000L + it * 1000 }, sim.session.trace().heart.keys.toList())
        sim.session.receive(Signal.Strap(HeartRate(140, true)), sim.now + 10_100)
        sim.session.receive(Signal.parse(Pm5.ADDITIONAL_STATUS, status)!!, sim.now + 12_000)
        assertEquals(140, sim.session.trace().heart.values.last())
    }

    @Test
    fun `a recording gives the same workout again`() {
        for (stop in listOf(false, true)) {
            val sim = Sim(v4)
            // During the setup the PM5 still reports the workout before.
            val before = FakePm5().also { pm5 -> Csafe.program(v4).forEach(pm5::receive) }
            val old = List(400) { before.advance(250) }.last().map { (id, bytes) -> Entry.Packet(500, "pm5", "%04x".format(id), bytes.toHex()) }
            val recording = mutableListOf(Entry.Note(-5, "app", Recording.REFUSED), *old.toTypedArray(), Entry.Note(1000, "app", Recording.TAKEN))
            sim.recording = recording
            if (stop) {
                sim.run(3000 + 240_000 + 180_000 + 120_000)
                recording += Entry.Packet(sim.now - sim.origin, "app", "0021", Csafe.TERMINATE.toHex())
                sim.session.stop(sim.now)
                sim.deliver(sim.pm5.receive(Csafe.TERMINATE).second)
            }
            val workout = sim.finish()
            val bare = workout.copy(rounds = workout.rounds.map { it.copy(at = null) }, splits = emptyList(), totals = null, corrected = 5)
            val (again, trace) = replay(bare, recording)
            assertEquals(workout.splits, again.splits)
            assertEquals(workout.totals, again.totals)
            assertEquals(5, again.corrected)
            workout.rounds.zip(again.rounds).forEach { (a, b) -> assertEquals(a.at!!.toDouble(), b.at!!.toDouble(), 400.0) }
            assertEquals(sim.session.trace(), trace)
        }
    }

    @Test
    fun `a recording gives the same workout again when it was stopped while the PM5 was away`() {
        for (finishNow in listOf(false, true)) {
            val sim = Sim(v4)
            val recording = mutableListOf<Entry>(Entry.Note(1000, "app", Recording.TAKEN))
            sim.recording = recording
            fun note(source: String, text: String) { recording += Entry.Note(sim.now - sim.origin, source, text) }
            sim.run(3000 + 60_000)
            note("pm5", "silent for 10000 ms, connecting again")
            sim.connect(false)
            sim.run(5000)
            note("app", Recording.STOPPED)
            sim.session.stop(sim.now)
            sim.run(2000)
            if (finishNow) {
                note("app", Recording.STOPPED)
                sim.session.stop(sim.now)
            }
            val workout = sim.finish()
            // Later than the session waits. The app sends the command until the PM5 answers.
            sim.now += 5000
            note("pm5", Recording.CONNECTED)
            sim.connect(true)
            repeat(2) { recording += Entry.Packet(sim.now - sim.origin, "app", "0021", Csafe.TERMINATE.toHex()) }
            sim.deliver(sim.pm5.receive(Csafe.TERMINATE).second)
            val (again, trace) = replay(workout, recording)
            assertEquals(emptyList<Split>(), again.splits)
            // After the end the app only adds the totals.
            assertEquals(workout.copy(totals = sim.session.workout()!!.totals), again)
            assertEquals(sim.session.trace(), trace)
        }
    }

    @Test
    fun `a recording gives the same strokes again when the row began without the PM5`() {
        val sim = Sim(Plan("a", 1, 20), mode = Mode.ALONE)
        // The rower first waited 30 seconds for it.
        val waited = 30_000L
        val recording = mutableListOf<Entry>()
        sim.recording = recording
        sim.finish()
        val shifted = recording.map { (it as Entry.Packet).copy(atMs = it.atMs + waited) }
        val session = Session(Plan("a", 1, 20), Mode.ALONE, 0, 1000 + waited, origin = 0)
        val end = shifted.last().atMs
        var i = 0
        for (now in 1000 + waited..end step 100) {
            while (i < shifted.size && shifted[i].atMs <= now) shifted[i++].let { packet ->
                val bytes = packet.hex.hexToBytes()
                val signal = if (packet.source == "strap") Signal.Strap(HeartRate.parse(bytes)!!) else Signal.parse(packet.channel.toInt(16), bytes)
                session.receive(signal!!, packet.atMs)
            }
            session.tick(now)
        }
        val workout = session.workout()!!
        assertTrue(session.trace().strokes.isNotEmpty())
        val bare = workout.copy(rounds = workout.rounds.map { it.copy(at = null) })
        val (again, trace) = replay(bare, listOf(Entry.Note(1000 + waited, "app", Recording.ALONE)) + shifted)
        assertEquals(session.trace().strokes.map { it.number }, trace.strokes.map { it.number })
        assertEquals(workout.rounds[0].at!!.toDouble(), again.rounds[0].at!!.toDouble(), 200.0)
    }

    /** Every order of [items]. */
    private fun <T> orders(items: List<T>): List<List<T>> =
        if (items.isEmpty()) listOf(emptyList()) else items.flatMap { first -> orders(items - first).map { listOf(first) + it } }

    @Test
    fun `the summary counts in whatever order it comes, also next to the one of the workout before`() {
        for (plan in listOf(v4, Plan("free"), Plan("a", 1, 240))) for (gap in listOf(0L, 40L, 100L, 200L)) for (off in listOf(40_000, 30, 0, -30)) {
            for (order in orders(listOf("status", "own", "own more", "other", "other more"))) {
                val sim = Sim(plan)
                sim.run(3000 + 60_000)
                val packets = sim.pm5.receive(Csafe.TERMINATE).second
                val own = EndSummary.parse(sim.pm5.lastSummary)!!
                val more = EndExtra.parse(packets.last { it.first == Pm5.SUMMARY_MORE }.second)!!
                // What the app stores at the end; afterwards it only adds the totals.
                var saved: Workout? = null
                for (packet in order) {
                    when (packet) {
                        "status" -> sim.deliver(sim.pm5.status())
                        "own" -> sim.session.receive(Signal.End(own), sim.now)
                        "own more" -> sim.session.receive(Signal.EndMore(more), sim.now)
                        "other" -> sim.session.receive(Signal.End(own.copy(logged = own.logged - 1, distanceDm = own.distanceDm + off, strokeRate = 18)), sim.now)
                        "other more" -> sim.session.receive(Signal.EndMore(EndExtra(own.logged - 1, 1, 1, 1)), sim.now)
                    }
                    val until = sim.now + gap
                    while (sim.now < until) {
                        sim.now += 20
                        if (sim.now % 100 == 0L) sim.session.tick(sim.now)
                        if (saved == null && sim.session.stage == Live.Stage.DONE) saved = sim.session.workout()
                    }
                }
                val workout = if (sim.session.stage == Live.Stage.DONE) sim.session.workout()!! else sim.finish()
                val case = "${plan.id}, $gap ms, $off dm, $order"
                assertEquals(case, sim.pm5.meters, (saved ?: workout).meters!!.toDouble(), 1.0)
                assertEquals(case, own.strokeRate, workout.totals!!.strokeRate)
                assertEquals(case, more.kcal, workout.totals.kcal)
                assertEquals(case, more.watts, workout.totals.watts)
            }
        }
    }

    @Test
    fun `the second half of the summary counts when the first one gets lost until the PM5 repeats it`() {
        val sim = Sim(v4)
        sim.run(3000 + 60_000)
        sim.deliver(sim.pm5.receive(Csafe.TERMINATE).second.filter { it.first != Pm5.SUMMARY } + sim.pm5.status())
        assertNull(sim.finish().totals)
        sim.session.receive(Signal.parse(Pm5.SUMMARY, sim.pm5.lastSummary)!!, sim.now + 60_000)
        assertTrue(sim.session.workout()!!.totals!!.kcal != null)
    }

    @Test
    fun `the summary stays when the PM5 falls silent right after it`() {
        for (lost in listOf(true, false)) {
            val sim = Sim(Plan("a", 1, 60))
            sim.run(3000 + 59_500)
            assertEquals(Live.Stage.RUNNING, sim.session.stage)
            repeat(8) { sim.pm5.advance(250) }
            val summary = Signal.parse(Pm5.SUMMARY, sim.pm5.lastSummary) as Signal.End
            if (!lost) sim.session.receive(summary, sim.now)
            sim.session.receive(Signal.EndMore(EndExtra(summary.summary.logged, 16, 203, 0)), sim.now)
            sim.connected = false
            sim.finish()
            sim.session.receive(summary, sim.now + 60_000)
            assertEquals(16, sim.session.workout()!!.totals!!.kcal)
        }
    }

    @Test
    fun `the summary of the workout before is not taken for the end after a dropout`() {
        for (plan in listOf(v4, Plan("a", 1, 240))) {
            val sim = Sim(plan)
            sim.run(3000 + 30_000)
            val before = EndSummary(202601010800, 40_000, 8, 18, 120, 95)
            sim.session.receive(Signal.End(before), sim.now)
            sim.session.receive(Signal.EndMore(EndExtra(before.logged, 1, 1, 1)), sim.now)
            sim.connect(false)
            val workout = sim.finish()
            assertTrue(workout.gaps)
            assertEquals(125.0, workout.meters!!.toDouble(), 2.0)
            assertNull(workout.totals)
            // It may even come again, and then be the only one so far.
            sim.session.receive(Signal.End(before), sim.now + 1000)
            // The PM5 comes back and repeats the right one with the heart rate after a minute.
            val own = EndSummary(before.logged + 1, 10_000, 8, 26, 120, 90)
            sim.session.receive(Signal.End(own), sim.now + 40_000)
            sim.session.receive(Signal.EndMore(EndExtra(own.logged, 16, 203, 0)), sim.now + 40_000)
            assertEquals(Totals(26, 120, 16, 203, 0, 90), sim.session.workout()!!.totals)
        }
    }

    @Test
    fun `the second half alone shows that the summary before it is of another workout`() {
        val sim = Sim(Plan("free"))
        sim.run(3000 + 60_000)
        val packets = sim.pm5.receive(Csafe.TERMINATE).second
        val own = EndSummary.parse(sim.pm5.lastSummary)!!
        sim.deliver(sim.pm5.status())
        sim.session.receive(Signal.End(own.copy(logged = own.logged - 1, distanceDm = own.distanceDm + 30, strokeRate = 18)), sim.now)
        sim.session.receive(Signal.EndMore(EndExtra(own.logged - 1, 1, 1, 1)), sim.now)
        sim.run(300)
        sim.deliver(packets.filter { it.first == Pm5.SUMMARY_MORE })
        sim.run(1200)
        assertEquals(Live.Stage.ENDING, sim.session.stage)
        sim.deliver(packets.filter { it.first == Pm5.SUMMARY })
        val workout = sim.finish()
        assertEquals(sim.pm5.meters, workout.meters!!.toDouble(), 1.0)
        assertEquals(own.strokeRate, workout.totals!!.strokeRate)
    }

    @Test
    fun `stopped during a dropout, the distance is marked when only the app leads and no summary comes`() {
        val sim = Sim(Plan("free"), mode = Mode.APP_LEADS)
        sim.run(3000 + 60_000)
        // Android has not noticed yet.
        sim.connected = false
        sim.run(5000)
        sim.session.stop(sim.now)
        sim.connected = true
        sim.pm5.receive(Csafe.TERMINATE)
        assertTrue(sim.finish().gaps)
    }

    @Test
    fun `the summary of the workout before does not hide a dropout that begins right after it`() {
        val sim = Sim(Plan("a", 1, 60))
        sim.run(3000 + 57_500)
        sim.session.receive(Signal.End(EndSummary(202601010800, 2400, 5, 18, 120, 95)), sim.now)
        sim.run(500)
        sim.connect(false)
        assertTrue(sim.finish().gaps)
    }

    /** Status packets of a PM5 in Just Row at 4 m a second, one after the other. */
    private fun Session.justRow(from: Long, to: Long, state: Int = 1, began: Long = 0) {
        for (at in from..to step 250) {
            tick(at)
            val ms = if (state == 0) 0 else at - began
            receive(Signal.General(GeneralStatus(ms, (ms / 25).toInt(), 1, 0, state, 1, 0, 120)), at)
        }
    }

    private fun Session.summary(at: Long, logged: Long, meters: Int, rate: Int, recovery: Int? = null) {
        receive(Signal.End(EndSummary(logged, meters * 10, 1, rate, 120, recovery)), at)
        receive(Signal.EndMore(EndExtra(logged, rate, 198, 0)), at)
    }

    @Test
    fun `late status packets do not let in the summary of the workout before when only the app leads`() {
        val session = Session(Plan("a", 1, 40), Mode.APP_LEADS, 0, 0)
        session.justRow(0, 38_250)
        for (at in 38_300L..40_300 step 100) session.tick(at)
        assertEquals(Live.Stage.ENDING, session.stage)
        session.justRow(40_500, 41_000)
        session.summary(41_050, 1, 500, 18, 95)
        session.justRow(41_250, 44_000)
        val workout = session.workout()!!
        assertEquals(152, workout.meters)
        assertTrue(workout.gaps)
    }

    @Test
    fun `the row of someone else right after the end does not count when only the app leads`() {
        val session = Session(Plan("a", 1, 40), Mode.APP_LEADS, 0, 0)
        session.justRow(0, 41_000)
        session.justRow(41_250, 42_250, state = 11, began = 250)
        session.summary(41_550, 2, 165, 26)
        // It ends only after all of these.
        session.justRow(42_500, 42_750, state = 0)
        for (at in 42_800L..43_400 step 100) session.tick(at)
        assertEquals(Live.Stage.DONE, session.stage)
        session.justRow(43_500, 83_250, began = 43_250)
        session.justRow(83_500, 84_000, state = 11, began = 43_250)
        session.summary(84_100, 3, 161, 18)
        assertEquals(26, session.workout()!!.totals!!.strokeRate)
        session.summary(101_550, 2, 165, 26, recovery = 90)
        assertEquals(90, session.workout()!!.totals!!.recoveryBpm)
    }

    @Test
    fun `the first half of the summary counts when it comes after someone else has begun to row`() {
        val session = Session(Plan("free"), Mode.PM5_LEADS, 0, 0)
        session.justRow(0, 40_000)
        session.justRow(40_250, 40_250, state = 11)
        session.receive(Signal.EndMore(EndExtra(2, 10, 198, 0)), 40_300)
        session.justRow(40_500, 45_000, state = 11, began = 250)
        session.justRow(45_250, 49_750, state = 0)
        session.justRow(50_000, 100_000, began = 50_000)
        session.receive(Signal.End(EndSummary(2, 1610, 1, 26, 120, 90)), 100_100)
        assertEquals(Totals(26, 120, 10, 198, 0, 90), session.workout()!!.totals)
    }

    @Test
    fun `a dropout just before the stop is marked when only the app leads`() {
        val session = Session(Plan("free"), Mode.APP_LEADS, 0, 0)
        session.justRow(0, 38_750)
        session.stop(40_000)
        session.receive(Signal.Monitor(false), 41_500)
        for (at in 41_500L..61_000 step 100) session.tick(at)
        assertEquals(Live.Stage.DONE, session.stage)
        assertTrue(session.workout()!!.gaps)
    }

    @Test
    fun `the summary of the workout before is no sign that the PM5 is done`() {
        val session = Session(Plan("free"), Mode.PM5_LEADS, 0, 0)
        session.justRow(0, 30_750)
        session.summary(30_860, 1, 187, 18, 95)
        for (at in 30_900L..32_200 step 100) session.tick(at)
        session.stop(32_293)
        for (at in 32_300L..60_000 step 100) session.tick(at)
        assertEquals(Live.Stage.DONE, session.stage)
        assertTrue(session.workout()!!.gaps)
    }

    @Test
    fun `a summary counts although the PM5 also measured the rest, but not one of a later workout`() {
        val sim = Sim(Plan("a", 2, 20, 20), mode = Mode.APP_LEADS, onPm5 = Plan("free"))
        sim.run(60_000 + 10_000)
        sim.session.stop(sim.now)
        val packets = sim.pm5.receive(Csafe.TERMINATE).second
        sim.deliver(packets)
        val own = EndSummary.parse(sim.pm5.lastSummary)!!
        val totals = sim.session.workout()!!.totals!!
        for (minutes in listOf(-1, 1)) {
            // Someone rows on without the app.
            if (minutes == 1) for (state in listOf(0, 1)) {
                val status = sim.pm5.status().first { it.first == Pm5.GENERAL_STATUS }.second.copyOf().also { it[8] = state.toByte() }
                sim.session.receive(Signal.parse(Pm5.GENERAL_STATUS, status)!!, sim.now + 4000)
            }
            sim.session.receive(Signal.End(own.copy(logged = own.logged + minutes, distanceDm = sim.session.workout()!!.meters!! * 10, strokeRate = 18)), sim.now + 5000)
            sim.session.receive(Signal.EndMore(EndExtra(own.logged + minutes, 1, 1, 1)), sim.now + 5000)
            assertEquals(totals, sim.session.workout()!!.totals)
        }
    }

    @Test
    fun `sounds come with the rounds`() {
        val sim = Sim(v4)
        sim.finish()
        val changes = sim.cues.filter { it.second == Cue.CHANGE }.map { it.first / 1000.0 }
        val expected = listOf(3, 243, 423, 663, 843, 1083, 1263, 1503)
        assertEquals(expected.size, changes.size)
        expected.zip(changes).forEach { (a, b) -> assertEquals(a.toDouble(), b, 0.7) }
        assertEquals(3 * 7, sim.cues.count { it.second == Cue.TICK })
    }

    @Test
    fun `shows time, distance, pace and the round before while resting`() {
        val sim = Sim(v4)
        assertNull(sim.live.phase)
        assertEquals(240_000L, sim.live.clockMs)
        sim.run(3000 + 60_000)
        assertEquals(Phase(true, 1, 240_000), sim.live.phase)
        assertEquals(180_000.0, sim.live.clockMs.toDouble(), 400.0)
        assertEquals(250.0, sim.live.meters.toDouble(), 2.0)
        assertEquals(120_000L, sim.live.paceMs)
        assertEquals(26, sim.live.strokeRate)
        assertEquals(150, sim.live.bpm)
        sim.run(180_000 + 60_000)
        assertEquals(Phase(false, 1, 180_000), sim.live.phase)
        assertEquals(120_000.0, sim.live.clockMs.toDouble(), 500.0)
        // Light rowing in the rest does not count.
        assertEquals(1000.0, sim.live.meters.toDouble(), 2.0)
        assertEquals(120_000.0, sim.live.paceMs!!.toDouble(), 300.0)
    }

    @Test
    fun `the shown time never jumps back`() {
        for (restarts in listOf(true, false)) {
            val sim = Sim(Plan("a", 2, 60, 30), pm5 = FakePm5(restarts = restarts))
            var before = sim.live
            while (sim.session.stage != Live.Stage.DONE) {
                sim.run(200)
                val live = sim.live
                if (live.phaseIndex == before.phaseIndex && live.phase != null) {
                    assertTrue("$before $live", live.clockMs <= before.clockMs + 1)
                    assertTrue("$before $live", live.meters >= before.meters)
                }
                before = live
            }
        }
    }

    /** Runs on as the app does, and returns what the screen shows and how often it was drawn. */
    private fun Sim.show(from: Live, ms: Long, check: (live: Live, shown: Live) -> Unit = { _, _ -> }): Pair<Live, Int> {
        var shown = from
        var at = now
        var drawn = 0
        val end = now + ms
        while (now < end && session.stage != Live.Stage.DONE) {
            run(100)
            val live = live
            if (live.replaces(shown, now - at)) {
                shown = live
                at = now
                drawn++
            }
            check(live, shown)
        }
        return shown to drawn
    }

    @Test
    fun `the screen is drawn once a second, and at once when the phase changes`() {
        val sim = Sim(Plan("a", 2, 60, 30))
        val (_, drawn) = sim.show(sim.live, 200_000) { live, shown ->
            assertEquals(live.clockS, shown.clockS)
            assertEquals(live.phase, shown.phase)
            assertEquals(live.stage, shown.stage)
            assertTrue("$shown $live", live.meters - shown.meters <= 5)
        }
        assertEquals(Live.Stage.DONE, sim.session.stage)
        assertEquals(sim.seconds, drawn.toDouble(), 8.0)
    }

    @Test
    fun `the heart rate shows before the first stroke, and a lost connection within a second of the clock`() {
        val sim = Sim(v4)
        assertFalse(sim.live.replaces(sim.live, 0))
        assertEquals(150, sim.show(sim.live, 1500).first.bpm)
        assertNull(sim.live.phase)
        sim.run(10_000)
        while (sim.live.clockMs % 1000 !in 400L..600L) sim.run(10)
        for (on in listOf(false, true)) {
            val shown = sim.live
            sim.run(20)
            assertFalse(sim.live.replaces(shown, 20))
            sim.connect(on)
            assertEquals(shown.clockS, sim.live.clockS)
            assertTrue(shown.clockMs != sim.live.clockMs)
            assertTrue(sim.live.replaces(shown, 20))
        }
    }

    @Test
    fun `the numbers go on when the PM5 holds the clock`() {
        val session = Session(Plan("free"), Mode.PM5_LEADS, 0, 0)
        var shown = session.live(0)
        var at = 0L
        for (now in 100L..60_000 step 100) {
            // A pause after ten seconds, in which the heart rate falls.
            if (now % 200 == 0L) session.receive(Signal.General(GeneralStatus(minOf(now, 10_250), 400, 1, 0, 1, 1, 0, 120)), now)
            if (now % 1000 == 0L) session.receive(Signal.Strap(HeartRate(180 - (now / 1000).toInt(), true)), now)
            session.tick(now)
            val live = session.live(now)
            if (live.replaces(shown, now - at)) {
                shown = live
                at = now
            }
            if (now > 1000) assertTrue("at $now: $shown", shown.bpm!! - live.bpm!! in 0..2)
        }
        assertEquals(10, shown.clockS)
    }

    @Test
    fun `a dropped connection within a round loses nothing`() {
        for (restarts in listOf(true, false)) {
            val sim = Sim(v4, pm5 = FakePm5(restarts = restarts))
            sim.run(3000 + 60_000)
            sim.connect(false)
            sim.run(45_000)
            assertTrue(sim.live.lost)
            assertNull(sim.live.paceMs)
            assertEquals(135_000.0, sim.live.clockMs.toDouble(), 400.0)
            sim.connect(true)
            val workout = sim.finish()
            assertEquals(4000, workout.meters)
            assertFalse(workout.gaps)
            assertEquals(1000.0, workout.rounds[0].meters!!, 1.0)
        }
    }

    @Test
    fun `a connection dropped across rounds comes back in the right one`() {
        for (restarts in listOf(true, false)) {
            val sim = Sim(v4, pm5 = FakePm5(restarts = restarts))
            sim.run(3000 + 200_000)
            sim.connect(false)
            // back 20 s before the end of round 2
            sim.run(40_000 + 180_000 + 220_000)
            assertEquals(Phase(true, 2, 240_000), sim.live.phase)
            sim.connect(true)
            sim.run(5000)
            assertEquals(Phase(true, 2, 240_000), sim.live.phase)
            val workout = sim.finish()
            // The total of the PM5 closes the gap.
            assertEquals(4000, workout.meters)
            assertFalse(workout.gaps)
            assertEquals(listOf(1000, 1000, 1000, 1000), workout.rounds.map { (it.meters!! + 0.5).toInt() })
        }
    }

    @Test
    fun `without the PM5 at the end the workout is complete but the distance is marked`() {
        val sim = Sim(v4)
        sim.run(3000 + 240_000 + 100_000)
        sim.connect(false)
        val workout = sim.finish()
        assertEquals(4, workout.rounds.size)
        assertEquals(List(4) { 240_000L }, workout.rounds.map { it.ms })
        assertEquals(1000.0, workout.meters!!.toDouble(), 2.0)
        assertTrue(workout.gaps)
        // The end of the plan, and the time the PM5 gets to come back.
        assertEquals(1503.0 + 20, sim.seconds, 1.0)
    }

    @Test
    fun `a connection dropped over the finish still gets the distance`() {
        for (plan in listOf(v4, Plan.BUILT_IN[2])) for (restarts in listOf(true, false)) for (noticed in listOf(true, false)) {
            val sim = Sim(plan, pm5 = FakePm5(restarts = restarts))
            sim.run(3000 + plan.totalS!! * 1000L - 4000)
            if (noticed) sim.connect(false) else sim.connected = false
            sim.run(12_000)
            assertEquals(Live.Stage.ENDING, sim.session.stage)
            assertTrue(sim.live.lost)
            sim.connect(true)
            val workout = sim.finish()
            assertEquals(sim.pm5.meters, workout.meters!!.toDouble(), 1.0)
            assertFalse(workout.gaps)
            assertEquals(3.0 + plan.totalS!! + 8 + 3, sim.seconds, 1.0)
        }
    }

    @Test
    fun `a PM5 that stays away at the finish is waited for only a moment, and the distance is marked`() {
        for (noticed in listOf(true, false)) {
            val sim = Sim(v4)
            sim.run(3000 + 1_500_000 - 4000)
            if (noticed) sim.connect(false) else sim.connected = false
            assertTrue(sim.finish().gaps)
            assertEquals(1523.0, sim.seconds, 6.0)
        }
        val sim = Sim(v4)
        sim.run(3000 + 1_500_000 - 4000)
        sim.connect(false)
        sim.run(8000)
        sim.session.stop(sim.now)
        assertEquals(Live.Stage.DONE, sim.session.stage)
        assertTrue(sim.session.workout()!!.gaps)
    }

    @Test
    fun `stopped while the PM5 is away, it ends when it is back`() {
        val sim = Sim(Plan.BUILT_IN[3])
        sim.run(3000 + 600_000)
        sim.connect(false)
        sim.run(2000)
        sim.session.stop(sim.now)
        sim.run(6000)
        assertEquals(602_000.0, sim.live.clockMs.toDouble(), 500.0)
        sim.connect(true)
        sim.run(500)
        sim.deliver(sim.pm5.receive(Csafe.TERMINATE).second)
        val workout = sim.finish()
        assertEquals(sim.pm5.meters, workout.meters!!.toDouble(), 1.0)
        assertFalse(workout.gaps)
    }

    @Test
    fun `the summary counts even when it is the first thing heard after a dropout`() {
        for (gone in listOf(6000L, 600L)) {
            val sim = Sim(v4)
            sim.run(3000 + 60_000)
            sim.connect(false)
            sim.run(500)
            sim.session.stop(sim.now)
            sim.run(gone)
            sim.connected = true
            sim.session.receive(Signal.Monitor(true), sim.now)
            sim.deliver(sim.pm5.receive(Csafe.TERMINATE).second.filter { it.first == Pm5.SUMMARY })
            val workout = sim.session.apply { tick(sim.now) }.workout()!!
            assertEquals(sim.pm5.meters, workout.meters!!.toDouble(), 1.0)
            assertFalse(workout.gaps)
        }
    }

    @Test
    fun `stopped while the PM5 is away and goes on into the rest, its meters there do not count`() {
        for (terminated in listOf(true, false)) {
            val sim = Sim(v4)
            sim.run(3000 + 239_000)
            sim.connect(false)
            sim.run(500)
            sim.session.stop(sim.now)
            sim.run(16_000)
            sim.connect(true)
            sim.run(500)
            if (terminated) sim.deliver(sim.pm5.receive(Csafe.TERMINATE).second)
            val workout = sim.finish()
            assertEquals(if (terminated) 1000.0 else 995.0, workout.meters!!.toDouble(), 1.0)
            assertEquals(!terminated, workout.gaps)
        }
    }

    @Test
    fun `an impossible jump at the end does not count as meters`() {
        val sim = Sim(v4)
        sim.run(3000 + 1_500_000 - 4000)
        sim.connect(false)
        sim.run(12_000)
        // As if the PM5 now showed the total instead of the last round.
        val total = sim.pm5.status().first { it.first == Pm5.GENERAL_STATUS }.second
        total[3] = (40_000 and 0xFF).toByte()
        total[4] = (40_000 shr 8).toByte()
        sim.session.receive(Signal.Monitor(true), sim.now)
        sim.session.receive(Signal.parse(Pm5.GENERAL_STATUS, total)!!, sim.now)
        val workout = sim.finish()
        assertTrue(workout.gaps)
        assertTrue("${workout.meters}", workout.meters!! in 2990..4000)
    }

    @Test
    fun `stopped early in the app`() {
        val sim = Sim(v4)
        sim.run(3000 + 240_000 + 180_000 + 120_000)
        sim.session.stop(sim.now)
        sim.deliver(sim.pm5.receive(Csafe.TERMINATE).second)
        val workout = sim.finish()
        assertEquals(1500, workout.meters)
        assertEquals(2, workout.stoppedIn)
        assertEquals(120_000.0, workout.rounds[1].ms.toDouble(), 500.0)
        assertEquals(
            "## Rowing Machine\n1 rounds of 4 min\nwith 3 min rest\n1500 m\nnote: VO2max, stopped in round 2",
            workout.logEntry(),
        )
    }

    @Test
    fun `stopped early on the PM5, in a round and in a rest`() {
        for ((at, stopped, rounds) in listOf(Triple(100_000L, 1, 1), Triple(300_000L, 0, 1))) {
            val sim = Sim(v4)
            sim.run(3000 + at)
            sim.deliver(sim.pm5.receive(Csafe.TERMINATE).second)
            val workout = sim.finish()
            assertEquals(stopped, workout.stoppedIn)
            assertEquals(rounds, workout.rounds.size)
        }
    }

    @Test
    fun `nothing is kept when stopped before the first stroke`() {
        val sim = Sim(v4)
        sim.run(1000)
        sim.session.stop(sim.now)
        assertEquals(Live.Stage.DONE, sim.session.stage)
        assertNull(sim.session.workout())
    }

    @Test
    fun `steady and free rows`() {
        val steady = Sim(Plan.BUILT_IN[2]).finish()
        assertEquals("## Rowing Machine\n25 min\n6250 m\nnote: Zone 2", steady.logEntry())

        val free = Sim(Plan.BUILT_IN[3])
        free.run(3000 + 600_000)
        assertEquals(600_000.0, free.live.clockMs.toDouble(), 500.0)
        free.session.stop(free.now)
        free.deliver(free.pm5.receive(Csafe.TERMINATE).second)
        val workout = free.finish()
        assertEquals("## Rowing Machine\n10 min\n2500 m", workout.logEntry())
        assertEquals(0, workout.stoppedIn)
    }

    @Test
    fun `the app keeps the time when the PM5 did not take the plan`() {
        val sim = Sim(v4, Mode.APP_LEADS, onPm5 = Plan("free"))
        val workout = sim.finish()
        assertEquals(4000.0, workout.meters!!.toDouble(), 3.0)
        assertEquals(1503.0, sim.seconds, 1.0)
        assertFalse(workout.gaps)
    }

    @Test
    fun `without a PM5 it starts after five seconds and records heart rate`() {
        val sim = Sim(v4, Mode.ALONE, onPm5 = null)
        assertEquals(5000L, sim.live.clockMs)
        val workout = sim.finish()
        assertEquals(1505.0, sim.seconds, 0.5)
        assertFalse(workout.pm5)
        assertNull(workout.meters)
        assertEquals(150, workout.beats.averageBpm)
        assertEquals(1500_000.0, workout.beats.values.sum().toDouble(), 2000.0)
        assertEquals("## Rowing Machine\n4 rounds of 4 min\nwith 3 min rest\nnote: VO2max", workout.logEntry())
        assertEquals(4372, workout.copy(corrected = 4372).meters)
    }

    @Test
    fun `keeps who measured the heart rate`() {
        val strap = Sim(Plan("a", 1, 60))
        strap.recording = mutableListOf(Entry.Note(-9, "app", "found STRAP \"Strap 0A1B2C3D\", signal -60"))
        val workout = strap.finish()
        assertEquals("", strap.session.trace().heartFrom)
        assertEquals("Strap", replay(workout, strap.recording!!).second.heartFrom)
        // With a second strap nearby, it is not known which one it was.
        val two = strap.recording!! + Entry.Note(-8, "app", "found STRAP \"Other 11112222\", signal -70")
        assertEquals("", replay(workout, two).second.heartFrom)

        val unnamed = listOf(Entry.Note(-9, "app", "found STRAP \"null\", signal -60")) + strap.recording!!.drop(1)
        assertEquals("", replay(workout, unnamed).second.heartFrom)

        val sim = Sim(v4, strap = false)
        sim.run(10_000)
        assertNull(sim.session.trace().heartFrom)
        val status = "d20400" + "c911" + "1b" + "ab" + "e42a" + "022b" + "2300" + "ba4500" + "00"
        sim.session.receive(Signal.parse(Pm5.ADDITIONAL_STATUS, status.hexToBytes())!!, sim.now)
        assertEquals(Trace.PM5, sim.session.trace().heartFrom)
        // The strap itself is the better answer, also if the PM5 goes on.
        sim.session.receive(Signal.Strap(HeartRate(140, null), "Strap 0A1B2C3D"), sim.now)
        sim.session.receive(Signal.parse(Pm5.ADDITIONAL_STATUS, status.hexToBytes())!!, sim.now + 60_000)
        assertEquals("Strap", sim.session.trace().heartFrom)
    }

    @Test
    fun `old heart rates do not count`() {
        val sim = Sim(v4, strap = false)
        sim.run(10_000)
        assertNull(sim.live.bpm)
        sim.session.receive(Signal.Strap(HeartRate(140, null)), sim.now)
        assertEquals(140, sim.live.bpm)
        sim.run(6000)
        assertNull(sim.live.bpm)
        sim.session.receive(Signal.Strap(HeartRate(140, false)), sim.now)
        assertNull(sim.live.bpm)
    }

    @Test
    fun `a PM5 that was switched off does not disturb the time`() {
        val sim = Sim(v4)
        sim.run(3000 + 100_000)
        // Back in its menu, it reports a waiting state and no distance.
        val idle = FakePm5().status()
        repeat(4 * 200) {
            sim.connected = false
            sim.run(250)
            sim.connected = true
            sim.deliver(idle)
        }
        assertEquals(Phase(false, 1, 180_000), sim.live.phase)
        assertEquals(400, sim.live.meters / 50 * 50)
        sim.connect(false)
        assertTrue(sim.finish().gaps)
    }
}
