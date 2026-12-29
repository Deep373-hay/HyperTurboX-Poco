package com.poco.gameturbo

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class AppReleaseInfo(
    val tagName: String,
    val versionName: String,
    val title: String,
    val notes: String,
    val apkUrl: String,
    val apkSizeBytes: Long
)

object UpdateChecker {
    private const val REPO_LATEST_API =
        "https://api.github.com/repos/Deep373-hay/HyperTurboX-Poco/releases/latest"

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var pendingInstallApk: File? = null

    fun currentVersionName(activity: Activity): String {
        return try {
            val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                activity.packageManager.getPackageInfo(activity.packageName, android.content.pm.PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                activity.packageManager.getPackageInfo(activity.packageName, 0)
            }
            pi.versionName ?: "1.0.0"
        } catch (_: Exception) {
            "1.0.0"
        }
    }

    /**
     * Call inside MainActivity.onResume() so if the user just granted "Install unknown apps",
     * the already-downloaded APK launches immediately.
     */
    fun resumePendingInstallIfReady(activity: Activity) {
        val file = pendingInstallApk ?: return
        if (!file.exists()) {
            pendingInstallApk = null
            return
        }
        val canInstall = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            activity.packageManager.canRequestPackageInstalls()
        } else true
        if (canInstall) {
            pendingInstallApk = null
            launchInstaller(activity, file)
        }
    }

    fun checkForUpdates(activity: Activity, manual: Boolean) {
        val currentVer = currentVersionName(activity)
        Thread {
            try {
                val info = fetchLatestRelease()
                if (activity.isFinishing || activity.isDestroyed) return@Thread
                mainHandler.post {
                    if (activity.isFinishing || activity.isDestroyed) return@post
                    if (info == null) {
                        if (manual) {
                            Toast.makeText(activity, "আপডেট তথ্য পাওয়া যায়নি", Toast.LENGTH_SHORT).show()
                        }
                        return@post
                    }
                    if (isNewerVersion(info.versionName, currentVer)) {
                        showUpdateDialog(activity, currentVer, info)
                    } else if (manual) {
                        Toast.makeText(
                            activity,
                            "✅ আপনার অ্যাপ আপ-টু-ডেট আছে (v$currentVer)",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            } catch (e: Exception) {
                if (manual && !activity.isFinishing && !activity.isDestroyed) {
                    mainHandler.post {
                        Toast.makeText(
                            activity,
                            "আপডেট চেক করতে ইন্টারনেট চেক করুন",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    private fun fetchLatestRelease(): AppReleaseInfo? {
        val conn = (URL(REPO_LATEST_API).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "HyperTurboX-Android")
        }
        try {
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val tag = json.optString("tag_name", "").trim()
            val ver = tag.removePrefix("v").removePrefix("V").trim()
            if (ver.isEmpty()) return null
            val title = json.optString("name", "HyperTurbo X $tag")
            val notes = json.optString("body", "নতুন ফিচার ও বাগ ফিক্স।").trim()
            val assets = json.optJSONArray("assets") ?: return null
            var apkUrl = ""
            var apkSize = 0L
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.optString("name", "")
                if (name.endsWith(".apk", ignoreCase = true)) {
                    apkUrl = a.optString("browser_download_url", "")
                    apkSize = a.optLong("size", 0L)
                    break
                }
            }
            if (apkUrl.isEmpty()) return null
            return AppReleaseInfo(
                tagName = tag,
                versionName = ver,
                title = title,
                notes = notes,
                apkUrl = apkUrl,
                apkSizeBytes = apkSize
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun isNewerVersion(remote: String, local: String): Boolean {
        val rParts = remote.split(".").map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val lParts = local.split(".").map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val maxLen = maxOf(rParts.size, lParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val l = lParts.getOrElse(i) { 0 }
            if (r != l) return r > l
        }
        return false
    }

    private fun showUpdateDialog(activity: Activity, currentVer: String, info: AppReleaseInfo) {
        val sizeMb = if (info.apkSizeBytes > 0) {
            String.format("%.1f MB", info.apkSizeBytes / (1024f * 1024f))
        } else "APK"
        val cleanNotes = info.notes.take(450)
        AlertDialog.Builder(activity)
            .setTitle("🚀 নতুন আপডেট: v${info.versionName}")
            .setMessage(
                "বর্তমান ভার্সন: v$currentVer\nনতুন ভার্সন: v${info.versionName} ($sizeMb)\n\n$cleanNotes"
            )
            .setPositiveButton("Update Now") { _, _ ->
                downloadAndInstall(activity, info)
            }
            .setNegativeButton("পরে", null)
            .setCancelable(true)
            .show()
    }

    private fun downloadAndInstall(activity: Activity, info: AppReleaseInfo) {
        val density = activity.resources.displayMetrics.density
        val pad = (20 * density).toInt()

        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad / 2)
        }
        val tvMsg = TextView(activity).apply {
            text = "ডাউনলোড শুরু হচ্ছে..."
            textSize = 13f
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val progress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            this.progress = 0
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (12 * density).toInt()
            ).apply { topMargin = (12 * density).toInt() }
        }
        box.addView(tvMsg)
        box.addView(progress)

        val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
        val dialog = AlertDialog.Builder(activity)
            .setTitle("Downloading v${info.versionName}")
            .setView(box)
            .setCancelable(false)
            .setNegativeButton("Cancel") { _, _ -> cancelled.set(true) }
            .create()
        dialog.show()

        Thread {
            var conn: HttpURLConnection? = null
            try {
                // Follow GitHub release redirects (api/github -> objects.githubusercontent.com)
                var url = info.apkUrl
                var redirects = 0
                while (redirects < 6) {
                    conn = (URL(url).openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = false
                        connectTimeout = 15000
                        readTimeout = 30000
                        setRequestProperty("User-Agent", "HyperTurboX-Android")
                    }
                    val code = conn.responseCode
                    if (code in 301..308) {
                        val next = conn.getHeaderField("Location") ?: break
                        conn.disconnect()
                        url = next
                        redirects++
                    } else {
                        break
                    }
                }

                val c = conn ?: throw Exception("কানেকশন তৈরি করা যায়নি")
                if (c.responseCode !in 200..299) {
                    throw Exception("HTTP ${c.responseCode}")
                }
                val totalBytes = if (c.contentLengthLong > 0) c.contentLengthLong else info.apkSizeBytes

                val dir = File(activity.cacheDir, "updates").apply { mkdirs() }
                // Clean old cached APKs
                dir.listFiles()?.forEach { it.delete() }
                val outFile = File(dir, "HyperTurboX-v${info.versionName}.apk")

                c.inputStream.use { input ->
                    FileOutputStream(outFile).use { output ->
                        val buf = ByteArray(16 * 1024)
                        var downloaded = 0L
                        var lastPct = -1
                        while (!cancelled.get()) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            downloaded += read
                            if (totalBytes > 0) {
                                val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    val dlMb = downloaded / (1024f * 1024f)
                                    val totMb = totalBytes / (1024f * 1024f)
                                    mainHandler.post {
                                        progress.progress = pct
                                        tvMsg.text = String.format("ডাউনলোড হচ্ছে: %d%% (%.1f / %.1f MB)", pct, dlMb, totMb)
                                    }
                                }
                            }
                        }
                    }
                }

                mainHandler.post {
                    if (dialog.isShowing) dialog.dismiss()
                    if (cancelled.get()) {
                        outFile.delete()
                        return@post
                    }
                    promptOrLaunchInstall(activity, outFile)
                }
            } catch (e: Exception) {
                mainHandler.post {
                    if (dialog.isShowing) dialog.dismiss()
                    Toast.makeText(
                        activity,
                        "ডাউনলোড ব্যর্থ: ${e.message ?: "নেটওয়ার্ক এরর"}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } finally {
                conn?.disconnect()
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    private fun promptOrLaunchInstall(activity: Activity, apkFile: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            pendingInstallApk = apkFile
            AlertDialog.Builder(activity)
                .setTitle("ইনস্টল পারমিশন দিন")
                .setMessage("অ্যাপের ভেতর থেকেই আপডেট ইনস্টল করতে পরের স্ক্রিনে 'Install unknown apps' Allow করুন। ব্যাক করলে সাথে সাথে ইনস্টল শুরু হবে!")
                .setPositiveButton("Allow Settings") { _, _ ->
                    activity.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:${activity.packageName}")
                        )
                    )
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        launchInstaller(activity, apkFile)
    }

    private fun launchInstaller(activity: Activity, apkFile: File) {
        try {
            val uri = FileProvider.getUriForFile(
                activity,
                "${activity.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(
                activity,
                "ইনস্টলার খোলা যায়নি: ${e.message}",
                Toast.LENGTH_LONG
            ).show()
        }
    }
}
