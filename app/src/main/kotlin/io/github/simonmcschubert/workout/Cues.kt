package io.github.simonmcschubert.workout

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import io.github.simonmcschubert.workout.core.Cue
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/** Short beeps before a round starts or ends, a long one when it does. Music plays on. */
class Cues(context: Context) {
    private val vibrator = context.getSystemService(VibratorManager::class.java).defaultVibrator
    private val tick by lazy { tone(784, 120) }
    private val change by lazy { tone(1175, 600) }

    fun give(cue: Cue, sound: Boolean) {
        val ms = if (cue == Cue.CHANGE) 600L else 80L
        // Android drops other vibrations while the screen is off.
        val attributes = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM)
        vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE), attributes)
        if (!sound) return
        val tone = if (cue == Cue.CHANGE) change else tick
        tone.stop()
        tone.reloadStaticData()
        tone.play()
    }

    private fun tone(hertz: Int, ms: Int): AudioTrack {
        val samples = ShortArray(RATE * ms / 1000)
        for (i in samples.indices) {
            // Fades in and out, so it does not click.
            val fade = min(1.0, min(i, samples.size - i) / (RATE * 0.008))
            samples[i] = (sin(2 * PI * hertz * i / RATE) * fade * 0.6 * Short.MAX_VALUE).toInt().toShort()
        }
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * 2)
            .build()
            .apply { write(samples, 0, samples.size) }
    }

    private companion object {
        const val RATE = 44_100
    }
}
