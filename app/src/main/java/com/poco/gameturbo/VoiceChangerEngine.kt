package com.poco.gameturbo

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.net.Uri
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
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Anime Vocal Sculptor DSP Engine v3 (24kHz, ZERO echo by default):
 * - Hardware AcousticEchoCanceler + NoiseSuppressor (VOICE_COMMUNICATION source)
 * - 85Hz High-Pass Biquad (kills mic rumble & breath pops)
 * - Tight ~18ms Dual-Tap Circular Granular Pitch Shifter (no double-voice slapback!)
 * - 3-Band Studio Parametric Biquad EQ (Low Shelf + Mid Presence Peak + High Shelf)
 *   keeping Hindi/Bengali consonants crystal clear on every character!
 * - Smooth Vocal Compressor + Soft tanh Limiter
 */
class VoiceChangerEngine(private val context: Context) {

    companion object {
        const val SAMPLE_RATE = 24000
        private const val MAX_RECORD_SECONDS = 20
        private const val PITCH_BUF_SIZE = 1024
    }

    private var recordThread: Thread? = null
    private var monitorThread: Thread? = null
    private var playThread: Thread? = null

    @Volatile var isRecording = false; private set
    @Volatile var isMonitoring = false; private set
    @Volatile var isPlaying = false; private set
    @Volatile private var recordedPcm: ShortArray = ShortArray(0)
    @Volatile var lastSavedUri: Uri? = null; private set

    fun hasRecording(): Boolean = recordedPcm.isNotEmpty()

    private class Biquad {
        private var b0 = 1.0
        private var b1 = 0.0
        private var b2 = 0.0
        private var a1 = 0.0
        private var a2 = 0.0
        private var x1 = 0.0
        private var x2 = 0.0
        private var y1 = 0.0
        private var y2 = 0.0

        fun configureHighPass(freqHz: Double, q: Double = 0.707) {
            val w0 = 2.0 * PI * freqHz / SAMPLE_RATE
            val alpha = sin(w0) / (2.0 * q)
            val cosW = cos(w0)
            val a0 = 1.0 + alpha
            b0 = ((1.0 + cosW) / 2.0) / a0
            b1 = (-(1.0 + cosW)) / a0
            b2 = ((1.0 + cosW) / 2.0) / a0
            a1 = (-2.0 * cosW) / a0
            a2 = (1.0 - alpha) / a0
        }

        fun configureLowShelf(freqHz: Double, gainDb: Double) {
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * freqHz / SAMPLE_RATE
            val cosW = cos(w0)
            val alpha = sin(w0) / 2.0 * sqrt(2.0)
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
            val a0 = (a + 1.0) + (a - 1.0) * cosW + twoSqrtAAlpha
            b0 = a * ((a + 1.0) - (a - 1.0) * cosW + twoSqrtAAlpha) / a0
            b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW) / a0
            b2 = a * ((a + 1.0) - (a - 1.0) * cosW - twoSqrtAAlpha) / a0
            a1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW) / a0
            a2 = ((a + 1.0) + (a - 1.0) * cosW - twoSqrtAAlpha) / a0
        }

        fun configurePeak(freqHz: Double, gainDb: Double, q: Double = 1.35) {
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * freqHz / SAMPLE_RATE
            val cosW = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val a0 = 1.0 + alpha / a
            b0 = (1.0 + alpha * a) / a0
            b1 = (-2.0 * cosW) / a0
            b2 = (1.0 - alpha * a) / a0
            a1 = (-2.0 * cosW) / a0
            a2 = (1.0 - alpha / a) / a0
        }

        fun configureHighShelf(freqHz: Double, gainDb: Double) {
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * freqHz / SAMPLE_RATE
            val cosW = cos(w0)
            val alpha = sin(w0) / 2.0 * sqrt(2.0)
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
            val a0 = (a + 1.0) - (a - 1.0) * cosW + twoSqrtAAlpha
            b0 = a * ((a + 1.0) + (a - 1.0) * cosW + twoSqrtAAlpha) / a0
            b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosW) / a0
            b2 = a * ((a + 1.0) + (a - 1.0) * cosW - twoSqrtAAlpha) / a0
            a1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosW) / a0
            a2 = ((a + 1.0) - (a - 1.0) * cosW - twoSqrtAAlpha) / a0
        }

        fun process(x: Float): Float {
            val xd = x.toDouble()
            val y = b0 * xd + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = xd
            y2 = y1; y1 = y
            return y.toFloat()
        }
    }

    private class VoiceDspPipeline {
        private val pitchRing = FloatArray(PITCH_BUF_SIZE)
        private var writeIdx = 0
        private var grainPhase = 0.0

        private val hpf = Biquad().apply { configureHighPass(85.0) }
        private val lowShelf = Biquad()
        private val midPeak = Biquad()
        private val highShelf = Biquad()
        private var lastPresetId = -1

        private val echoLen = (SAMPLE_RATE * 0.14f).toInt()
        private val echoBuf = FloatArray(echoLen)
        private var echoIdx = 0

        private var gateEnv = 0f
        private var compEnv = 0f

        private fun ensureEqForPreset(preset: VoicePreset) {
            if (lastPresetId == preset.id) return
            lastPresetId = preset.id
            lowShelf.configureLowShelf(180.0, preset.lowGainDb.toDouble())
            midPeak.configurePeak(preset.midFreqHz.toDouble(), preset.midGainDb.toDouble(), 1.35)
            highShelf.configureHighShelf(4800.0, preset.highGainDb.toDouble())
        }

        fun processSample(
            inputSample: Float,
            preset: VoicePreset,
            pitchFinePercent: Int,
            echoFinePercent: Int,
            noiseGate: Boolean
        ): Float {
            ensureEqForPreset(preset)

            // 1. Clean high-pass filter removes breath thumps & mic rumble
            var s = hpf.process(inputSample)

            // 2. Smooth Noise Gate removes room fan hiss
            if (noiseGate) {
                val lvl = abs(s)
                gateEnv = if (lvl > gateEnv) gateEnv * 0.85f + lvl * 0.15f else gateEnv * 0.994f + lvl * 0.006f
                if (gateEnv < 0.015f) {
                    s *= (gateEnv / 0.015f).coerceIn(0f, 1f)
                }
            }

            // 3. Tight ~18ms Dual-Tap Circular Granular Pitch Shifter (ZERO double-voice echo)
            pitchRing[writeIdx] = s
            val pitch = (preset.pitchFactor * (1f + pitchFinePercent / 100f)).coerceIn(0.55f, 1.95f)
            if (abs(pitch - 1.0f) > 0.015f) {
                val windowSamples = 420.0 // ~17.5ms ultra-clean vocal window
                val slope = 1.0 - pitch
                grainPhase += (slope / windowSamples)
                grainPhase -= floor(grainPhase)

                val p0 = grainPhase
                val p1 = (grainPhase + 0.5) % 1.0

                val s0 = readCircular(6.0 + p0 * windowSamples)
                val s1 = readCircular(6.0 + p1 * windowSamples)

                val w0 = (0.5 - 0.5 * cos(2.0 * PI * p0)).toFloat()
                s = s0 * w0 + s1 * (1f - w0)
            }
            writeIdx = (writeIdx + 1) % PITCH_BUF_SIZE

            // 4. Studio 3-band parametric vocal EQ (character sculpting + razor-sharp Hindi clarity)
            s = lowShelf.process(s)
            s = midPeak.process(s)
            s = highShelf.process(s)

            // 5. Subtle character grit (Goku/Naruto/Madara edge, clean harmonic warmth)
            if (preset.gritDrive > 0f) {
                val driven = tanh((s * (1.0 + preset.gritDrive * 2.2)).toDouble()).toFloat()
                s = s * (1f - preset.gritDrive) + driven * preset.gritDrive
            }

            // 6. Broadcast Vocal Compressor (even, loud, crisp anime voice presence)
            val envIn = abs(s)
            compEnv = if (envIn > compEnv) compEnv * 0.90f + envIn * 0.10f else compEnv * 0.995f + envIn * 0.005f
            val threshold = 0.22f
            if (compEnv > threshold) {
                val over = compEnv - threshold
                val target = threshold + over / preset.compRatio
                s *= (target / compEnv).coerceIn(0.35f, 1.0f)
            }

            // 7. Optional user-controlled echo (STRICTLY 0% by default = crystal clear!)
            val echoMix = (echoFinePercent / 100f).coerceIn(0f, 0.45f)
            if (echoMix > 0.01f) {
                val d = echoBuf[echoIdx]
                val outMixed = s + d * echoMix
                echoBuf[echoIdx] = (s + d * 0.28f).coerceIn(-0.98f, 0.98f)
                echoIdx = (echoIdx + 1) % echoLen
                s = outMixed
            } else {
                echoBuf[echoIdx] = 0f
                echoIdx = (echoIdx + 1) % echoLen
            }

            // 8. Final gain makeup + soft limiter (loud & crystal clear, never clips!)
            return tanh((s * preset.outputGain).toDouble()).toFloat()
        }

        private fun readCircular(delaySamples: Double): Float {
            var pos = writeIdx - delaySamples
            while (pos < 0) pos += PITCH_BUF_SIZE
            val i0 = pos.toInt() % PITCH_BUF_SIZE
            val i1 = (i0 + 1) % PITCH_BUF_SIZE
            val frac = (pos - pos.toInt()).toFloat()
            return pitchRing[i0] * (1f - frac) + pitchRing[i1] * frac
        }
    }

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
            var aec: AcousticEchoCanceler? = null
            var ns: NoiseSuppressor? = null
            try {
                recorder = createCleanRecorder(minBuf * 2)
                if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                    isRecording = false
                    onError("মাইক্রোফোন চালু করা যায়নি")
                    return@Thread
                }
                val fx = attachHardwareFx(recorder.audioSessionId)
                aec = fx.first
                ns = fx.second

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
                        onLevel(((rms / 10000.0) * 100.0).toInt().coerceIn(0, 100))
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
                try { aec?.release() } catch (_: Exception) {}
                try { ns?.release() } catch (_: Exception) {}
                try {
                    recorder?.stop()
                    recorder?.release()
                } catch (_: Exception) {}
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    @SuppressLint("MissingPermission")
    private fun createCleanRecorder(bufferBytes: Int): AudioRecord? {
        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC
        )
        for (src in sources) {
            try {
                val r = AudioRecord(
                    src,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferBytes
                )
                if (r.state == AudioRecord.STATE_INITIALIZED) return r
                r.release()
            } catch (_: Exception) {}
        }
        return null
    }

    private fun attachHardwareFx(sessionId: Int): Pair<AcousticEchoCanceler?, NoiseSuppressor?> {
        var aec: AcousticEchoCanceler? = null
        var ns: NoiseSuppressor? = null
        try {
            if (AcousticEchoCanceler.isAvailable()) {
                aec = AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
            }
        } catch (_: Exception) {}
        try {
            if (NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
            }
        } catch (_: Exception) {}
        return Pair(aec, ns)
    }

    fun stopRecording() {
        isRecording = false
    }

    fun playTransformedLive(
        presetProvider: () -> VoicePreset,
        pitchFineProvider: () -> Int,
        echoFineProvider: () -> Int,
        noiseGateProvider: () -> Boolean,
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

                val dsp = VoiceDspPipeline()
                val chunk = 512
                val outBuf = ShortArray(chunk)
                var offset = 0
                track.play()

                while (isPlaying && offset < raw.size) {
                    val preset = presetProvider()
                    val pitchFine = pitchFineProvider()
                    val echoFine = echoFineProvider()
                    val gate = noiseGateProvider()
                    val len = (raw.size - offset).coerceAtMost(chunk)
                    var sumSq = 0.0
                    for (i in 0 until len) {
                        val wet = dsp.processSample(raw[offset + i] / 32768f, preset, pitchFine, echoFine, gate)
                        val sample = (wet * 31500f).toInt().coerceIn(-32768, 32767).toShort()
                        outBuf[i] = sample
                        sumSq += (sample * sample).toDouble()
                    }
                    track.write(outBuf, 0, len)
                    val rms = sqrt(sumSq / len)
                    onLevel(((rms / 10000.0) * 100.0).toInt().coerceIn(0, 100))
                    offset += len
                }
            } catch (_: Exception) {
            } finally {
                isPlaying = false
                onLevel(0)
                try {
                    track?.stop()
                    track?.release()
                } catch (_: Exception) {}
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
        noiseGateProvider: () -> Boolean,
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
            var aec: AcousticEchoCanceler? = null
            var ns: NoiseSuppressor? = null
            try {
                recorder = createCleanRecorder(minIn * 2)
                if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                    isMonitoring = false
                    onError("লাইভ মনিটর চালু করতে মাইক পারমিশন দিন")
                    return@Thread
                }
                val fx = attachHardwareFx(recorder.audioSessionId)
                aec = fx.first
                ns = fx.second

                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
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
                    .setSessionId(recorder.audioSessionId)
                    .build()

                val dsp = VoiceDspPipeline()
                val inBuf = ShortArray(512)
                val outBuf = ShortArray(512)
                recorder.startRecording()
                track.play()

                while (isMonitoring) {
                    val read = recorder.read(inBuf, 0, inBuf.size)
                    if (read > 0) {
                        val preset = presetProvider()
                        val pitchFine = pitchFineProvider()
                        val echoFine = echoFineProvider()
                        val gate = noiseGateProvider()
                        var sumSq = 0.0
                        for (i in 0 until read) {
                            val wet = dsp.processSample(inBuf[i] / 32768f, preset, pitchFine, echoFine, gate)
                            val sample = (wet * 31500f).toInt().coerceIn(-32768, 32767).toShort()
                            outBuf[i] = sample
                            sumSq += (sample * sample).toDouble()
                        }
                        track.write(outBuf, 0, read)
                        val rms = sqrt(sumSq / read)
                        onLevel(((rms / 10000.0) * 100.0).toInt().coerceIn(0, 100))
                    }
                }
            } catch (e: Exception) {
                isMonitoring = false
                onError(e.message ?: "লাইভ মনিটর এরর")
            } finally {
                isMonitoring = false
                onLevel(0)
                try { aec?.release() } catch (_: Exception) {}
                try { ns?.release() } catch (_: Exception) {}
                try {
                    recorder?.stop()
                    recorder?.release()
                } catch (_: Exception) {}
                try {
                    track?.stop()
                    track?.release()
                } catch (_: Exception) {}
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

    fun saveTransformedWav(
        preset: VoicePreset,
        pitchFinePercent: Int,
        echoFinePercent: Int,
        noiseGate: Boolean
    ): String? {
        val raw = recordedPcm
        if (raw.isEmpty()) return null
        val dsp = VoiceDspPipeline()
        val processed = ShortArray(raw.size) { i ->
            val wet = dsp.processSample(raw[i] / 32768f, preset, pitchFinePercent, echoFinePercent, noiseGate)
            (wet * 31500f).toInt().coerceIn(-32768, 32767).toShort()
        }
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
                if (uri != null) {
                    context.contentResolver.openOutputStream(uri)?.use { os -> os.write(wavBytes) }
                    lastSavedUri = uri
                }
                "Music/HyperTurboX/$fileName"
            } else {
                val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC), "HyperTurboX")
                dir.mkdirs()
                val file = File(dir, fileName)
                FileOutputStream(file).use { it.write(wavBytes) }
                lastSavedUri = Uri.fromFile(file)
                file.absolutePath
            }
        } catch (_: Exception) {
            null
        }
    }

    fun buildShareIntent(): Intent? {
        val uri = lastSavedUri ?: return null
        return Intent(Intent.ACTION_SEND).apply {
            type = "audio/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun exportRawWavToCache(): File? {
        val raw = recordedPcm
        if (raw.isEmpty()) return null
        return try {
            val dir = File(context.cacheDir, "ai_voice").apply { mkdirs() }
            val outFile = File(dir, "source_clean.wav")
            val wavBytes = encodeWav(raw, SAMPLE_RATE)
            FileOutputStream(outFile).use { it.write(wavBytes) }
            outFile
        } catch (_: Exception) {
            null
        }
    }

    fun saveExternalAudioFile(srcFile: File, label: String): String? {
        if (!srcFile.exists()) return null
        val ext = srcFile.extension.lowercase().ifEmpty { "wav" }
        val mime = if (ext == "mp3") "audio/mpeg" else "audio/wav"
        val fileName = "HyperTurbo_AI_${label}_${System.currentTimeMillis()}.$ext"
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/HyperTurboX")
                }
                val uri = context.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    context.contentResolver.openOutputStream(uri)?.use { os ->
                        srcFile.inputStream().use { it.copyTo(os) }
                    }
                    lastSavedUri = uri
                }
                "Music/HyperTurboX/$fileName"
            } else {
                val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC), "HyperTurboX")
                dir.mkdirs()
                val dest = File(dir, fileName)
                srcFile.copyTo(dest, overwrite = true)
                lastSavedUri = Uri.fromFile(dest)
                dest.absolutePath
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
        byteBuffer.putInt(16)
        byteBuffer.putShort(1)
        byteBuffer.putShort(1)
        byteBuffer.putInt(sampleRate)
        byteBuffer.putInt(sampleRate * 2)
        byteBuffer.putShort(2)
        byteBuffer.putShort(16)
        byteBuffer.put("data".toByteArray())
        byteBuffer.putInt(dataSize)
        for (s in samples) byteBuffer.putShort(s)
        return byteBuffer.array()
    }

    fun release() {
        stopAll()
    }
}
