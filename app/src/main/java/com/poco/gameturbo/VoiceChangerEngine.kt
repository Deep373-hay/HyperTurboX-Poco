package com.poco.gameturbo

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure Kotlin real-time DSP Voice Changer Studio.
 * Supports:
 * 1) Record -> Transform with any preset -> Instant Playback / Save WAV
 * 2) Live Mic Monitor (for Headphones) with real-time pitch & FX switching
 *
 * Uses overlap-add granular resampling for smooth pitch shifting without native libs.
 */
class VoiceChangerEngine(private val context: Context) {

    companion object {
        const val SAMPLE_RATE = 22050
        private const val GRAIN_SIZE = 1024
        private const val MAX_RECORD_SECONDS = 15
    }

    private var recordThread: Thread? = null
    private var monitorThread: Thread? = null
    private var playThread: Thread? = null

    @Volatile
    var isRecording = false
        private set

    @Volatile
    var isMonitoring = false
        private set

    @Volatile
    var isPlaying = false
        private set

    @Volatile
    private var recordedPcm: ShortArray = ShortArray(0)

    fun hasRecording(): Boolean = recordedPcm.isNotEmpty()

    @SuppressLint("MissingPermission")
    fun startRecording(
        onLevel: (Int) -> Unit,
        onFinished: (durationSec: Float) -> Unit,
        onError: (String) -> Unit
    ) {
        stopAll()
        isRecording = true

        recordThread = Thread {
            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(2048)

            var recorder: AudioRecord? = null
            try {
                recorder = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    onError("মাইক্রোফোন চালু করা যায়নি")
                    isRecording = false
                    return@Thread
                }

                val out = ByteArrayOutputStream()
                val buf = ShortArray(1024)
                val maxSamples = SAMPLE_RATE * MAX_RECORD_SECONDS
                var totalSamples = 0

                recorder.startRecording()
                while (isRecording && totalSamples < maxSamples) {
                    val read = recorder.read(buf, 0, buf.size)
                    if (read > 0) {
                        var sumSq = 0.0
                        val bb = ByteBuffer.allocate(read * 2).order(ByteOrder.LITTLE_ENDIAN)
                        for (i in 0 until read) {
                            val s = buf[i]
                            bb.putShort(s)
                            sumSq += (s * s).toDouble()
                        }
                        out.write(bb.array())
                        totalSamples += read
                        val rms = sqrt(sumSq / read)
                        val level = ((rms / 12000.0) * 100.0).toInt().coerceIn(0, 100)
                        onLevel(level)
                    }
                }

                val bytes = out.toByteArray()
                val shorts = ShortArray(bytes.size / 2)
                ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shorts)
                recordedPcm = shorts
                isRecording = false
                onLevel(0)
                onFinished(shorts.size.toFloat() / SAMPLE_RATE)
            } catch (e: Exception) {
                isRecording = false
                onError(e.message ?: "রেকর্ডিং এরর")
            } finally {
                try {
                    recorder?.stop()
                    recorder?.release()
                } catch (_: Exception) {
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    fun stopRecording() {
        isRecording = false
    }

    fun playTransformed(
        preset: VoicePreset,
        pitchFinePercent: Int,
        echoFinePercent: Int,
        onLevel: (Int) -> Unit,
        onDone: () -> Unit
    ) {
        val raw = recordedPcm
        if (raw.isEmpty()) {
            onDone()
            return
        }
        stopPlayback()
        isPlaying = true

        playThread = Thread {
            var track: AudioTrack? = null
            try {
                val processed = processBuffer(raw, preset, pitchFinePercent, echoFinePercent)
                val minBuf = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(2048)

                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                track.play()
                val chunkSize = 1024
                var offset = 0
                while (isPlaying && offset < processed.size) {
                    val len = (processed.size - offset).coerceAtMost(chunkSize)
                    track.write(processed, offset, len)
                    var sumSq = 0.0
                    for (i in offset until offset + len) {
                        val s = processed[i]
                        sumSq += (s * s).toDouble()
                    }
                    val rms = sqrt(sumSq / len)
                    onLevel(((rms / 12000.0) * 100.0).toInt().coerceIn(0, 100))
                    offset += len
                }
            } catch (_: Exception) {
            } finally {
                isPlaying = false
                onLevel(0)
                try {
                    track?.stop()
                    track?.release()
                } catch (_: Exception) {
                }
                onDone()
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    fun stopPlayback() {
        isPlaying = false
    }

    @SuppressLint("MissingPermission")
    fun startLiveMonitor(
        presetProvider: () -> VoicePreset,
        pitchFineProvider: () -> Int,
        echoFineProvider: () -> Int,
        onLevel: (Int) -> Unit,
        onError: (String) -> Unit
    ) {
        stopAll()
        isMonitoring = true

        monitorThread = Thread {
            val minIn = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(2048)
            val minOut = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(2048)

            var recorder: AudioRecord? = null
            var track: AudioTrack? = null
            try {
                recorder = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minIn * 2
                )
                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minOut * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    isMonitoring = false
                    onError("লাইভ মনিটর চালু করতে মাইক পারমিশন দিন")
                    return@Thread
                }

                val inBuf = ShortArray(GRAIN_SIZE)
                val delayLen = (SAMPLE_RATE * 0.22f).toInt()
                val delayBuf = FloatArray(delayLen)
                var delayIdx = 0
                var phase = 0.0
                var wobblePhase = 0.0
                var prevLp = 0f
                var prevHp = 0f

                recorder.startRecording()
                track.play()

                while (isMonitoring) {
                    val read = recorder.read(inBuf, 0, inBuf.size)
                    if (read > 0) {
                        val preset = presetProvider()
                        val pitchScale = (preset.pitchFactor * (1f + pitchFineProvider() / 100f))
                            .coerceIn(0.45f, 2.2f)
                        val echoMix = (preset.echoMix + echoFineProvider() / 100f).coerceIn(0f, 0.72f)
                        val outBuf = ShortArray(read)
                        var sumSq = 0.0

                        // Simple streaming windowed pitch shift inside current grain
                        for (i in 0 until read) {
                            val wobble = if (preset.wobbleHz > 0f) {
                                1.0 + 0.14 * sin(wobblePhase)
                            } else {
                                1.0
                            }
                            wobblePhase += 2.0 * PI * preset.wobbleHz / SAMPLE_RATE

                            val srcPos = ((i * pitchScale * wobble) % read).toFloat()
                            val idx0 = srcPos.toInt().coerceIn(0, read - 1)
                            val idx1 = (idx0 + 1).coerceIn(0, read - 1)
                            val frac = srcPos - idx0
                            val rawSample = (inBuf[idx0] * (1f - frac) + inBuf[idx1] * frac) / 32768f

                            // Hann edge taper prevents clicks across chunks
                            val win = 0.5f * (1f - cos(2.0 * PI * i / (read - 1).coerceAtLeast(1)).toFloat())
                            var s = rawSample * (0.35f + 0.65f * win)

                            if (preset.ringModHz > 0f) {
                                s *= sin(phase).toFloat()
                                phase += 2.0 * PI * preset.ringModHz / SAMPLE_RATE
                            }

                            if (preset.radioFilter) {
                                // Bandpass feel for squad walkie-talkie
                                prevLp += 0.35f * (s - prevLp)
                                val hp = prevLp - prevHp
                                prevHp += 0.08f * (prevLp - prevHp)
                                s = hp * 1.45f
                            }

                            if (preset.overdrive > 0f) {
                                val gain = 1f + preset.overdrive * 2.5f
                                s = (s * gain).coerceIn(-0.92f, 0.92f)
                            }

                            val delayed = delayBuf[delayIdx]
                            val mixed = (s + delayed * echoMix).coerceIn(-0.98f, 0.98f)
                            delayBuf[delayIdx] = mixed * 0.72f
                            delayIdx = (delayIdx + 1) % delayLen

                            val finalS = (mixed * 32000f).toInt().coerceIn(-32768, 32767).toShort()
                            outBuf[i] = finalS
                            sumSq += (finalS * finalS).toDouble()
                        }

                        track.write(outBuf, 0, read)
                        val rms = sqrt(sumSq / read)
                        onLevel(((rms / 12000.0) * 100.0).toInt().coerceIn(0, 100))
                    }
                }
            } catch (e: Exception) {
                isMonitoring = false
                onError(e.message ?: "লাইভ মনিটর এরর")
            } finally {
                isMonitoring = false
                onLevel(0)
                try {
                    recorder?.stop()
                    recorder?.release()
                } catch (_: Exception) {
                }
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

    fun stopLiveMonitor() {
        isMonitoring = false
    }

    fun stopAll() {
        isRecording = false
        isPlaying = false
        isMonitoring = false
    }

    private fun processBuffer(
        input: ShortArray,
        preset: VoicePreset,
        pitchFinePercent: Int,
        echoFinePercent: Int
    ): ShortArray {
        val pitchScale = (preset.pitchFactor * (1f + pitchFinePercent / 100f)).coerceIn(0.45f, 2.2f)
        val echoMix = (preset.echoMix + echoFinePercent / 100f).coerceIn(0f, 0.75f)

        val hopOut = GRAIN_SIZE / 2
        val acc = FloatArray(input.size + GRAIN_SIZE)
        val norm = FloatArray(input.size + GRAIN_SIZE)

        val hann = FloatArray(GRAIN_SIZE) { i ->
            (0.5 * (1.0 - cos(2.0 * PI * i / (GRAIN_SIZE - 1)))).toFloat()
        }

        // Overlap-add granular pitch shift preserving duration
        var pos = 0
        var wobblePhase = 0.0
        while (pos + GRAIN_SIZE < input.size) {
            val wobble = if (preset.wobbleHz > 0f) {
                1.0 + 0.12 * sin(wobblePhase)
            } else {
                1.0
            }
            wobblePhase += 2.0 * PI * preset.wobbleHz * hopOut / SAMPLE_RATE
            val effectivePitch = (pitchScale * wobble).toFloat()

            for (i in 0 until GRAIN_SIZE) {
                val srcFloat = pos + (i * effectivePitch)
                val idx0 = srcFloat.toInt().coerceIn(0, input.size - 1)
                val idx1 = (idx0 + 1).coerceIn(0, input.size - 1)
                val frac = srcFloat - idx0
                val sample = ((input[idx0] * (1f - frac) + input[idx1] * frac) / 32768f) * hann[i]
                acc[pos + i] += sample
                norm[pos + i] += hann[i]
            }
            pos += hopOut
        }

        val delayLen = (SAMPLE_RATE * 0.24f).toInt()
        val delayBuf = FloatArray(delayLen)
        var delayIdx = 0
        var ringPhase = 0.0
        var lpState = 0f
        var hpState = 0f

        val out = ShortArray(input.size)
        for (i in out.indices) {
            var s = if (norm[i] > 0.001f) acc[i] / norm[i] else input[i] / 32768f

            if (preset.ringModHz > 0f) {
                s *= sin(ringPhase).toFloat()
                ringPhase += 2.0 * PI * preset.ringModHz / SAMPLE_RATE
            }

            if (preset.radioFilter) {
                lpState += 0.34f * (s - lpState)
                val bp = lpState - hpState
                hpState += 0.08f * (lpState - hpState)
                s = bp * 1.6f
            }

            if (preset.overdrive > 0f) {
                val gain = 1f + preset.overdrive * 2.6f
                s = (s * gain).coerceIn(-0.92f, 0.92f)
            }

            val d = delayBuf[delayIdx]
            val mixed = (s + d * echoMix).coerceIn(-0.98f, 0.98f)
            delayBuf[delayIdx] = mixed * 0.68f
            delayIdx = (delayIdx + 1) % delayLen

            out[i] = (mixed * 32000f).toInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }

    fun saveTransformedWav(
        preset: VoicePreset,
        pitchFinePercent: Int,
        echoFinePercent: Int
    ): String? {
        val raw = recordedPcm
        if (raw.isEmpty()) return null
        val processed = processBuffer(raw, preset, pitchFinePercent, echoFinePercent)
        val wavBytes = encodeWav(processed, SAMPLE_RATE)
        val fileName = "HyperTurbo_${preset.name.lowercase()}_${System.currentTimeMillis()}.wav"

        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "audio/wav")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/HyperTurboX")
                }
                val uri = context.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                uri?.let {
                    context.contentResolver.openOutputStream(it)?.use { os -> os.write(wavBytes) }
                }
                "Music/HyperTurboX/$fileName"
            } else {
                val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC), "HyperTurboX")
                dir.mkdirs()
                val file = File(dir, fileName)
                FileOutputStream(file).use { it.write(wavBytes) }
                file.absolutePath
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun encodeWav(samples: ShortArray, sampleRate: Int): ByteArray {
        val dataSize = samples.size * 2
        val byteBuffer = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        byteBuffer.put("RIFF".toByteArray())
        byteBuffer.putInt(36 + dataSize)
        byteBuffer.put("WAVE".toByteArray())
        byteBuffer.put("fmt ".toByteArray())
        byteBuffer.putInt(16) // PCM chunk size
        byteBuffer.putShort(1) // AudioFormat PCM
        byteBuffer.putShort(1) // Mono
        byteBuffer.putInt(sampleRate)
        byteBuffer.putInt(sampleRate * 2)
        byteBuffer.putShort(2) // Block align
        byteBuffer.putShort(16) // Bits per sample
        byteBuffer.put("data".toByteArray())
        byteBuffer.putInt(dataSize)
        for (s in samples) {
            byteBuffer.putShort(s)
        }
        return byteBuffer.array()
    }

    fun release() {
        stopAll()
    }
}
