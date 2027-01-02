package io.github.simonmcschubert.workout

import android.content.Context
import androidx.core.content.edit
import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import io.github.simonmcschubert.workout.core.AppJson
import io.github.simonmcschubert.workout.core.Backup
import io.github.simonmcschubert.workout.core.Plan
import io.github.simonmcschubert.workout.core.Settings
import io.github.simonmcschubert.workout.core.Trace
import io.github.simonmcschubert.workout.core.Traces
import io.github.simonmcschubert.workout.core.Workout
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** [data] is the workout as JSON, the same as in the backup. */
@Entity(tableName = "workout")
data class WorkoutRow(@PrimaryKey val startedAt: Long, val finished: Boolean, val data: String)

/**
 * The course of a workout, as JSON. It is a table of its own, because the list of
 * workouts is read often. [changedAt] is newer than [syncedAt] until Health Connect has it.
 */
@Entity(tableName = "trace")
data class TraceRow(@PrimaryKey val startedAt: Long, val data: String, val changedAt: Long, val syncedAt: Long = 0)

@Entity(tableName = "plan")
data class PlanRow(@PrimaryKey val id: String, val data: String)

@Dao
interface Rows {
    @Query("SELECT * FROM workout WHERE finished ORDER BY startedAt DESC")
    fun workouts(): Flow<List<WorkoutRow>>

    @Query("SELECT * FROM workout WHERE NOT finished ORDER BY startedAt")
    suspend fun unfinished(): List<WorkoutRow>

    @Query("SELECT * FROM workout WHERE startedAt = :startedAt")
    suspend fun workout(startedAt: Long): WorkoutRow?

    @Query("SELECT * FROM workout WHERE finished AND startedAt NOT IN (SELECT startedAt FROM trace)")
    suspend fun withoutTrace(): List<WorkoutRow>

    @Query("SELECT data FROM trace WHERE startedAt = :startedAt")
    fun trace(startedAt: Long): Flow<String?>

    @Query("SELECT * FROM trace WHERE startedAt = :startedAt")
    suspend fun traceRow(startedAt: Long): TraceRow?

    /** For [Backup.write] and [Backup.read], which cannot wait for a suspending function. */
    @Query("SELECT * FROM trace WHERE startedAt = :startedAt")
    fun traceRowNow(startedAt: Long): TraceRow?

    @Upsert
    fun putTraceNow(trace: TraceRow)

    @Query("SELECT startedAt FROM trace")
    suspend fun traces(): List<Long>

    @Query("SELECT startedAt FROM trace WHERE changedAt > syncedAt ORDER BY startedAt")
    suspend fun unsynced(): List<Long>

    /** Finished workouts that Health Connect does not have as they are now, also those without a course, which never go there. */
    @Query("SELECT startedAt FROM workout WHERE finished AND startedAt NOT IN (SELECT startedAt FROM trace WHERE syncedAt >= changedAt)")
    fun notInHealth(): Flow<List<Long>>

    @Query("UPDATE trace SET syncedAt = :version WHERE startedAt = :startedAt")
    suspend fun synced(startedAt: Long, version: Long)

    @Query("UPDATE trace SET changedAt = max(:now, changedAt + 1) WHERE startedAt = :startedAt")
    suspend fun changed(startedAt: Long, now: Long)

    @Query("UPDATE trace SET changedAt = max(:now, changedAt + 1)")
    suspend fun allChanged(now: Long)

    @Upsert
    suspend fun putTraces(traces: List<TraceRow>)

    @Query("DELETE FROM trace WHERE startedAt = :startedAt")
    suspend fun deleteTrace(startedAt: Long)

    @Query("SELECT * FROM plan ORDER BY id")
    fun plans(): Flow<List<PlanRow>>

    @Upsert
    suspend fun put(workouts: List<WorkoutRow>)

    @Upsert
    suspend fun putPlans(plans: List<PlanRow>)

    @Query("DELETE FROM workout WHERE startedAt = :startedAt")
    suspend fun delete(startedAt: Long)

    @Query("DELETE FROM plan WHERE id = :id")
    suspend fun deletePlan(id: String)

    /** [merge] gets the new and the present data of a workout that is already there. */
    @Transaction
    suspend fun putAll(workouts: List<WorkoutRow>, plans: List<PlanRow>, merge: (String, String) -> String) {
        put(workouts.map { new -> workout(new.startedAt)?.let { new.copy(data = merge(new.data, it.data)) } ?: new })
        putPlans(plans)
    }

    @Transaction
    suspend fun put(workout: WorkoutRow, trace: TraceRow) {
        put(listOf(workout))
        putTraces(listOf(trace))
    }

    /** Changes the workout as it is now, and does nothing when it was deleted. */
    @Transaction
    suspend fun change(startedAt: Long, trace: TraceRow?, now: Long, change: (String) -> String) {
        val row = workout(startedAt) ?: return
        put(listOf(row.copy(data = change(row.data))))
        if (trace != null) putTraces(listOf(trace)) else changed(startedAt, now)
    }

    @Transaction
    suspend fun deleteAll(startedAt: Long) {
        delete(startedAt)
        deleteTrace(startedAt)
    }
}

@Database(entities = [WorkoutRow::class, PlanRow::class, TraceRow::class], version = 2, autoMigrations = [AutoMigration(1, 2)])
abstract class AppDatabase : RoomDatabase() {
    abstract fun rows(): Rows
}

/**
 * Android's default leaves what was just saved in memory for some seconds. That
 * survives a crash of the app, but not an empty battery.
 */
private object Durable : RoomDatabase.Callback() {
    override fun onOpen(db: SupportSQLiteDatabase) = db.execSQL("PRAGMA synchronous = FULL")
}

class Store(context: Context) {
    private val database = Room.databaseBuilder(context, AppDatabase::class.java, "workout.db").addCallback(Durable).build()
    private val rows = database.rows()
    private val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** What [workouts] read last, so that it only decodes what has changed. */
    @Volatile
    private var known = emptyMap<WorkoutRow, Workout>()

    val workouts: Flow<List<Workout>> = rows.workouts().distinctUntilChanged().map { list ->
        val before = known
        list.associateWith { before[it] ?: AppJson.decodeFromString<Workout>(it.data) }.also { known = it }.values.toList()
    }.flowOn(Dispatchers.Default)

    /** The rower's own plans; the built-in ones are part of the app. */
    val plans: Flow<List<Plan>> = rows.plans().map { list -> list.map { AppJson.decodeFromString(it.data) } }

    private val _settings = MutableStateFlow(
        preferences.getString(SETTINGS, null)?.let { AppJson.decodeFromString<Settings>(it) } ?: Settings(),
    )
    val settings: StateFlow<Settings> = _settings

    fun change(settings: Settings) {
        _settings.value = settings
        preferences.edit { putString(SETTINGS, AppJson.encodeToString(settings)) }
    }

    /** The plan chosen last, which the start screen offers again. */
    var chosenPlan: String?
        get() = preferences.getString(CHOSEN, null)
        set(id) = preferences.edit { putString(CHOSEN, id) }

    /** True once the first steps were seen or skipped. */
    var guided: Boolean
        get() = preferences.getBoolean(GUIDED, false)
        set(seen) = preferences.edit { putBoolean(GUIDED, seen) }

    suspend fun save(workout: Workout, finished: Boolean) = rows.put(listOf(row(workout, finished)))

    /** A finished workout with its course. */
    suspend fun save(workout: Workout, trace: Trace) = rows.put(row(workout, true), row(workout.startedAt, trace))

    suspend fun correct(startedAt: Long, meters: Int?) = change(startedAt) { it.copy(corrected = meters) }

    /** Adds what arrived after the end. A corrected distance stays, and so does a deletion. */
    suspend fun complete(workout: Workout, trace: Trace) = change(workout.startedAt, trace) { it.copy(totals = workout.totals) }

    /** Adds what [replay][io.github.simonmcschubert.workout.core.replay] found. */
    suspend fun enrich(found: Workout, trace: Trace) = change(found.startedAt, trace) { it.withDetailsOf(found) }

    private suspend fun change(startedAt: Long, trace: Trace? = null, change: (Workout) -> Workout) =
        rows.change(startedAt, trace?.let { row(startedAt, it) }, System.currentTimeMillis()) {
            AppJson.encodeToString(change(AppJson.decodeFromString<Workout>(it)))
        }

    /** Health Connect still has to delete it, which may have to wait. */
    suspend fun delete(workout: Workout) {
        rows.deleteAll(workout.startedAt)
        changeDeleted { it + workout.startedAt.toString() }
    }

    /** Deleted workouts that Health Connect may still have. */
    fun deleted(): List<Long> = preferences.getStringSet(DELETED, null).orEmpty().map { it.toLong() }

    fun forget(startedAt: Long) = changeDeleted { it - startedAt.toString() }

    @Synchronized
    private fun changeDeleted(change: (Set<String>) -> Set<String>) =
        preferences.edit { putStringSet(DELETED, change(preferences.getStringSet(DELETED, null).orEmpty())) }

    fun trace(startedAt: Long): Flow<Trace?> =
        rows.trace(startedAt).distinctUntilChanged().map { data -> data?.let { AppJson.decodeFromString<Trace>(it) } }.flowOn(Dispatchers.Default)

    /** Finished workouts from before their course was kept, or whose app was killed. */
    suspend fun withoutTrace(): List<Workout> = rows.withoutTrace().map { AppJson.decodeFromString(it.data) }

    /** Workouts from versions that did not keep who measured the heart rate. */
    suspend fun withoutHeartFrom(): List<Workout> = if (heartFromAdded) emptyList() else rows.traces().mapNotNull { startedAt ->
        forHealth(startedAt)?.takeIf { (_, trace) -> trace.heart.isNotEmpty() && trace.heartFrom == null }?.first
    }

    suspend fun heartFrom(startedAt: Long, from: String) {
        val (_, trace) = forHealth(startedAt) ?: return
        change(startedAt, trace.copy(heartFrom = from)) { it }
    }

    /** Whether [withoutHeartFrom] was done, because it reads all traces. */
    var heartFromAdded: Boolean
        get() = preferences.getBoolean(HEART_FROM, false)
        set(done) = preferences.edit { putBoolean(HEART_FROM, done) }

    suspend fun unsynced(): List<Long> = rows.unsynced()

    /** By the time they began. */
    val notInHealth: Flow<Set<Long>> = rows.notInHealth().map { it.toSet() }

    /** When Health Connect last took a workout, in ms since 1970. */
    var healthSyncedAt: Long?
        get() = preferences.getLong(HEALTH_SYNCED, 0).takeIf { it > 0 }
        set(at) = preferences.edit { putLong(HEALTH_SYNCED, at ?: 0) }

    /** The workout, its course and the version of both. */
    suspend fun forHealth(startedAt: Long): Triple<Workout, Trace, Long>? {
        val trace = rows.traceRow(startedAt) ?: return null
        val workout = rows.workout(startedAt) ?: return null
        return Triple(AppJson.decodeFromString(workout.data), AppJson.decodeFromString(trace.data), trace.changedAt)
    }

    suspend fun synced(startedAt: Long, version: Long) = rows.synced(startedAt, version)

    /** Has this workout written again. */
    suspend fun writeAgain(startedAt: Long) = rows.changed(startedAt, System.currentTimeMillis())

    /** Has every workout written again when Health Connect allows more than the last time. */
    suspend fun healthAccess(allowed: Set<String>) {
        val before = preferences.getStringSet(HEALTH, null).orEmpty()
        if (allowed == before) return
        if (!before.containsAll(allowed)) rows.allChanged(System.currentTimeMillis())
        preferences.edit { putStringSet(HEALTH, allowed) }
    }

    suspend fun save(plan: Plan) = rows.putPlans(listOf(row(plan)))

    suspend fun delete(plan: Plan) = rows.deletePlan(plan.id)

    /**
     * Keeps what was saved of a workout that ran when the app was killed, and
     * returns when it began. The PM5 has probably counted on since then.
     */
    suspend fun recover(): Long? = rows.unfinished().map { row ->
        val workout = AppJson.decodeFromString<Workout>(row.data)
        save(workout.copy(gaps = workout.pm5), finished = true)
        workout.startedAt
    }.lastOrNull()

    /** Reads the traces only when it is written, one by one. Writing it takes a moment. */
    suspend fun backup(): Backup {
        val ids = rows.traces()
        return Backup(
            Backup.VERSION, workouts.first(), plans.first(), settings.value,
            Traces { put -> for (id in ids) rows.traceRowNow(id)?.let { put(id, it.data) } },
        )
    }

    /**
     * Adds what the backup holds, all of it or nothing, and returns null if it is none. Workouts that are
     * only on the phone stay. [open] is called twice: the first time only checks the file, because the
     * traces do not fit into memory until the end of it is known.
     */
    @Throws(IOException::class)
    suspend fun restore(open: () -> InputStream): Backup? {
        val backup = withContext(Dispatchers.IO) {
            val backup = open().use { Backup.read(it) } ?: return@withContext null
            val ids = backup.workouts.map { it.startedAt }.toSet()
            database.withTransaction {
                rows.putAll(backup.workouts.map { row(it, true) }, backup.plans.map(::row)) { restored, here ->
                    // A backup from an older version lacks details that the phone may have.
                    AppJson.encodeToString(AppJson.decodeFromString<Workout>(restored).withDetailsOf(AppJson.decodeFromString(here)))
                }
                open().use {
                    Backup.read(it) { startedAt, trace ->
                        // An older backup does not say who measured the heart rate, and has no raw data that does.
                        if (startedAt in ids) rows.putTraceNow(row(startedAt, trace.copy(heartFrom = trace.heartFrom ?: heartFromNow(startedAt))))
                    }
                } ?: throw IOException("the backup changed while it was read")
                rows.allChanged(System.currentTimeMillis())
                // Before anyone sees the workouts, or Health Connect would delete them again.
                ids.forEach(::forget)
            }
            heartFromAdded = false
            backup
        } ?: return null
        // Where the screens change them too, so that both can't mix.
        change(backup.settings)
        return backup
    }

    private fun heartFromNow(startedAt: Long): String? = rows.traceRowNow(startedAt)?.let { AppJson.decodeFromString<Trace>(it.data).heartFrom }

    private fun row(workout: Workout, finished: Boolean) =
        WorkoutRow(workout.startedAt, finished, AppJson.encodeToString(workout))

    private fun row(startedAt: Long, trace: Trace) = TraceRow(startedAt, AppJson.encodeToString(trace), System.currentTimeMillis())

    private fun row(plan: Plan) = PlanRow(plan.id, AppJson.encodeToString(plan))

    private companion object {
        const val SETTINGS = "settings"
        const val CHOSEN = "plan"
        const val GUIDED = "guided"

        /** A new name has every workout written once more, as when what the app writes has changed. */
        const val HEALTH = "health3"
        const val HEART_FROM = "heartFrom"
        const val HEALTH_SYNCED = "healthSynced"
        const val DELETED = "deleted"
    }
}
