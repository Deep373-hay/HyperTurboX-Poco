package com.poco.gameturbo

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

enum class SoundFx(val label: String) {
    PING("Ping"),
    LASER("Laser"),
    HORN("Horn"),
    SIREN("Siren"),
    BOOM("Boom"),
    GG("GG!")
}

object SoundboardPlayer {
    private const val SAMPLE_RATE = 22050

    fun play(fx: SoundFx) {
        Thread {
            val pcm = synthesize(fx)
            var track: AudioTrack? = null
            try {
                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(pcm.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(pcm, 0, pcm.size)
                track.play()
                Thread.sleep((pcm.size * 1000L / SAMPLE_RATE) + 80L)
            } catch (_: Exception) {
            } finally {
                try {
                    track?.stop()
                    track?.release()
                } catch (_: Exception) {
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    private fun synthesize(fx: SoundFx): ShortArray {
        return when (fx) {
            SoundFx.PING -> generate(0.28f) { t ->
                val env = exp(-t * 9.0)
                (sin(2 * PI * 1180 * t) + 0.4 * sin(2 * PI * 1760 * t)) * env * 0.65
            }

            SoundFx.LASER -> generate(0.32f) { t ->
                val freq = 1400.0 * exp(-t * 5.2) + 180.0
                val env = exp(-t * 3.8)
                sin(2 * PI * freq * t) * env * 0.72
            }

            SoundFx.HORN -> generate(0.55f) { t ->
                val env = if (t < 0.04) t / 0.04 else exp(-(t - 0.04) * 1.4)
                val base = sin(2 * PI * 415 * t) + 0.7 * sin(2 * PI * 523 * t) + 0.5 * sin(2 * PI * 622 * t)
                (base / 2.2) * env * 0.85
            }

            SoundFx.SIREN -> generate(0.65f) { t ->
                val freq = 700.0 + 380.0 * sin(2 * PI * 4.5 * t)
                val env = if (t > 0.55) (0.65 - t) / 0.10 else 1.0
                sin(2 * PI * freq * t) * env * 0.60
            }

            SoundFx.BOOM -> generate(0.52f) { t ->
                val freq = 110.0 * exp(-t * 4.5) + 36.0
                val env = exp(-t * 5.0)
                sin(2 * PI * freq * t) * env * 0.92
            }

            SoundFx.GG -> generate(0.55f) { t ->
                val f = when {
                    t < 0.16 -> 523.25 // C5
                    t < 0.32 -> 659.25 // E5
                    else -> 783.99     // G5
                }
                val env = exp(-((t % 0.16) * 4.0))
                (sin(2 * PI * f * t) + 0.25 * sin(2 * PI * f * 2 * t)) * env * 0.62
            }
        }
    }

    private fun generate(durationSec: Float, fn: (Double) -> Double): ShortArray {
        val count = (durationSec * SAMPLE_RATE).toInt()
        val out = ShortArray(count)
        for (i in 0 until count) {
            val t = i.toDouble() / SAMPLE_RATE
            val v = fn(t).coerceIn(-0.98, 0.98)
            out[i] = (v * 31000).toInt().toShort()
        }
        return out
    }
}
