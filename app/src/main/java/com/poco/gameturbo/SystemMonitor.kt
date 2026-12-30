package com.poco.gameturbo

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.WindowManager
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

data class SystemSnapshot(
    val fps: Int,
    val displayHz: Int,
    val ramUsedMb: Long,
    val ramTotalMb: Long,
    val ramFreeMb: Long,
    val ramPercent: Int,
    val batteryPercent: Int,
    val batteryTempC: Float,
    val isCharging: Boolean,
    val pingMs: Int,
    val cpuFreqMhz: Int
)

data class BoostResult(
    val freedMb: Long,
    val killedPackages: Int
)

/**
 * Zero-jank telemetry monitor:
 * - Caches display refresh rate and throttles /sys CPU file reads (every 3s)
 * - Runs all Binder / disk reads on a single background worker thread
 * - Guards ping checks with AtomicBoolean so threads never pile up
 */
class SystemMonitor(private val context: Context) {

    @Volatile var currentFps: Int = 60; private set
    @Volatile var latestPingMs: Int = -1; private set

    private var cachedHz: Int = 0
    private var lastCpuReadMs: Long = 0L
    private var cachedCpuMhz: Int = 0
    private var lastBatReadMs: Long = 0L
    private var cachedBatPct: Int = 0
    private var cachedTempC: Float = 0f
    private var cachedCharging: Boolean = false

    private val pingInFlight = AtomicBoolean(false)
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "HyperTurbo-Telemetry").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())

    private var frameCount = 0
    private var lastFrameResetNs = 0L
    private var choreographerRunning = false

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!choreographerRunning) return
            if (lastFrameResetNs == 0L) {
                lastFrameResetNs = frameTimeNanos
            }
            frameCount++
            val elapsedNs = frameTimeNanos - lastFrameResetNs
            if (elapsedNs >= 1_000_000_000L) {
                val measured = (frameCount * 1_000_000_000.0 / elapsedNs).roundToInt()
                currentFps = measured.coerceIn(1, getDisplayRefreshRate())
                frameCount = 0
                lastFrameResetNs = frameTimeNanos
            }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun startFpsTracking() {
        if (choreographerRunning) return
        choreographerRunning = true
        frameCount = 0
        lastFrameResetNs = 0L
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    fun stopFpsTracking() {
        choreographerRunning = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    fun getDisplayRefreshRate(): Int {
        if (cachedHz >= 60) return cachedHz
        return try {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val hz = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                context.display?.refreshRate ?: @Suppress("DEPRECATION") wm.defaultDisplay.refreshRate
            } else {
                @Suppress("DEPRECATION") wm.defaultDisplay.refreshRate
            }
            cachedHz = hz.roundToInt().coerceAtLeast(60)
            cachedHz
        } catch (_: Exception) {
            60
        }
    }

    fun readSnapshotAsync(onResult: (SystemSnapshot) -> Unit) {
        ioExecutor.execute {
            val snap = readSnapshot()
            mainHandler.post { onResult(snap) }
        }
    }

    fun readSnapshot(): SystemSnapshot {
        val now = System.currentTimeMillis()
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)

        val totalMb = (memInfo.totalMem / (1024L * 1024L)).coerceAtLeast(1L)
        val availMb = memInfo.availMem / (1024L * 1024L)
        val usedMb = (totalMb - availMb).coerceAtLeast(0L)
        val ramPct = ((usedMb * 100f) / totalMb).roundToInt().coerceIn(0, 100)

        if (now - lastBatReadMs >= 2500L || cachedBatPct == 0) {
            lastBatReadMs = now
            val batIntent = try {
                context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            } catch (_: Exception) {
                null
            }
            val level = batIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = batIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            cachedBatPct = if (level >= 0 && scale > 0) (level * 100 / scale) else cachedBatPct
            val tempTenths = batIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
            if (tempTenths > 0) cachedTempC = tempTenths / 10f
            val status = batIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            cachedCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
        }

        if (now - lastCpuReadMs >= 3000L) {
            lastCpuReadMs = now
            cachedCpuMhz = readMaxCpuFreqMhz()
        }

        val displayHz = getDisplayRefreshRate()
        return SystemSnapshot(
            fps = currentFps.coerceAtMost(displayHz),
            displayHz = displayHz,
            ramUsedMb = usedMb,
            ramTotalMb = totalMb,
            ramFreeMb = availMb,
            ramPercent = ramPct,
            batteryPercent = cachedBatPct,
            batteryTempC = cachedTempC,
            isCharging = cachedCharging,
            pingMs = latestPingMs,
            cpuFreqMhz = cachedCpuMhz
        )
    }

    private fun readMaxCpuFreqMhz(): Int {
        var maxKhz = 0
        for (core in 0..7) {
            try {
                val f = File("/sys/devices/system/cpu/cpu$core/cpufreq/scaling_cur_freq")
                if (f.exists() && f.canRead()) {
                    val v = f.readText().trim().toIntOrNull() ?: 0
                    if (v > maxKhz) maxKhz = v
                }
            } catch (_: Exception) {
            }
        }
        return maxKhz / 1000
    }

    fun measurePingAsync() {
        if (!pingInFlight.compareAndSet(false, true)) return
        Thread {
            try {
                val hosts = listOf("1.1.1.1" to 53, "8.8.8.8" to 53)
                var result = -1
                for ((host, port) in hosts) {
                    val socket = Socket()
                    try {
                        val start = System.currentTimeMillis()
                        socket.connect(InetSocketAddress(host, port), 1100)
                        result = (System.currentTimeMillis() - start).toInt().coerceAtLeast(1)
                        break
                    } catch (_: Exception) {
                    } finally {
                        try { socket.close() } catch (_: Exception) {}
                    }
                }
                latestPingMs = result
            } finally {
                pingInFlight.set(false)
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    fun boostMemory(excludePackage: String = context.packageName): BoostResult {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val before = ActivityManager.MemoryInfo()
        am.getMemoryInfo(before)

        val pm = context.packageManager
        val installed = try {
            pm.getInstalledApplications(0)
        } catch (_: Exception) {
            emptyList()
        }

        var killed = 0
        for (app in installed) {
            val pkg = app.packageName
            if (pkg == excludePackage || pkg.startsWith("com.android.systemui") || pkg == "android") {
                continue
            }
            try {
                am.killBackgroundProcesses(pkg)
                killed++
            } catch (_: Exception) {
            }
        }
        val after = ActivityManager.MemoryInfo()
        am.getMemoryInfo(after)
        val freedMb = ((after.availMem - before.availMem) / (1024L * 1024L)).coerceAtLeast(0L)
        return BoostResult(freedMb = freedMb, killedPackages = killed)
    }

    fun shutdown() {
        stopFpsTracking()
        ioExecutor.shutdownNow()
    }
}
