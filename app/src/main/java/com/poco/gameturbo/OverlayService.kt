package com.poco.gameturbo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.app.NotificationCompat
import kotlin.math.abs

class OverlayService : Service() {

    companion object {
        const val ACTION_START = "com.poco.gameturbo.ACTION_START"
        const val ACTION_STOP = "com.poco.gameturbo.ACTION_STOP"
        const val ACTION_REFRESH = "com.poco.gameturbo.ACTION_REFRESH"
        const val ACTION_BOOST = "com.poco.gameturbo.ACTION_BOOST"
        private const val CHANNEL_ID = "hyperturbo_overlay_channel"
        private const val NOTIF_ID = 1007

        @Volatile
        var isRunning: Boolean = false
            private set
    }

    private lateinit var windowManager: WindowManager
    private lateinit var prefs: GameTurboPrefs
    private lateinit var monitor: SystemMonitor
    private lateinit var audioManager: AudioManager
    private val handler = Handler(Looper.getMainLooper())

    private var colorOverlayView: View? = null
    private var crosshairOverlayView: CrosshairView? = null
    private var crosshairParams: WindowManager.LayoutParams? = null

    private var hudView: View? = null
    private var hudParams: WindowManager.LayoutParams? = null

    private var edgeHandleView: View? = null
    private var edgeHandleParams: WindowManager.LayoutParams? = null

    private var sidebarView: View? = null
    private var sidebarParams: WindowManager.LayoutParams? = null

    private var pingCounter = 0

    private val updateRunnable = object : Runnable {
        override fun run() {
            if (!isRunning) return
            if (pingCounter % 4 == 0) {
                monitor.measurePingAsync()
            }
            pingCounter++
            updateTelemetryViews()
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        prefs = GameTurboPrefs(this)
        monitor = SystemMonitor(this)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_REFRESH -> {
                if (isRunning && Settings.canDrawOverlays(this)) {
                    syncColorOverlay()
                    syncCrosshairOverlay()
                    syncHudOverlay()
                    refreshSidebarLabels()
                }
                return START_STICKY
            }

            ACTION_BOOST -> {
                performQuickBoost()
                return START_STICKY
            }

            else -> {
                if (!Settings.canDrawOverlays(this)) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startForegroundCompat()
                if (!isRunning) {
                    isRunning = true
                    monitor.startFpsTracking()
                    setupColorOverlay()
                    setupCrosshairOverlay()
                    setupHudOverlay()
                    setupEdgeHandle()
                    handler.post(updateRunnable)
                } else {
                    syncColorOverlay()
                    syncCrosshairOverlay()
                    syncHudOverlay()
                    refreshSidebarLabels()
                }
            }
        }
        return START_STICKY
    }

    private fun startForegroundCompat() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, OverlayService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_turbo_bolt)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text))
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "বন্ধ করুন", stopIntent)
            .build()
    }

    private fun setupColorOverlay() {
        val view = View(this).apply {
            setBackgroundColor(prefs.resolvedFilterColor())
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        safeAddView(view, params)
        colorOverlayView = view
        syncColorOverlay()
    }

    private fun syncColorOverlay() {
        val v = colorOverlayView ?: return
        val color = prefs.resolvedFilterColor()
        v.setBackgroundColor(color)
        v.visibility = if (color == Color.TRANSPARENT) View.GONE else View.VISIBLE
    }

    private fun setupCrosshairOverlay() {
        val view = CrosshairView(this).apply {
            applyPrefs(prefs)
        }
        val sizePx = (96 * resources.displayMetrics.density).toInt()
        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
            x = prefs.crosshairOffsetX
            y = prefs.crosshairOffsetY
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        safeAddView(view, params)
        crosshairOverlayView = view
        crosshairParams = params
        syncCrosshairOverlay()
    }

    private fun syncCrosshairOverlay() {
        val v = crosshairOverlayView ?: return
        val p = crosshairParams ?: return
        v.applyPrefs(prefs)
        p.x = prefs.crosshairOffsetX
        p.y = prefs.crosshairOffsetY
        v.visibility = if (prefs.crosshairEnabled) View.VISIBLE else View.GONE
        safeUpdateLayout(v, p)
    }

    private fun setupHudOverlay() {
        val view = LayoutInflater.from(this).inflate(R.layout.overlay_hud, null)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 28
            y = 120
        }

        makeDraggable(view, params) {
            // Optional tap opens sidebar
            toggleSidebar()
        }

        safeAddView(view, params)
        hudView = view
        hudParams = params
        syncHudOverlay()
    }

    private fun syncHudOverlay() {
        val v = hudView ?: return
        v.visibility = if (prefs.fpsHudEnabled) View.VISIBLE else View.GONE
        v.findViewById<View>(R.id.tvHudTemp).visibility =
            if (prefs.showTempInHud) View.VISIBLE else View.GONE
        v.findViewById<View>(R.id.tvHudSep1).visibility =
            if (prefs.showTempInHud) View.VISIBLE else View.GONE
        v.findViewById<View>(R.id.tvHudRam).visibility =
            if (prefs.showRamInHud) View.VISIBLE else View.GONE
        v.findViewById<View>(R.id.tvHudSep2).visibility =
            if (prefs.showRamInHud) View.VISIBLE else View.GONE
        v.findViewById<View>(R.id.tvHudPing).visibility =
            if (prefs.showPingInHud) View.VISIBLE else View.GONE
        v.findViewById<View>(R.id.tvHudSep3).visibility =
            if (prefs.showPingInHud) View.VISIBLE else View.GONE
    }

    private fun setupEdgeHandle() {
        val density = resources.displayMetrics.density
        val handle = View(this).apply {
            background = getDrawable(R.drawable.bg_edge_handle)
            alpha = 0.72f
        }
        val params = WindowManager.LayoutParams(
            (10 * density).toInt(),
            (72 * density).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = (resources.displayMetrics.heightPixels * 0.32f).toInt()
        }

        makeDraggable(handle, params, snapToEdge = true) {
            toggleSidebar()
        }

        safeAddView(handle, params)
        edgeHandleView = handle
        edgeHandleParams = params
    }

    private fun toggleSidebar() {
        if (sidebarView != null) {
            closeSidebar()
        } else {
            openSidebar()
        }
    }

    private fun openSidebar() {
        if (sidebarView != null) return
        val view = LayoutInflater.from(this).inflate(R.layout.overlay_sidebar, null)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            x = 22
            y = 0
        }

        view.findViewById<View>(R.id.btnSidebarClose).setOnClickListener {
            closeSidebar()
        }
        view.findViewById<View>(R.id.btnSbBoost).setOnClickListener {
            performQuickBoost()
        }
        view.findViewById<View>(R.id.btnSbCrosshair).setOnClickListener {
            prefs.crosshairEnabled = !prefs.crosshairEnabled
            syncCrosshairOverlay()
            refreshSidebarLabels()
        }
        view.findViewById<View>(R.id.btnSbCrosshairStyle).setOnClickListener {
            val next = (prefs.crosshairStyle + 1) % CrosshairStyle.entries.size
            prefs.crosshairStyle = next
            prefs.crosshairEnabled = true
            syncCrosshairOverlay()
            refreshSidebarLabels()
        }
        view.findViewById<View>(R.id.btnSbColor).setOnClickListener {
            val presets = ColorPreset.entries.filter { it != ColorPreset.CUSTOM }
            if (!prefs.colorEnabled) {
                prefs.colorEnabled = true
                prefs.colorPreset = ColorPreset.VIVID.id
                if (prefs.colorIntensity < 8) prefs.colorIntensity = ColorPreset.VIVID.defaultIntensity
            } else {
                val idx = presets.indexOfFirst { it.id == prefs.colorPreset }.coerceAtLeast(0)
                val next = presets[(idx + 1) % presets.size]
                if (next == ColorPreset.OFF) {
                    prefs.colorEnabled = false
                } else {
                    prefs.colorPreset = next.id
                    prefs.colorIntensity = next.defaultIntensity
                }
            }
            syncColorOverlay()
            refreshSidebarLabels()
            view.findViewById<SeekBar>(R.id.seekSbColorAlpha).progress = prefs.colorIntensity
        }
        view.findViewById<View>(R.id.btnSbHud).setOnClickListener {
            prefs.fpsHudEnabled = !prefs.fpsHudEnabled
            syncHudOverlay()
            refreshSidebarLabels()
        }
        view.findViewById<View>(R.id.btnSbDnd).setOnClickListener {
            toggleDnd()
            refreshSidebarLabels()
        }
        view.findViewById<View>(R.id.btnSbVoiceStudio).setOnClickListener {
            closeSidebar()
            val i = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("open_tab", "voice")
            }
            startActivity(i)
        }
        view.findViewById<View>(R.id.btnSbStop).setOnClickListener {
            stopSelf()
        }

        // Volume slider
        val seekVol = view.findViewById<SeekBar>(R.id.seekSbVolume)
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        seekVol.max = maxVol
        seekVol.progress = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        seekVol.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0)
                }
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        // Color intensity slider (capped at 32% so Android 12+ touch pass-through always works)
        val seekColor = view.findViewById<SeekBar>(R.id.seekSbColorAlpha)
        seekColor.progress = prefs.colorIntensity
        seekColor.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    prefs.colorIntensity = progress
                    if (progress > 0 && !prefs.colorEnabled) {
                        prefs.colorEnabled = true
                        if (prefs.colorPreset == ColorPreset.OFF.id) {
                            prefs.colorPreset = ColorPreset.VIVID.id
                        }
                    }
                    syncColorOverlay()
                    refreshSidebarLabels()
                }
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        // Soundboard quick clips
        view.findViewById<View>(R.id.btnFxPing).setOnClickListener { SoundboardPlayer.play(SoundFx.PING) }
        view.findViewById<View>(R.id.btnFxLaser).setOnClickListener { SoundboardPlayer.play(SoundFx.LASER) }
        view.findViewById<View>(R.id.btnFxHorn).setOnClickListener { SoundboardPlayer.play(SoundFx.HORN) }
        view.findViewById<View>(R.id.btnFxBoom).setOnClickListener { SoundboardPlayer.play(SoundFx.BOOM) }

        safeAddView(view, params)
        sidebarView = view
        sidebarParams = params
        refreshSidebarLabels()
        updateTelemetryViews()
    }

    private fun closeSidebar() {
        sidebarView?.let { safeRemoveView(it) }
        sidebarView = null
        sidebarParams = null
    }

    private fun refreshSidebarLabels() {
        val v = sidebarView ?: return
        val style = CrosshairStyle.fromId(prefs.crosshairStyle)
        val preset = ColorPreset.fromId(prefs.colorPreset)

        v.findViewById<TextView>(R.id.btnSbCrosshair).apply {
            text = if (prefs.crosshairEnabled) "Aim: ON" else "Aim: OFF"
            background = getDrawable(if (prefs.crosshairEnabled) R.drawable.bg_tile_selected else R.drawable.bg_tile)
        }
        v.findViewById<TextView>(R.id.btnSbCrosshairStyle).text = "Style: ${style.label}"

        v.findViewById<TextView>(R.id.btnSbColor).apply {
            text = if (prefs.colorEnabled && preset != ColorPreset.OFF) {
                "Color: ${preset.label.substringBefore(" ")}"
            } else {
                "Color: OFF"
            }
            background = getDrawable(
                if (prefs.colorEnabled && preset != ColorPreset.OFF) R.drawable.bg_tile_selected else R.drawable.bg_tile
            )
        }

        v.findViewById<TextView>(R.id.btnSbHud).apply {
            text = if (prefs.fpsHudEnabled) "HUD: ON" else "HUD: OFF"
            background = getDrawable(if (prefs.fpsHudEnabled) R.drawable.bg_tile_selected else R.drawable.bg_tile)
        }

        val nm = getSystemService(NotificationManager::class.java)
        val dndActive = nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_PRIORITY ||
            nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_NONE
        v.findViewById<TextView>(R.id.btnSbDnd).apply {
            text = if (dndActive) "DND: ON" else "DND: OFF"
            background = getDrawable(if (dndActive) R.drawable.bg_tile_selected else R.drawable.bg_tile)
        }
    }

    private fun toggleDnd() {
        val nm = getSystemService(NotificationManager::class.java)
        if (!nm.isNotificationPolicyAccessGranted) {
            showSidebarStatus("আগে Setup ট্যাবে DND পারমিশন দিন")
            return
        }
        val active = nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        nm.setInterruptionFilter(
            if (active) NotificationManager.INTERRUPTION_FILTER_ALL
            else NotificationManager.INTERRUPTION_FILTER_PRIORITY
        )
        showSidebarStatus(if (active) "DND বন্ধ করা হয়েছে" else "DND চালু — কল/নোটিফিকেশন মিউট")
    }

    private fun performQuickBoost() {
        showSidebarStatus("RAM অপ্টিমাইজ হচ্ছে...")
        Thread {
            val res = monitor.boostMemory()
            handler.post {
                val msg = if (res.freedMb > 0) {
                    "বুস্ট সফল! +${res.freedMb} MB ফ্রি হয়েছে"
                } else {
                    "সিস্টেম ইতিমধ্যেই ক্লিন (${res.killedPackages} অ্যাপ স্ক্যান)"
                }
                showSidebarStatus(msg)
                updateTelemetryViews()
            }
        }.start()
    }

    private fun showSidebarStatus(msg: String) {
        val tv = sidebarView?.findViewById<TextView>(R.id.tvSbStatus) ?: return
        tv.text = msg
        tv.visibility = View.VISIBLE
        handler.postDelayed({
            tv.visibility = View.GONE
        }, 3000L)
    }

    private fun updateTelemetryViews() {
        val snap = monitor.readSnapshot()
        val pingText = if (snap.pingMs > 0) "${snap.pingMs} ms" else "-- ms"
        val pingColor = when {
            snap.pingMs in 1..60 -> getColor(R.color.neon_green)
            snap.pingMs in 61..120 -> getColor(R.color.neon_amber)
            snap.pingMs > 120 -> getColor(R.color.neon_red)
            else -> getColor(R.color.text_primary)
        }
        val tempColor = when {
            snap.batteryTempC < 38f -> getColor(R.color.neon_green)
            snap.batteryTempC < 42f -> getColor(R.color.neon_amber)
            else -> getColor(R.color.neon_red)
        }

        hudView?.let { h ->
            h.findViewById<TextView>(R.id.tvHudFps).text = "${snap.fps}/${snap.displayHz} FPS"
            h.findViewById<TextView>(R.id.tvHudTemp).apply {
                text = String.format("%.1f°C", snap.batteryTempC)
                setTextColor(tempColor)
            }
            h.findViewById<TextView>(R.id.tvHudRam).text = "RAM ${snap.ramPercent}%"
            h.findViewById<TextView>(R.id.tvHudPing).apply {
                text = pingText
                setTextColor(pingColor)
            }
        }

        sidebarView?.let { s ->
            s.findViewById<TextView>(R.id.tvSbFps).text = "${snap.fps}/${snap.displayHz}"
            s.findViewById<TextView>(R.id.tvSbTemp).apply {
                text = String.format("%.1f°C", snap.batteryTempC)
                setTextColor(tempColor)
            }
            s.findViewById<TextView>(R.id.tvSbRam).text =
                String.format("%.1fG", snap.ramFreeMb / 1024f)
            s.findViewById<TextView>(R.id.tvSbPing).apply {
                text = if (snap.pingMs > 0) "${snap.pingMs}" else "--"
                setTextColor(pingColor)
            }
        }
    }

    private fun makeDraggable(
        view: View,
        params: WindowManager.LayoutParams,
        snapToEdge: Boolean = false,
        onTap: () -> Unit
    ) {
        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) moved = true
                    params.x = (initX + dx).coerceAtLeast(0)
                    params.y = (initY + dy).coerceAtLeast(0)
                    safeUpdateLayout(view, params)
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        onTap()
                    } else if (snapToEdge) {
                        val screenW = resources.displayMetrics.widthPixels
                        params.x = if (params.x + view.width / 2 < screenW / 2) 0 else screenW - view.width
                        safeUpdateLayout(view, params)
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun safeAddView(view: View, params: WindowManager.LayoutParams) {
        try {
            windowManager.addView(view, params)
        } catch (_: Exception) {
        }
    }

    private fun safeUpdateLayout(view: View, params: WindowManager.LayoutParams) {
        try {
            if (view.isAttachedToWindow) {
                windowManager.updateViewLayout(view, params)
            }
        } catch (_: Exception) {
        }
    }

    private fun safeRemoveView(view: View) {
        try {
            if (view.isAttachedToWindow) {
                windowManager.removeView(view)
            }
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        isRunning = false
        handler.removeCallbacksAndMessages(null)
        monitor.stopFpsTracking()
        closeSidebar()
        edgeHandleView?.let { safeRemoveView(it) }
        hudView?.let { safeRemoveView(it) }
        crosshairOverlayView?.let { safeRemoveView(it) }
        colorOverlayView?.let { safeRemoveView(it) }
        super.onDestroy()
    }
}
