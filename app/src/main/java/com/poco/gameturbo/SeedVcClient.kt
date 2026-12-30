package com.poco.gameturbo

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Gradio 5 REST API client for Seed-VC zero-shot neural AI voice conversion.
 * Default endpoint: https://plachta-seed-vc.hf.space (public ZeroGPU Space)
 * Also supports any user-hosted Gradio Seed-VC URL (e.g. own Colab / HF Space).
 *
 * Strictly BYO Reference Audio: users pick their own or authorized audio clip (<=25s).
 */
class SeedVcClient(private val context: Context) {

    companion object {
        const val DEFAULT_SPACE_URL = "https://plachta-seed-vc.hf.space"
        private const val MAX_REF_BYTES = 15L * 1024L * 1024L // 15 MB guard
    }

    private var mediaPlayer: MediaPlayer? = null
    private val cancelled = AtomicBoolean(false)

    @Volatile var isConverting = false; private set
    @Volatile var lastOutputFile: File? = null; private set

    fun copyReferenceAudioToCache(uri: Uri): Pair<File, String>? {
        return try {
            val cr = context.contentResolver
            var displayName = "reference_audio.wav"
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val name = c.getString(0)
                    if (!name.isNullOrBlank()) displayName = name
                }
            }
            val ext = displayName.substringAfterLast('.', "wav").lowercase()
                .takeIf { it in listOf("wav", "mp3", "m4a", "ogg", "flac", "aac") } ?: "wav"
            val dir = File(context.cacheDir, "ai_voice").apply { mkdirs() }
            val out = File(dir, "ref_audio.$ext")
            var total = 0L
            cr.openInputStream(uri)?.use { input ->
                FileOutputStream(out).use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        total += r
                        if (total > MAX_REF_BYTES) throw Exception("ফাইলটি ১৫ MB-এর বেশি!")
                        output.write(buf, 0, r)
                    }
                }
            } ?: return null
            if (out.length() < 1000L) return null
            Pair(out, displayName)
        } catch (_: Exception) {
            null
        }
    }

    fun cancelConversion() {
        cancelled.set(true)
    }

    fun convertAsync(
        baseUrlRaw: String,
        sourceWav: File,
        referenceFile: File,
        useV2Style: Boolean,
        diffusionSteps: Int,
        pitchShiftSemitones: Int,
        onProgress: (String) -> Unit,
        onSuccess: (outputFile: File) -> Unit,
        onError: (String) -> Unit
    ) {
        if (isConverting) return
        isConverting = true
        cancelled.set(false)

        val baseUrl = baseUrlRaw.trim().trimEnd('/').ifEmpty { DEFAULT_SPACE_URL }
        if (!baseUrl.startsWith("https://") && !baseUrl.startsWith("http://")) {
            isConverting = false
            onError("সঠিক URL দিন (https:// দিয়ে শুরু)")
            return
        }

        Thread {
            try {
                onProgress("১/৪ • আপনার ভয়েস আপলোড হচ্ছে...")
                val srcServerPath = uploadFileToGradio(baseUrl, sourceWav)
                if (cancelled.get()) throw Exception("বাতিল করা হয়েছে")

                onProgress("২/৪ • রেফারেন্স ক্লিপ আপলোড হচ্ছে...")
                val refServerPath = uploadFileToGradio(baseUrl, referenceFile)
                if (cancelled.get()) throw Exception("বাতিল করা হয়েছে")

                val endpoint = if (useV2Style) "predict" else "predict_1"
                val dataArray = buildPayload(
                    srcServerPath = srcServerPath,
                    refServerPath = refServerPath,
                    useV2Style = useV2Style,
                    diffusionSteps = diffusionSteps,
                    pitchShiftSemitones = pitchShiftSemitones
                )

                onProgress("৩/৪ • AI GPU-তে ভয়েস কনভার্ট হচ্ছে... (১০–৩০ সেকেন্ড)")
                val eventId = startGradioCall(baseUrl, endpoint, dataArray)
                if (cancelled.get()) throw Exception("বাতিল করা হয়েছে")

                val resultAudioUrl = waitForGradioSseResult(baseUrl, endpoint, eventId, onProgress)
                if (cancelled.get()) throw Exception("বাতিল করা হয়েছে")

                onProgress("৪/৪ • কনভার্টেড অডিও ডাউনলোড হচ্ছে...")
                val outDir = File(context.cacheDir, "ai_voice").apply { mkdirs() }
                val ext = if (resultAudioUrl.contains(".mp3", ignoreCase = true)) "mp3" else "wav"
                val outFile = File(outDir, "ai_result_${System.currentTimeMillis()}.$ext")
                // Keep cache clean
                outDir.listFiles()?.filter { it.name.startsWith("ai_result_") }?.forEach { it.delete() }
                downloadBinary(resultAudioUrl, outFile)

                lastOutputFile = outFile
                isConverting = false
                onSuccess(outFile)
            } catch (e: Exception) {
                isConverting = false
                onError(humanizeError(e.message))
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    private fun buildPayload(
        srcServerPath: String,
        refServerPath: String,
        useV2Style: Boolean,
        diffusionSteps: Int,
        pitchShiftSemitones: Int
    ): JSONArray {
        val srcObj = JSONObject().apply {
            put("path", srcServerPath)
            put("meta", JSONObject().put("_type", "gradio.FileData"))
        }
        val refObj = JSONObject().apply {
            put("path", refServerPath)
            put("meta", JSONObject().put("_type", "gradio.FileData"))
        }
        return JSONArray().apply {
            put(srcObj)
            put(refObj)
            if (useV2Style) {
                // /predict (V2 — Voice & Style Conversion, 11 params)
                put(diffusionSteps.coerceIn(8, 50))
                put(1.0)  // length_adjust
                put(0.0)  // intelligebility_cfg_rate
                put(0.72) // similarity_cfg_rate
                put(0.9)  // top_p
                put(1.0)  // temperature
                put(1.0)  // repetition_penalty
                put(true) // convert_style
                put(false) // anonymization_only
            } else {
                // /predict_1 (V1 — Fast Voice Conversion, 8 params)
                put(diffusionSteps.coerceIn(5, 40))
                put(1.0)  // length_adjust
                put(0.72) // inference_cfg_rate
                put(false) // f0_condition
                put(true) // auto_f0_adjust
                put(pitchShiftSemitones.coerceIn(-24, 24))
            }
        }
    }

    private fun uploadFileToGradio(baseUrl: String, file: File): String {
        val boundary = "----HyperTurbo${UUID.randomUUID()}"
        val url = URL("$baseUrl/gradio_api/upload")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 20000
            readTimeout = 45000
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setRequestProperty("User-Agent", "HyperTurboX-Android")
        }
        try {
            val mime = when (file.extension.lowercase()) {
                "mp3" -> "audio/mpeg"
                "m4a" -> "audio/mp4"
                "ogg" -> "audio/ogg"
                "flac" -> "audio/flac"
                else -> "audio/wav"
            }
            DataOutputStream(conn.outputStream).use { dos ->
                dos.writeBytes("--$boundary\r\n")
                dos.writeBytes("Content-Disposition: form-data; name=\"files\"; filename=\"${file.name}\"\r\n")
                dos.writeBytes("Content-Type: $mime\r\n\r\n")
                file.inputStream().use { input ->
                    val buf = ByteArray(8192)
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        dos.write(buf, 0, r)
                    }
                }
                dos.writeBytes("\r\n--$boundary--\r\n")
                dos.flush()
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw Exception("Upload failed (HTTP $code)")
            val arr = JSONArray(body)
            if (arr.length() == 0) throw Exception("সার্ভার থেকে আপলোড পাথ আসেনি")
            return arr.getString(0)
        } finally {
            conn.disconnect()
        }
    }

    private fun startGradioCall(baseUrl: String, endpoint: String, dataArray: JSONArray): String {
        val url = URL("$baseUrl/gradio_api/call/$endpoint")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 20000
            readTimeout = 30000
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("User-Agent", "HyperTurboX-Android")
        }
        try {
            val payload = JSONObject().put("data", dataArray).toString()
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw Exception("API call failed (HTTP $code)")
            val obj = JSONObject(body)
            val eventId = obj.optString("event_id", "")
            if (eventId.isEmpty()) throw Exception("সার্ভার event_id পাঠায়নি")
            return eventId
        } finally {
            conn.disconnect()
        }
    }

    private fun waitForGradioSseResult(
        baseUrl: String,
        endpoint: String,
        eventId: String,
        onProgress: (String) -> Unit
    ): String {
        val url = URL("$baseUrl/gradio_api/call/$endpoint/$eventId")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 20000
            readTimeout = 120000 // ZeroGPU cold queue can take up to ~60-90s
            setRequestProperty("Accept", "text/event-stream")
            setRequestProperty("User-Agent", "HyperTurboX-Android")
        }
        try {
            if (conn.responseCode !in 200..299) {
                throw Exception("Result stream error (HTTP ${conn.responseCode})")
            }
            BufferedReader(InputStreamReader(conn.inputStream)).use { reader ->
                var currentEvent = ""
                val dataBuf = StringBuilder()
                while (!cancelled.get()) {
                    val line = reader.readLine() ?: break
                    when {
                        line.startsWith("event:") -> {
                            currentEvent = line.removePrefix("event:").trim()
                            dataBuf.setLength(0)
                            if (currentEvent == "heartbeat") {
                                onProgress("৩/৪ • AI GPU-তে প্রসেস চলছে, একটু অপেক্ষা করুন...")
                            }
                        }

                        line.startsWith("data:") -> {
                            dataBuf.append(line.removePrefix("data:").trim())
                        }

                        line.isBlank() && currentEvent.isNotEmpty() -> {
                            val payload = dataBuf.toString()
                            if (currentEvent == "error") {
                                throw Exception("ZeroGPU busy or quota limit: $payload")
                            }
                            if (currentEvent == "complete" && payload.isNotEmpty()) {
                                return extractAudioUrlFromOutput(baseUrl, payload)
                            }
                            currentEvent = ""
                            dataBuf.setLength(0)
                        }
                    }
                }
                if (currentEvent == "complete" && dataBuf.isNotEmpty()) {
                    return extractAudioUrlFromOutput(baseUrl, dataBuf.toString())
                }
                if (currentEvent == "error" && dataBuf.isNotEmpty()) {
                    throw Exception("ZeroGPU busy or quota limit: $dataBuf")
                }
            }
            throw Exception("সার্ভার থেকে অডিও রেসপন্স আসেনি (কিউ/লিমিট শেষ হতে পারে)")
        } finally {
            conn.disconnect()
        }
    }

    private fun extractAudioUrlFromOutput(baseUrl: String, jsonPayload: String): String {
        val arr = JSONArray(jsonPayload)
        // Outputs are [streamAudio, fullAudio] — prefer index 1 (full quality), fallback to index 0
        val candidateIndices = listOf(1, 0)
        for (idx in candidateIndices) {
            if (idx >= arr.length() || arr.isNull(idx)) continue
            val item = arr.opt(idx)
            if (item is JSONObject) {
                val url = item.optString("url", "")
                if (url.startsWith("http")) return url
                val path = item.optString("path", "")
                if (path.isNotEmpty()) return "$baseUrl/gradio_api/file=$path"
            } else if (item is String && item.isNotEmpty()) {
                return if (item.startsWith("http")) item else "$baseUrl/gradio_api/file=$item"
            }
        }
        throw Exception("কনভার্টেড অডিও লিংক পাওয়া যায়নি")
    }

    private fun downloadBinary(fileUrl: String, outFile: File) {
        val conn = (URL(fileUrl).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 20000
            readTimeout = 60000
            setRequestProperty("User-Agent", "HyperTurboX-Android")
        }
        try {
            if (conn.responseCode !in 200..299) {
                throw Exception("Audio download failed (HTTP ${conn.responseCode})")
            }
            conn.inputStream.use { input ->
                FileOutputStream(outFile).use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        output.write(buf, 0, r)
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    fun playLastOutput(onDone: () -> Unit, onError: (String) -> Unit) {
        val file = lastOutputFile ?: run {
            onError("আগে AI Convert করুন")
            return
        }
        if (!file.exists()) {
            onError("অডিও ফাইল পাওয়া যায়নি")
            return
        }
        stopPlayback()
        try {
            mediaPlayer = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener {
                    stopPlayback()
                    onDone()
                }
                setOnErrorListener { _, _, _ ->
                    stopPlayback()
                    onError("প্লে করা যায়নি")
                    true
                }
                prepare()
                start()
            }
        } catch (e: Exception) {
            onError(e.message ?: "প্লে এরর")
        }
    }

    fun stopPlayback() {
        try {
            mediaPlayer?.stop()
        } catch (_: Exception) {
        }
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null
    }

    private fun humanizeError(msg: String?): String {
        val m = msg.orEmpty()
        return when {
            m.contains("ZeroGPU", ignoreCase = true) || m.contains("quota", ignoreCase = true) ->
                "ফ্রি ZeroGPU লিমিট/কিউ ফুল আছে। কিছুক্ষণ পর চেষ্টা করুন অথবা নিজের Colab/HF URL দিন।"
            m.contains("HTTP 503", ignoreCase = true) || m.contains("HTTP 429", ignoreCase = true) ->
                "AI সার্ভার এখন ব্যস্ত (HTTP 429/503)। একটু পর আবার চেষ্টা করুন।"
            m.contains("UnknownHost", ignoreCase = true) ->
                "ইন্টারনেট বা সার্ভার URL চেক করুন।"
            m.isNotBlank() -> m
            else -> "AI কনভার্সন ব্যর্থ হয়েছে।"
        }
    }

    fun release() {
        cancelConversion()
        stopPlayback()
    }
}
