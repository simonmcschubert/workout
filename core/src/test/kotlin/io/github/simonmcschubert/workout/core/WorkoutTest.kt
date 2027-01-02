package io.github.simonmcschubert.workout.core

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class WorkoutTest {
    private val workout = Workout(
        startedAt = 1_798_000_000_000, plan = Plan.BUILT_IN[0],
        rounds = List(4) { Round(240_000, 1093.0, mapOf(150 to 100_000L, 171 to 140_000L)) },
        beats = mapOf(100 to 60_000L, 150 to 400_000L, 171 to 500_000L), measured = 4372,
    )

    @Test
    fun `average, maximum and zones follow the limits`() {
        assertEquals(158, workout.beats.averageBpm)
        assertEquals(171, workout.beats.maxBpm)
        assertEquals(listOf(60_000L, 0L, 400_000L, 0L, 500_000L), Zones().times(workout.beats))
        assertEquals(listOf(60_000L, 0L, 0L, 900_000L, 0L), Zones(listOf(110, 125, 140, 175)).times(workout.beats))
        assertNull(emptyMap<Int, Long>().averageBpm)
    }

    @Test
    fun `a corrected distance changes pace and entry, not the measurement`() {
        assertEquals("1:49.8", pace(workout.paceMs!!))
        val corrected = workout.copy(corrected = 4400)
        assertEquals("1:49.1", pace(corrected.paceMs!!))
        assertEquals("4400 m", corrected.logEntry().lines()[3])
        assertEquals(4372, corrected.measured)
    }

    @Test
    fun `speed shows in watts unless set to pace`() {
        assertEquals(SpeedUnit.WATTS, Settings().unit)
        // The values of Concept2's calculator.
        assertEquals(listOf("203", "480", "25"), listOf(120_000L, 90_000L, 240_000L).map { SpeedUnit.WATTS.show(it) })
        assertEquals("1:49.8", SpeedUnit.PACE.show(109_800))
        assertEquals("1:50", SpeedUnit.PACE.show(109_800, tenths = false))
    }

    @Test
    fun `short rounds are logged in seconds`() {
        val plan = Plan("a", 8, 20, 10)
        val short = workout.copy(plan = plan, rounds = List(8) { Round(20_000, 90.0) }, measured = 720)
        assertEquals("## Rowing Machine\n8 rounds of 20 sec\nwith 10 sec rest\n720 m", short.logEntry())
        assertEquals("90 sec", duration(90))
    }

    @Test
    fun `stopped in the first round it is no interval workout`() {
        val first = workout.copy(rounds = listOf(Round(130_000, 600.0)), measured = 600, stoppedIn = 1)
        assertEquals("## Rowing Machine\n2 min\n600 m\nnote: VO2max, stopped in round 1", first.logEntry())
    }

    private fun Backup.text() = ByteArrayOutputStream().also(::write).toString()

    private fun read(text: String, onTrace: (Long, Trace) -> Unit = { _, _ -> }) = Backup.read(text.byteInputStream(), onTrace)

    private fun Map<Long, Trace>.each() = Traces { put -> forEach { (startedAt, trace) -> put(startedAt, AppJson.encodeToString(trace)) } }

    @Test
    fun `a backup comes back unchanged`() {
        val settings = Settings(Zones(listOf(1, 2, 3, 4).map { it + 100 }), unit = SpeedUnit.PACE)
        val traces = mapOf(
            workout.startedAt to Trace(mapOf(850L to 120, 1850L to 121), listOf(Stroke(900, 1, watts = 200)), "Übung ♥"),
            workout.startedAt + 1 to Trace(),
        )
        val found = mutableMapOf<Long, Trace>()
        val backup = read(Backup(Backup.VERSION, listOf(workout), Plan.BUILT_IN, settings, traces.each()).text(), found::put)!!
        assertEquals(listOf(workout), backup.workouts)
        assertEquals(Plan.BUILT_IN, backup.plans)
        assertEquals(settings, backup.settings)
        assertEquals(traces, found)
    }

    @Test
    fun `a backup from before it was written in parts comes back`() {
        val text = """{"workoutBackup":1,"workouts":[],"plans":[],"settings":{"zones":{"starts":[114,133,152,171]},"sound":true,"zone2Min":25,"unit":"WATTS"},""" +
            """"traces":{"1798000000000":{"heart":{"850":120},"strokes":[],"heartFrom":null},"1798000000001":{"heart":{},"strokes":[],"heartFrom":"PM5"}}}"""
        val traces = mapOf(1_798_000_000_000 to Trace(mapOf(850L to 120)), 1_798_000_000_001 to Trace(heartFrom = Trace.PM5))
        val found = mutableMapOf<Long, Trace>()
        assertEquals(0, read(text, found::put)!!.workouts.size)
        assertEquals(traces, found)
        // And older versions can read what this one writes.
        assertEquals(text, Backup(1, emptyList(), emptyList(), Settings(), traces.each()).text())
    }

    /** Otherwise many workouts do not fit into the memory of the app. */
    @Test
    fun `a backup is written and read one trace at a time`() {
        val trace = AppJson.encodeToString(Trace(List(10_000) { it * 1000L to 120 }.toMap()))
        val size = trace.length
        val to = ByteArrayOutputStream()
        Backup(1, emptyList(), emptyList(), Settings(), Traces { put ->
            for (i in 0 until 5) {
                assertEquals("before trace $i", i, (to.size() + size / 2) / size)
                put(i.toLong(), trace)
            }
        }).write(to)
        val from = to.toByteArray().inputStream()
        Backup.read(from) { i, _ -> assertEquals("after trace $i", 4 - i.toInt(), (from.available() + size / 2) / size) }!!
    }

    @Test
    fun `a backup spells out the defaults, and old ones without a field stay readable`() {
        val text = Backup(1, emptyList(), emptyList(), Settings()).text()
        assertEquals(true, "\"starts\":[114,133,152,171]" in text)
        assertEquals(Settings(), read("{\"workoutBackup\":1,\"workouts\":[],\"plans\":[],\"settings\":{}}")!!.settings)
    }

    @Test
    fun `other files are no backup`() {
        val good = Backup(1, emptyList(), emptyList(), Settings(), mapOf(1L to Trace()).each()).text()
        for (text in listOf("", "{}", "[]", "hello", good.dropLast(1), good.dropLast(3), "$good}", good.replace(":1,", ":2,"), good.replace("[]", "[{}]"))) {
            assertNull(text, read(text))
        }
        // A plan outside the limits must not reach the PM5.
        assertNull(read(good.replace("\"plans\":[]", "\"plans\":[{\"id\":\"a\",\"rounds\":99,\"workS\":60,\"restS\":60}]")))
    }

    @Test
    fun `plans and zones stay within the limits of the PM5`() {
        assertThrows(IllegalArgumentException::class.java) { Plan("a", 51, 60, 60) }
        assertThrows(IllegalArgumentException::class.java) { Plan("a", 4, 10, 60) }
        assertThrows(IllegalArgumentException::class.java) { Plan("a", 4, 60, 0) }
        assertThrows(IllegalArgumentException::class.java) { Zones(listOf(120, 110, 150, 170)) }
        assertEquals(25 * 60, Plan.BUILT_IN[0].totalS)
        assertEquals(listOf("4 × 4 min", "4 × 3 min", "Steady", "Free row"), Plan.BUILT_IN.map { it.title })
    }
}
