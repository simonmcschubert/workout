package io.github.simonmcschubert.workout

import android.content.Context
import android.content.pm.PackageManager
import android.health.connect.HealthConnectException
import android.health.connect.HealthConnectManager
import android.health.connect.HealthPermissions
import android.health.connect.InsertRecordsResponse
import android.health.connect.RecordIdFilter
import android.health.connect.datatypes.Device
import android.health.connect.datatypes.DistanceRecord
import android.health.connect.datatypes.ExerciseLap
import android.health.connect.datatypes.ExerciseSegment
import android.health.connect.datatypes.ExerciseSegmentType
import android.health.connect.datatypes.ExerciseSessionRecord
import android.health.connect.datatypes.ExerciseSessionType
import android.health.connect.datatypes.HeartRateRecord
import android.health.connect.datatypes.Metadata
import android.health.connect.datatypes.PowerRecord
import android.health.connect.datatypes.Record
import android.health.connect.datatypes.SpeedRecord
import android.health.connect.datatypes.TotalCaloriesBurnedRecord
import android.health.connect.datatypes.units.Energy
import android.health.connect.datatypes.units.Length
import android.health.connect.datatypes.units.Power
import android.health.connect.datatypes.units.Velocity
import android.os.OutcomeReceiver
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.simonmcschubert.workout.core.Trace
import io.github.simonmcschubert.workout.core.Workout
import java.time.Instant
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Writes the workouts to Health Connect, where health apps read them, through
 * Android itself without a library. Only what the rower allows is written.
 */
class HealthConnect(private val context: Context, private val store: Store) {
    private val manager: HealthConnectManager? = context.getSystemService(HealthConnectManager::class.java)
    private val executor = Dispatchers.Default.asExecutor()

    /** Two at once would write the same workout twice. */
    private val one = Mutex()

    val available get() = manager != null

    var state by mutableStateOf(State.OFF)
        private set

    /** When it last took a workout, in ms since 1970. */
    var syncedAt by mutableStateOf(store.healthSyncedAt)
        private set

    /** While workouts are being written. */
    var busy by mutableStateOf(false)
        private set

    enum class State { OFF, PARTLY, ON, FAILED }

    private fun allowed(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** Writes every workout that is new or changed, and removes deleted ones. What fails is tried again the next time. */
    suspend fun sync() = alone {
        val manager = manager ?: return@alone
        val allowed = PERMISSIONS.values.toSet().filter(::allowed)
        // With more access than before, all workouts have to be written once more.
        store.healthAccess(allowed.toSet())
        val types = types()
        state = working(types)
        if (types.isEmpty()) return@alone
        for (startedAt in store.deleted()) attempt {
            delete(manager, startedAt, types)
            // Types without access may still be there.
            if (types.size == PERMISSIONS.size) store.forget(startedAt)
        }
        for (startedAt in store.unsynced()) attempt { write(manager, startedAt, types) }
    }

    /**
     * Writes this workout, also when Health Connect already has it: a newer version replaces
     * the old one. Returns whether Health Connect took it. If not, [sync] tries again.
     */
    suspend fun sync(startedAt: Long): Boolean = alone {
        val manager = manager ?: return@alone false
        val types = types()
        if (types.isEmpty()) return@alone false
        store.writeAgain(startedAt)
        var done = false
        attempt { done = write(manager, startedAt, types) }
        // An earlier failure is over once nothing is left to do.
        if (done && store.unsynced().isEmpty() && store.deleted().isEmpty()) state = working(types)
        done
    }

    private suspend fun <T> alone(action: suspend () -> T): T = one.withLock {
        busy = true
        try {
            action()
        } finally {
            busy = false
        }
    }

    private fun types() = PERMISSIONS.filterValues(::allowed).keys

    private fun working(types: Set<Class<out Record>>) =
        if (types.isEmpty()) State.OFF else if (types.size < PERMISSIONS.size) State.PARTLY else State.ON

    /** Returns whether there was something to write. */
    private suspend fun write(manager: HealthConnectManager, startedAt: Long, types: Set<Class<out Record>>): Boolean {
        // Read before writing: a change made meanwhile is written the next time.
        val (workout, trace, version) = store.forHealth(startedAt) ?: return false
        val records = records(workout, trace, version).filter { it.javaClass in types }
        // A restored workout may have less than before.
        delete(manager, startedAt, types - records.map { it.javaClass }.toSet())
        if (records.isEmpty()) return false
        await<InsertRecordsResponse> { manager.insertRecords(records, executor, it) }
        store.synced(startedAt, version)
        syncedAt = System.currentTimeMillis()
        store.healthSyncedAt = syncedAt
        return true
    }

    private suspend fun delete(manager: HealthConnectManager, startedAt: Long, types: Set<Class<out Record>>) {
        val ids = types.map { RecordIdFilter.fromClientRecordId(it, id(startedAt, it)) }
        if (ids.isNotEmpty()) await<Void?> { manager.deleteRecords(ids, executor, it) }
    }

    private suspend fun attempt(action: suspend () -> Unit) = try {
        action()
    } catch (e: HealthConnectException) {
        failed(e)
    } catch (e: SecurityException) {
        failed(e)
    } catch (e: IllegalArgumentException) {
        // Android refuses some values, such as times ahead of the phone's clock.
        failed(e)
    }

    private fun failed(e: Exception) {
        Log.w("Workout", "Health Connect", e)
        state = State.FAILED
    }

    private suspend fun <T> await(call: (OutcomeReceiver<T, HealthConnectException>) -> Unit): T = suspendCancellableCoroutine { answer ->
        call(object : OutcomeReceiver<T, HealthConnectException> {
            override fun onResult(result: T) = answer.resume(result)
            override fun onError(error: HealthConnectException) = answer.resumeWithException(error)
        })
    }

    companion object {
        /** One record of each type per workout. */
        private val PERMISSIONS: Map<Class<out Record>, String> = mapOf(
            ExerciseSessionRecord::class.java to HealthPermissions.WRITE_EXERCISE,
            HeartRateRecord::class.java to HealthPermissions.WRITE_HEART_RATE,
            DistanceRecord::class.java to HealthPermissions.WRITE_DISTANCE,
            TotalCaloriesBurnedRecord::class.java to HealthPermissions.WRITE_TOTAL_CALORIES_BURNED,
            PowerRecord::class.java to HealthPermissions.WRITE_POWER,
            SpeedRecord::class.java to HealthPermissions.WRITE_SPEED,
        )

        val ALL: List<String> = PERMISSIONS.values.toList()

        private val PM5: Device = Device.Builder().setManufacturer("Concept2").setModel("PM5").build()

        /** See [Trace.heartFrom]. What the PM5 received came from a strap that it does not name. */
        private fun heartDevice(from: String): Device =
            if (from == Trace.PM5) PM5 else Device.Builder().setType(Device.DEVICE_TYPE_CHEST_STRAP).apply { if (from.isNotEmpty()) setModel(from) }.build()

        /** The same id again replaces a record instead of adding one. */
        private fun id(startedAt: Long, type: Class<out Record>) = "workout-$startedAt-${type.simpleName}"

        /**
         * Meters, calories, power and speed are those of the rounds without the rests,
         * as on the PM5. The heart rate is complete, from the tap on Start to the last
         * reading after the end. Each record names the device that measured it.
         */
        fun records(workout: Workout, trace: Trace, version: Long): List<Record> {
            fun time(ms: Long): Instant = Instant.ofEpochMilli(workout.startedAt + ms)
            fun meta(type: Class<out Record>, device: Device? = PM5.takeIf { workout.pm5 }, typed: Boolean = false) = Metadata.Builder()
                .setClientRecordId(id(workout.startedAt, type)).setClientRecordVersion(version)
                .setRecordingMethod(if (typed) Metadata.RECORDING_METHOD_MANUAL_ENTRY else Metadata.RECORDING_METHOD_ACTIVELY_RECORDED)
                .apply { if (device != null) setDevice(device) }.build()

            val heart = trace.heart.filterValues { it in 1..300 }.toSortedMap()
            return buildList {
                if (heart.isNotEmpty()) {
                    val samples = heart.map { (ms, bpm) -> HeartRateRecord.HeartRateSample(bpm.toLong(), time(ms)) }
                    add(HeartRateRecord.Builder(meta(HeartRateRecord::class.java, trace.heartFrom?.let(::heartDevice)), time(heart.firstKey()), time(heart.lastKey() + 1), samples).build())
                }
                val begin = workout.beginMs ?: return@buildList
                val end = workout.endMs?.takeIf { it > begin } ?: return@buildList
                add(session(workout, trace, begin, end, meta(ExerciseSessionRecord::class.java), ::time))
                workout.meters?.takeIf { it > 0 }?.let {
                    val typed = workout.corrected != null
                    val meta = if (typed) meta(DistanceRecord::class.java, null, true) else meta(DistanceRecord::class.java)
                    add(DistanceRecord.Builder(meta, time(begin), time(end), Length.fromMeters(it.toDouble())).build())
                }
                workout.totals?.kcal?.takeIf { it > 0 }?.let {
                    // Health Connect counts in small calories.
                    val energy = Energy.fromCalories(it * 1000.0)
                    add(TotalCaloriesBurnedRecord.Builder(meta(TotalCaloriesBurnedRecord::class.java), time(begin), time(end), energy).build())
                }
                val strokes = workout.rounds.flatMap(trace::strokesIn).distinctBy { it.at }
                val power = strokes.mapNotNull { s -> s.watts?.takeIf { it > 0 }?.let { PowerRecord.PowerRecordSample(Power.fromWatts(it.toDouble()), time(s.at)) } }
                if (power.isNotEmpty()) add(PowerRecord.Builder(meta(PowerRecord::class.java), time(begin), time(end + 1), power).build())
                val speed = strokes.mapNotNull { s -> s.speed?.let { SpeedRecord.SpeedRecordSample(Velocity.fromMetersPerSecond(it / 1000.0), time(s.at)) } }
                if (speed.isNotEmpty()) add(SpeedRecord.Builder(meta(SpeedRecord::class.java), time(begin), time(end + 1), speed).build())
            }
        }

        /**
         * With a lap for each round, and rowing and rest as segments. The title names the sport,
         * because health apps show it instead of the type.
         */
        private fun session(workout: Workout, trace: Trace, begin: Long, end: Long, meta: Metadata, time: (Long) -> Instant): ExerciseSessionRecord {
            val laps = mutableListOf<ExerciseLap>()
            val segments = mutableListOf<ExerciseSegment>()
            workout.rounds.forEachIndexed { i, round ->
                val next = workout.rounds.getOrNull(i + 1)?.at
                val from = round.at ?: return@forEachIndexed
                val to = minOf(from + round.ms, next ?: end)
                if (to <= from) return@forEachIndexed
                laps += ExerciseLap.Builder(time(from), time(to)).apply {
                    round.meters?.takeIf { it > 0 }?.let { setLength(Length.fromMeters(it)) }
                }.build()
                segments += ExerciseSegment.Builder(time(from), time(to), ExerciseSegmentType.EXERCISE_SEGMENT_TYPE_ROWING_MACHINE)
                    .setRepetitionsCount(trace.strokesIn(round).size).build()
                if (next != null && next > to) segments += ExerciseSegment.Builder(time(to), time(next), ExerciseSegmentType.EXERCISE_SEGMENT_TYPE_REST).build()
            }
            val facts = listOfNotNull(
                workout.plan.note.takeIf { it.isNotEmpty() },
                workout.totals?.let { "${it.strokeRate} strokes/min" },
                workout.totals?.let { "drag factor ${it.dragFactor}" },
                workout.totals?.restMeters?.takeIf { it > 0 }?.let { "$it m in the rests" },
            )
            return ExerciseSessionRecord.Builder(meta, time(begin), time(end), ExerciseSessionType.EXERCISE_SESSION_TYPE_ROWING_MACHINE)
                .setTitle("Rowing: ${workout.plan.title}").setNotes(facts.joinToString()).setLaps(laps).setSegments(segments).build()
        }
    }
}
