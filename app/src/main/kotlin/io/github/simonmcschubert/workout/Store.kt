package io.github.simonmcschubert.workout

import android.content.Context
import androidx.core.content.edit
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import io.github.simonmcschubert.workout.core.AppJson
import io.github.simonmcschubert.workout.core.Backup
import io.github.simonmcschubert.workout.core.Plan
import io.github.simonmcschubert.workout.core.Settings
import io.github.simonmcschubert.workout.core.Workout
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** [data] is the workout as JSON, the same as in the backup. */
@Entity(tableName = "workout")
data class WorkoutRow(@PrimaryKey val startedAt: Long, val finished: Boolean, val data: String)

@Entity(tableName = "plan")
data class PlanRow(@PrimaryKey val id: String, val data: String)

@Dao
interface Rows {
    @Query("SELECT * FROM workout WHERE finished ORDER BY startedAt DESC")
    fun workouts(): Flow<List<WorkoutRow>>

    @Query("SELECT * FROM workout WHERE NOT finished ORDER BY startedAt")
    suspend fun unfinished(): List<WorkoutRow>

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

    @Transaction
    suspend fun putAll(workouts: List<WorkoutRow>, plans: List<PlanRow>) {
        put(workouts)
        putPlans(plans)
    }
}

@Database(entities = [WorkoutRow::class, PlanRow::class], version = 1)
abstract class AppDatabase : RoomDatabase() {
    abstract fun rows(): Rows
}

class Store(context: Context) {
    private val rows = Room.databaseBuilder(context, AppDatabase::class.java, "workout.db").build().rows()
    private val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    val workouts: Flow<List<Workout>> = rows.workouts().map { list -> list.map { AppJson.decodeFromString(it.data) } }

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

    suspend fun save(workout: Workout, finished: Boolean = true) = rows.put(listOf(row(workout, finished)))

    suspend fun delete(workout: Workout) = rows.delete(workout.startedAt)

    suspend fun save(plan: Plan) = rows.putPlans(listOf(row(plan)))

    suspend fun delete(plan: Plan) = rows.deletePlan(plan.id)

    /**
     * Keeps what was saved of a workout that ran when the app was killed, and
     * returns when it began. The PM5 has probably counted on since then.
     */
    suspend fun recover(): Long? = rows.unfinished().map { row ->
        val workout = AppJson.decodeFromString<Workout>(row.data)
        save(workout.copy(gaps = workout.pm5))
        workout.startedAt
    }.lastOrNull()

    suspend fun backup() = Backup(Backup.VERSION, workouts.first(), plans.first(), settings.value)

    /** Adds what the backup holds. Workouts that are only on the phone stay. */
    suspend fun restore(backup: Backup) {
        rows.putAll(backup.workouts.map { row(it, true) }, backup.plans.map(::row))
        change(backup.settings)
    }

    private fun row(workout: Workout, finished: Boolean) =
        WorkoutRow(workout.startedAt, finished, AppJson.encodeToString(workout))

    private fun row(plan: Plan) = PlanRow(plan.id, AppJson.encodeToString(plan))

    private companion object {
        const val SETTINGS = "settings"
        const val CHOSEN = "plan"
        const val GUIDED = "guided"
    }
}
