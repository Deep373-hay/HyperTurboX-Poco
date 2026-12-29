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
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Voice Changer DSP Engine v2 (24kHz clean studio quality, pure Kotlin):
 * - Dual-Tap Circular Granular Pitch Shifter (180-deg phase offset Hann crossfade!)
 *   eliminates clicks & buzzing in BOTH recorded playback AND live headphone monitor.
 * - Per-preset Bass / Treble presence EQ so Girl/Woman sound bright & smooth and Man/Monster sound deep & warm.
 * - Noise Gate + Soft tanh limiter + Multi-FX (Ring Mod, Comb Resonator, Chorus, Tremolo, Bandpass Radio, Megaphone, Dual-Tap Echo).
 * - Share transformed WAV directly to WhatsApp/Telegram/Discord.
 */
class VoiceChangerEngine(private val context: Context) {

    companion object {
        const val SAMPLE_RATE = 24000
        private const val MAX_RECORD_SECONDS = 20
        private const val PITCH_BUF_SIZE = 1024 // tight ~42ms buffer (~19ms window = ZERO slapback echo!)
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

    /**
     * Stateful DSP pipeline used identically for BOTH live streaming and offline WAV rendering.
     */
    private class VoiceDspPipeline {
        private val pitchRing = FloatArray(PITCH_BUF_SIZE)
        private var writeIdx = 0
        private var grainPhase = 0.0

        private val echoLen = (SAMPLE_RATE * 0.16f).toInt()
        private val echoBuf = FloatArray(echoLen)
        private var echoIdx = 0

        private val combLen = (SAMPLE_RATE * 0.008f).toInt() // crisp robotic metallic delay
        private val combBuf = FloatArray(combLen)
        private var combIdx = 0

        private val chorusLen = (SAMPLE_RATE * 0.020f).toInt()
        private val chorusBuf = FloatArray(chorusLen)
        private var chorusIdx = 0

        private var ringPhase = 0.0
        private var wobblePhase = 0.0
        private var tremPhase = 0.0
        private var chorusLfoPhase = 0.0

        private var lpBass = 0f
        private var lpBand = 0f
        private var hpBand = 0f
        private var hpTreble = 0f
        private var gateEnv = 0f

        fun processSample(
            inputSample: Float,
            preset: VoicePreset,
            pitchFinePercent: Int,
            echoFinePercent: Int,
            noiseGate: Boolean
        ): Float {
            // Optional smooth noise gate to suppress background fan/room hiss
            var s = inputSample
            if (noiseGate) {
                val lvl = abs(s)
                gateEnv = if (lvl > gateEnv) gateEnv * 0.85f + lvl * 0.15f else gateEnv * 0.994f + lvl * 0.006f
                if (gateEnv < 0.014f) {
                    s *= (gateEnv / 0.014f).coerceIn(0f, 1f)
                }
            }

            // Write dry signal into circular delay buffer
            pitchRing[writeIdx] = s

            // Pitch modulation (Alien/Cartoon wobble)
            var pitch = (preset.pitchFactor * (1f + pitchFinePercent / 100f)).coerceIn(0.45f, 2.25f)
            if (preset.wobbleHz > 0f) {
                pitch = (pitch * (1.0 + 0.11 * sin(wobblePhase))).toFloat().coerceIn(0.45f, 2.3f)
                wobblePhase += 2.0 * PI * preset.wobbleHz / SAMPLE_RATE
            }

            // Tight dual-tap circular granular pitch shifter (~19ms window = crystal-clear, zero double-voice echo)
            val slope = 1.0 - pitch
            val windowSamples = 460.0

            if (abs(pitch - 1.0f) > 0.02f) {
                grainPhase += (slope / windowSamples)
                grainPhase -= kotlin.math.floor(grainPhase)

                val p0 = grainPhase
                val p1 = (grainPhase + 0.5) % 1.0

                val delay0 = 8.0 + p0 * windowSamples
                val delay1 = 8.0 + p1 * windowSamples

                val s0 = readCircular(delay0)
                val s1 = readCircular(delay1)

                // Raised-cosine complementary weights (sum == 1.0 always, smooth!)
                val w0 = (0.5 - 0.5 * cos(2.0 * PI * p0)).toFloat()
                val w1 = 1.0f - w0
                s = s0 * w0 + s1 * w1
            }

            writeIdx = (writeIdx + 1) % PITCH_BUF_SIZE

            // Tone shaping EQ (separates Girl/Anime sparkle from Man/Monster warmth!)
            lpBass += 0.045f * (s - lpBass) // ~170 Hz low-pass for chest bass
            if (preset.bassGain != 0f) {
                s += lpBass * preset.bassGain
            }
            hpTreble += 0.24f * (s - hpTreble)
            val highs = s - hpTreble
            if (preset.trebleGain != 0f) {
                s += highs * preset.trebleGain
            }

            // Walkie-Talkie Bandpass (CODM tactical comms) or Megaphone nasal boost
            if (preset.radioFilter) {
                lpBand += 0.42f * (s - lpBand)
                val bp = lpBand - hpBand
                hpBand += 0.09f * (lpBand - hpBand)
                s = bp * 1.95f
            } else if (preset.megaphoneFilter) {
                lpBand += 0.52f * (s - lpBand)
                val nasal = lpBand - hpBand
                hpBand += 0.14f * (lpBand - hpBand)
                s = (nasal * 2.4f) + s * 0.25f
            }

            // Robotic comb resonator
            if (preset.combMix > 0f) {
                val c = combBuf[combIdx]
                combBuf[combIdx] = s + c * 0.58f
                combIdx = (combIdx + 1) % combLen
                s = s * (1f - preset.combMix * 0.5f) + c * preset.combMix
            }

            // Ring Modulation (Robot / Monster / Alien / Synth)
            if (preset.ringModHz > 0f) {
                val mod = sin(ringPhase).toFloat()
                val blend = if (preset.id == VoicePreset.ROBOT.id) 0.72f else 0.42f
                s = s * (1f - blend) + (s * mod) * blend
                ringPhase += 2.0 * PI * preset.ringModHz / SAMPLE_RATE
            }

            // Subtle Chorus / Detune thickness (Anime / Synth / Alien)
            if (preset.chorusMix > 0f) {
                chorusBuf[chorusIdx] = s
                val lfo = (0.5 + 0.5 * sin(chorusLfoPhase)) * (chorusLen - 4) + 2.0
                val readPos = (chorusIdx - lfo + chorusLen) % chorusLen
                val i0 = readPos.toInt().coerceIn(0, chorusLen - 1)
                val i1 = (i0 + 1) % chorusLen
                val frac = (readPos - i0).toFloat()
                val ch = chorusBuf[i0] * (1f - frac) + chorusBuf[i1] * frac
                s = s * (1f - preset.chorusMix * 0.4f) + ch * preset.chorusMix
                chorusIdx = (chorusIdx + 1) % chorusLen
                chorusLfoPhase += 2.0 * PI * 1.8 / SAMPLE_RATE
            }

            // Ghost Tremolo
            if (preset.tremoloHz > 0f) {
                val trem = (0.68 + 0.32 * sin(tremPhase)).toFloat()
                s *= trem
                tremPhase += 2.0 * PI * preset.tremoloHz / SAMPLE_RATE
            }

            // Mild Bitcrush (robotic digital texture)
            if (preset.bitcrushSteps > 0) {
                val steps = preset.bitcrushSteps.toFloat()
                s = kotlin.math.round(s * steps) / steps
            }

            // Warm overdrive saturation
            if (preset.overdrive > 0f) {
                val gain = 1.0 + preset.overdrive * 2.8
                s = tanh((s * gain).toDouble()).toFloat()
            }

            // Feedback Echo / Reverb
            val echoMix = (preset.echoMix + echoFinePercent / 100f).coerceIn(0f, 0.72f)
            if (echoMix > 0.01f) {
                val d = echoBuf[echoIdx]
                val outMixed = s + d * echoMix
                echoBuf[echoIdx] = (s + d * preset.echoFeedback).coerceIn(-0.98f, 0.98f)
                echoIdx = (echoIdx + 1) % echoLen
                s = outMixed
            } else {
                echoBuf[echoIdx] = 0f
                echoIdx = (echoIdx + 1) % echoLen
            }

            // Smooth final limiter (no ugly digital clipping!)
            return tanh((s * 1.15).toDouble()).toFloat()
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
                } catch (_: Exception) {
                }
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
            } catch (_: Exception) {
            }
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
        } catch (_: Exception) {
        }
        try {
            if (NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
            }
        } catch (_: Exception) {
        }
        return Pair(aec, ns)
    }

    fun stopRecording() {
        isRecording = false
    }

    /**
     * Plays back recorded audio with REAL-TIME preset switching as the user taps different voices!
     */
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
                        val dry = raw[offset + i] / 32768f
                        val wet = dsp.processSample(dry, preset, pitchFine, echoFine, gate)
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
                            val dry = inBuf[i] / 32768f
                            val wet = dsp.processSample(dry, preset, pitchFine, echoFine, gate)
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
            type = "audio/wav"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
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
