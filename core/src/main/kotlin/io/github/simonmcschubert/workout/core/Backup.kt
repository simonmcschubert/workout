package io.github.simonmcschubert.workout.core

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.serialization.Contextual
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.encoding.decodeStructure
import kotlinx.serialization.encoding.encodeStructure
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonUnquotedLiteral
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.contextual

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

/**
 * Everything the app keeps, as one file. It is written and read one [Trace] at a time:
 * all of them together do not fit into the memory that Android gives an app.
 */
@Serializable
class Backup(
    /** Required, so that another JSON file is not taken for an empty backup. */
    val workoutBackup: Int,
    val workouts: List<Workout>,
    val plans: List<Plan>,
    val settings: Settings,
    /** Empty after [read], which hands them out instead. */
    @Contextual private val traces: Traces = Traces {},
) {
    @OptIn(ExperimentalSerializationApi::class)
    @Throws(IOException::class)
    fun write(to: OutputStream) = json().encodeToStream(serializer(), this, to)

    companion object {
        const val VERSION = 1

        /**
         * Null when this is not a backup of this app or comes from a newer version of it. That may
         * only show at the end, after [onTrace] got traces by [Workout.startedAt].
         */
        @OptIn(ExperimentalSerializationApi::class)
        @Throws(IOException::class)
        fun read(from: InputStream, onTrace: (Long, Trace) -> Unit = { _, _ -> }): Backup? = try {
            json(onTrace).decodeFromStream(serializer(), from).takeIf { it.workoutBackup in 1..VERSION }
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

        private fun json(onTrace: (Long, Trace) -> Unit = { _, _ -> }) = Json(AppJson) {
            serializersModule = SerializersModule { contextual(TracesSerializer(onTrace)) }
        }
    }
}

/**
 * [each] calls what it gets with one trace after the other: [Workout.startedAt] and the [Trace] as the JSON
 * that the database holds. Decoding and encoding it again would take ten times longer.
 */
class Traces(val each: ((Long, String) -> Unit) -> Unit)

/** Looks like the JSON of a `Map<Long, Trace>`. */
private class TracesSerializer(private val onTrace: (Long, Trace) -> Unit) : KSerializer<Traces> {
    override val descriptor = MapSerializer(Long.serializer(), Trace.serializer()).descriptor

    @OptIn(ExperimentalSerializationApi::class)
    override fun serialize(encoder: Encoder, value: Traces) = encoder.encodeStructure(descriptor) {
        var index = 0
        value.each { startedAt, trace ->
            encodeLongElement(descriptor, index++, startedAt)
            encodeSerializableElement(descriptor, index++, JsonElement.serializer(), JsonUnquotedLiteral(trace))
        }
    }

    override fun deserialize(decoder: Decoder) = decoder.decodeStructure(descriptor) {
        while (true) {
            val index = decodeElementIndex(descriptor)
            if (index == CompositeDecoder.DECODE_DONE) break
            val startedAt = decodeLongElement(descriptor, index)
            onTrace(startedAt, decodeSerializableElement(descriptor, decodeElementIndex(descriptor), Trace.serializer()))
        }
        Traces {}
    }
}
