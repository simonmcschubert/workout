package io.github.simonmcschubert.workout.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * The JSON of the database and the backup. Fields added later need a default, so
 * old data stays readable. Defaults are written out: they may change one day.
 */
val AppJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

@Serializable
data class Settings(
    val zones: Zones = Zones(),
    val sound: Boolean = true,
    /** Length of [Plan.STEADY], stored under its old name. */
    @SerialName("zone2Min") val steadyMin: Int = 25,
    val unit: SpeedUnit = SpeedUnit.WATTS,
)

/** Everything the app keeps, as one file. */
@Serializable
data class Backup(
    /** Required, so that another JSON file is not taken for an empty backup. */
    val workoutBackup: Int,
    val workouts: List<Workout>,
    val plans: List<Plan>,
    val settings: Settings,
    /** By [Workout.startedAt]. */
    val traces: Map<Long, Trace> = emptyMap(),
) {
    fun encode(): String = AppJson.encodeToString(serializer(), this)

    companion object {
        const val VERSION = 1

        /** Null when the text is not a backup of this app or comes from a newer version of it. */
        fun decode(text: String): Backup? = try {
            AppJson.decodeFromString(serializer(), text).takeIf { it.workoutBackup in 1..VERSION }
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
