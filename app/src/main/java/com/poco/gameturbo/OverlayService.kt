package com.poco.gameturbo

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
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
    private lateinit var voiceEngine: VoiceChangerEngine
    private val handler = Handler(Looper.getMainLooper())

    private var colorOverlayView: ColorEnhanceOverlayView? = null
    private var crosshairOverlayView: CrosshairView? = null
    private var crosshairParams: WindowManager.LayoutParams? = null

    private var hudView: View? = null
    private var hudParams: WindowManager.LayoutParams? = null

    private var timerView: View? = null
    private var timerParams: WindowManager.LayoutParams? = null
    private var timerSeconds = 0
    private var timerPaused = false

    private var edgeHandleView: View? = null
    private var edgeHandleParams: WindowManager.LayoutParams? = null
    private var handleOnRight = false

    private var sidebarView: View? = null
    private var sidebarParams: WindowManager.LayoutParams? = null

    private var pingCounter = 0
    private var toastHideRunnable: Runnable? = null

    private val updateRunnable = object : Runnable {
        override fun run() {
            if (!isRunning) return
            if (pingCounter % 4 == 0) {
                monitor.measurePingAsync()
            }
            if (prefs.timerHudEnabled && !timerPaused) {
                timerSeconds++
                updateTimerView()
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
        voiceEngine = VoiceChangerEngine(this)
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
                    syncTimerOverlay()
                    syncEdgeHandle()
                    refreshSidebarVisuals()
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
                    setupTimerOverlay()
                    setupEdgeHandle()
                    if (edgeHandleView == null) {
                        isRunning = false
                        stopSelf()
                        return START_NOT_STICKY
                    }
                    handler.post(updateRunnable)
                } else {
                    syncColorOverlay()
                    syncCrosshairOverlay()
                    syncHudOverlay()
                    syncTimerOverlay()
                    syncEdgeHandle()
                    refreshSidebarVisuals()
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
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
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
            .setContentText("স্লাইড করে HyperTurbo প্যানেল খুলুন")
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "বন্ধ করুন", stopIntent)
            .build()
    }

    // ==================== COLOR ENHANCE LAYERED OVERLAY ====================

    private fun setupColorOverlay() {
        val view = ColorEnhanceOverlayView(this)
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
        val active = prefs.colorEnabled && ColorPreset.fromId(prefs.colorPreset) != ColorPreset.OFF
        v.applyPrefs(prefs)
        v.visibility = if (active) View.VISIBLE else View.GONE
    }

    // ==================== CROSSHAIR OVERLAY ====================

    private fun setupCrosshairOverlay() {
        val view = CrosshairView(this).apply { applyPrefs(prefs) }
        val sizePx = dp(96)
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

    // ==================== FPS HUD ====================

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
            x = dp(18)
            y = dp(48)
        }
        makeDraggable(view, params) { toggleSidebar() }
        safeAddView(view, params)
        hudView = view
        hudParams = params
        syncHudOverlay()
    }

    private fun syncHudOverlay() {
        val v = hudView ?: return
        v.visibility = if (prefs.fpsHudEnabled) View.VISIBLE else View.GONE
        v.findViewById<View>(R.id.tvHudTemp).visibility = if (prefs.showTempInHud) View.VISIBLE else View.GONE
        v.findViewById<View>(R.id.tvHudSep1).visibility = if (prefs.showTempInHud) View.VISIBLE else View.GONE
        v.findViewById<View>(R.id.tvHudRam).visibility = if (prefs.showRamInHud) View.VISIBLE else View.GONE
        v.findViewById<View>(R.id.tvHudSep2).visibility = if (prefs.showRamInHud) View.VISIBLE else View.GONE
        v.findViewById<View>(R.id.tvHudPing).visibility = if (prefs.showPingInHud) View.VISIBLE else View.GONE
        v.findViewById<View>(R.id.tvHudSep3).visibility = if (prefs.showPingInHud) View.VISIBLE else View.GONE
    }

    // ==================== MATCH TIMER PILL ====================

    private fun setupTimerOverlay() {
        val view = LayoutInflater.from(this).inflate(R.layout.overlay_timer, null)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(24)
            y = dp(48)
        }
        // Tap pauses/resumes; long-press resets to 00:00
        makeDraggable(view, params) {
            timerPaused = !timerPaused
            updateTimerView()
        }
        view.setOnLongClickListener {
            timerSeconds = 0
            timerPaused = false
            updateTimerView()
            true
        }
        safeAddView(view, params)
        timerView = view
        timerParams = params
        syncTimerOverlay()
    }

    private fun syncTimerOverlay() {
        val v = timerView ?: return
        v.visibility = if (prefs.timerHudEnabled) View.VISIBLE else View.GONE
        updateTimerView()
    }

    private fun updateTimerView() {
        val tv = timerView?.findViewById<TextView>(R.id.tvTimerValue) ?: return
        val m = timerSeconds / 60
        val s = timerSeconds % 60
        tv.text = String.format("%02d:%02d%s", m, s, if (timerPaused) " ❚❚" else "")
    }

    // ==================== SWIPE-TO-OPEN EDGE HANDLE ====================

    private fun setupEdgeHandle() {
        handleOnRight = prefs.overlayOnRight
        val handle = View(this).apply {
            background = getDrawable(R.drawable.bg_gt_handle)
            alpha = prefs.handleAlphaPercent / 100f
        }
        val params = WindowManager.LayoutParams(
            dp(prefs.handleWidthDp),
            dp(86),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or if (handleOnRight) Gravity.END else Gravity.START
            x = dp(2)
            y = (resources.displayMetrics.heightPixels * 0.28f).toInt()
        }

        var initY = 0
        var startRawX = 0f
        var startRawY = 0f
        var openedBySwipe = false
        var dragging = false

        handle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initY = params.y
                    startRawX = event.rawX
                    startRawY = event.rawY
                    openedBySwipe = false
                    dragging = false
                    handle.alpha = 0.96f
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - startRawX
                    val dy = event.rawY - startRawY
                    val swipedInward = (!handleOnRight && dx > dp(26)) || (handleOnRight && dx < -dp(26))
                    if (swipedInward && !openedBySwipe && abs(dy) < dp(60)) {
                        openedBySwipe = true
                        openSidebar()
                        return@setOnTouchListener true
                    }
                    if (abs(dy) > dp(12)) {
                        dragging = true
                        params.y = (initY + dy.toInt()).coerceIn(dp(24), resources.displayMetrics.heightPixels - dp(120))
                        safeUpdateLayout(handle, params)
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handle.alpha = prefs.handleAlphaPercent / 100f
                    if (!openedBySwipe && !dragging) {
                        toggleSidebar()
                    }
                    true
                }

                else -> false
            }
        }

        if (safeAddView(handle, params)) {
            edgeHandleView = handle
            edgeHandleParams = params
        }
    }

    private fun applyPanelGlassAlpha(view: View) {
        val bg = view.background?.mutate()
        if (bg is android.graphics.drawable.LayerDrawable) {
            val fill = bg.findDrawableByLayerId(R.id.gt_panel_fill)
            if (fill is android.graphics.drawable.GradientDrawable) {
                val a = (prefs.overlayPanelAlpha * 255 / 100).coerceIn(112, 240)
                fill.setColor(Color.argb(a, 14, 18, 32))
            }
        }
    }

    private fun syncEdgeHandle() {
        handleOnRight = prefs.overlayOnRight
        val h = edgeHandleView ?: return
        val p = edgeHandleParams ?: return
        p.width = dp(prefs.handleWidthDp)
        p.gravity = Gravity.TOP or if (handleOnRight) Gravity.END else Gravity.START
        h.alpha = prefs.handleAlphaPercent / 100f
        safeUpdateLayout(h, p)

        sidebarView?.let { sv ->
            val sp = sidebarParams ?: return@let
            sp.gravity = Gravity.CENTER_VERTICAL or if (handleOnRight) Gravity.END else Gravity.START
            applyPanelGlassAlpha(sv)
            safeUpdateLayout(sv, sp)
        }
    }

    // ==================== GAME TURBO PANEL + SUB-PANELS ====================

    private fun toggleSidebar() {
        if (sidebarView != null) closeSidebar() else openSidebar()
    }

    private fun openSidebar() {
        if (sidebarView != null) return
        handleOnRight = prefs.overlayOnRight
        val view = LayoutInflater.from(this).inflate(R.layout.overlay_sidebar, null)
        applyPanelGlassAlpha(view)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER_VERTICAL or if (handleOnRight) Gravity.END else Gravity.START
            x = dp(16)
            y = 0
        }

        bindMainGridActions(view)
        bindVoiceSubPanel(view)
        bindColorSubPanel(view)

        view.translationX = (if (handleOnRight) dp(220) else -dp(220)).toFloat()
        view.scaleX = 0.94f
        view.scaleY = 0.94f
        view.alpha = 0.0f
        if (!safeAddView(view, params)) return
        sidebarView = view
        sidebarParams = params

        view.animate()
            .translationX(0f)
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(220L)
            .setInterpolator(DecelerateInterpolator(1.6f))
            .start()

        refreshSidebarVisuals()
        updateTelemetryViews()
    }

    private fun closeSidebar() {
        val view = sidebarView ?: return
        sidebarView = null
        sidebarParams = null
        view.animate()
            .translationX((if (handleOnRight) dp(220) else -dp(220)).toFloat())
            .scaleX(0.94f)
            .scaleY(0.94f)
            .alpha(0f)
            .setDuration(160L)
            .withEndAction { safeRemoveView(view) }
            .start()
    }

    private fun showSubPanel(root: View, panel: String) {
        val main = root.findViewById<View>(R.id.panelMain)
        val voice = root.findViewById<View>(R.id.panelVoice)
        val color = root.findViewById<View>(R.id.panelColor)
        val target = when (panel) {
            "voice" -> { renderOverlayVoiceGrid(root); voice }
            "color" -> { renderOverlayColorGrid(root); color }
            else -> main
        }
        for (p in listOf(main, voice, color)) {
            if (p === target) {
                p.alpha = 0f
                p.translationX = if (panel == "main") -dp(18).toFloat() else dp(18).toFloat()
                p.visibility = View.VISIBLE
                p.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .setDuration(180L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            } else {
                p.visibility = View.GONE
            }
        }
    }

    private fun bindMainGridActions(view: View) {
        view.findViewById<View>(R.id.btnGtClose).setOnClickListener { closeSidebar() }
        view.findViewById<View>(R.id.btnGtExitOverlay).setOnClickListener { stopSelf() }

        view.findViewById<View>(R.id.btnGtGames).setOnClickListener {
            closeSidebar()
            openMainAppTab("games")
        }

        view.findViewById<View>(R.id.btnGtPerf).setOnClickListener {
            prefs.performanceMode = (prefs.performanceMode + 1) % 3
            val label = when (prefs.performanceMode) {
                0 -> "Balanced"
                1 -> "Performance"
                else -> "Turbo Boost"
            }
            if (prefs.performanceMode == 2) performQuickBoost()
            else showGtToast("মোড: $label")
            refreshSidebarVisuals()
        }

        view.findViewById<View>(R.id.tileBoost).setOnClickListener { performQuickBoost() }

        view.findViewById<View>(R.id.tileVoice).setOnClickListener {
            showSubPanel(view, "voice")
        }

        view.findViewById<View>(R.id.tileTimer).setOnClickListener {
            prefs.timerHudEnabled = !prefs.timerHudEnabled
            if (prefs.timerHudEnabled && timerSeconds == 0) timerPaused = false
            syncTimerOverlay()
            refreshSidebarVisuals()
            showGtToast(if (prefs.timerHudEnabled) "ম্যাচ টাইমার চালু (ট্যাপ=পজ, হোল্ড=রিসেট)" else "টাইমার বন্ধ")
        }

        view.findViewById<View>(R.id.tileDnd).setOnClickListener {
            toggleDnd()
            refreshSidebarVisuals()
        }

        view.findViewById<View>(R.id.tileColor).setOnClickListener {
            showSubPanel(view, "color")
        }

        view.findViewById<View>(R.id.tileAim).setOnClickListener {
            prefs.crosshairEnabled = !prefs.crosshairEnabled
            syncCrosshairOverlay()
            refreshSidebarVisuals()
            showGtToast(if (prefs.crosshairEnabled) "Crosshair চালু" else "Crosshair বন্ধ")
        }
        view.findViewById<View>(R.id.tileAim).setOnLongClickListener {
            prefs.crosshairStyle = (prefs.crosshairStyle + 1) % CrosshairStyle.entries.size
            prefs.crosshairEnabled = true
            syncCrosshairOverlay()
            refreshSidebarVisuals()
            showGtToast("Aim Style: ${CrosshairStyle.fromId(prefs.crosshairStyle).label}")
            true
        }

        view.findViewById<View>(R.id.tileHud).setOnClickListener {
            prefs.fpsHudEnabled = !prefs.fpsHudEnabled
            syncHudOverlay()
            refreshSidebarVisuals()
        }

        view.findViewById<View>(R.id.tileSettings).setOnClickListener {
            closeSidebar()
            openMainAppTab("setup")
        }

        view.findViewById<View>(R.id.tilePing).setOnClickListener {
            monitor.measurePingAsync()
            showGtToast("পিং চেক করা হচ্ছে...")
            handler.postDelayed({ updateTelemetryViews() }, 800L)
        }

        view.findViewById<View>(R.id.tileWifi).setOnClickListener {
            closeSidebar()
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startActivity(Intent(Settings.Panel.ACTION_WIFI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } else {
                    startActivity(Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            } catch (_: Exception) {
            }
        }

        val stripBright = view.findViewById<View>(R.id.stripBrightness)
        val stripSound = view.findViewById<View>(R.id.stripSoundFx)

        view.findViewById<View>(R.id.tileBrightness).setOnClickListener {
            val show = stripBright.visibility != View.VISIBLE
            stripBright.visibility = if (show) View.VISIBLE else View.GONE
            if (show) stripSound.visibility = View.GONE
            refreshSidebarVisuals()
        }

        view.findViewById<View>(R.id.tileSound).setOnClickListener {
            val show = stripSound.visibility != View.VISIBLE
            stripSound.visibility = if (show) View.VISIBLE else View.GONE
            if (show) stripBright.visibility = View.GONE
            refreshSidebarVisuals()
        }

        // Brightness slider (uses real system brightness if WRITE_SETTINGS granted)
        val seekBright = view.findViewById<SeekBar>(R.id.seekGtBrightness)
        val lblBright = view.findViewById<TextView>(R.id.tvStripBrightLabel)
        val currentBright = try {
            Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        } catch (_: Exception) {
            160
        }
        seekBright.progress = (currentBright - 20).coerceIn(0, 235)
        seekBright.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val level = progress + 20
                if (Settings.System.canWrite(this@OverlayService)) {
                    try {
                        Settings.System.putInt(
                            contentResolver,
                            Settings.System.SCREEN_BRIGHTNESS_MODE,
                            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                        )
                        Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, level)
                        lblBright.text = "Screen Brightness: ${(level * 100 / 255)}%"
                    } catch (_: Exception) {
                    }
                } else {
                    lblBright.text = "Setup ট্যাবে Write Settings Allow করুন"
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        // Media volume slider
        val seekVol = view.findViewById<SeekBar>(R.id.seekGtVolume)
        seekVol.max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        seekVol.progress = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        seekVol.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        // Soundboard FX strip
        view.findViewById<View>(R.id.sbFxPing).setOnClickListener { SoundboardPlayer.play(SoundFx.PING) }
        view.findViewById<View>(R.id.sbFxLaser).setOnClickListener { SoundboardPlayer.play(SoundFx.LASER) }
        view.findViewById<View>(R.id.sbFxHorn).setOnClickListener { SoundboardPlayer.play(SoundFx.HORN) }
        view.findViewById<View>(R.id.sbFxSiren).setOnClickListener { SoundboardPlayer.play(SoundFx.SIREN) }
        view.findViewById<View>(R.id.sbFxBoom).setOnClickListener { SoundboardPlayer.play(SoundFx.BOOM) }
    }

    // ==================== IN-GAME VOICE CHANGER SUB-PANEL ====================

    private fun bindVoiceSubPanel(view: View) {
        view.findViewById<View>(R.id.btnVoiceBack).setOnClickListener { showSubPanel(view, "main") }
        view.findViewById<View>(R.id.btnVoiceOpenFull).setOnClickListener {
            closeSidebar()
            openMainAppTab("voice")
        }

        val btnRec = view.findViewById<TextView>(R.id.btnOvVoiceRec)
        val btnPlay = view.findViewById<TextView>(R.id.btnOvVoicePlay)
        val btnLive = view.findViewById<TextView>(R.id.btnOvVoiceLive)
        val status = view.findViewById<TextView>(R.id.tvOvVoiceStatus)
        val meter = view.findViewById<ProgressBar>(R.id.ovVoiceLevel)

        btnRec.setOnClickListener {
            if (!hasMicPermission()) {
                status.text = "আগে Setup ট্যাবে Microphone পারমিশন দিন"
                return@setOnClickListener
            }
            if (voiceEngine.isRecording) {
                voiceEngine.stopRecording()
                btnRec.text = "● Rec"
            } else {
                btnLive.text = "🎧 Live"
                btnPlay.text = "▶ Play"
                btnRec.text = "■ Stop"
                status.text = "কথা বলুন..."
                voiceEngine.startRecording(
                    onLevel = { lvl -> handler.post { meter.progress = lvl } },
                    onFinished = { sec ->
                        handler.post {
                            btnRec.text = "● Rec"
                            status.text = String.format("রেকর্ড %.1fs — যেকোনো ভয়েস চেপে Play দিন!", sec)
                        }
                    },
                    onError = { err ->
                        handler.post {
                            btnRec.text = "● Rec"
                            status.text = err
                        }
                    }
                )
            }
        }

        btnPlay.setOnClickListener {
            if (voiceEngine.isPlaying) {
                voiceEngine.stopPlayback()
                btnPlay.text = "▶ Play"
                return@setOnClickListener
            }
            if (!voiceEngine.hasRecording()) {
                status.text = "আগে Rec চেপে কিছু বলুন"
                return@setOnClickListener
            }
            btnPlay.text = "■ Stop"
            status.text = "প্লে হচ্ছে: ${VoicePreset.fromId(prefs.voicePreset).label}"
            voiceEngine.playTransformedLive(
                presetProvider = { VoicePreset.fromId(prefs.voicePreset) },
                pitchFineProvider = { prefs.voicePitchFine },
                echoFineProvider = { prefs.voiceEchoFine },
                noiseGateProvider = { prefs.noiseGateEnabled },
                onLevel = { lvl -> handler.post { meter.progress = lvl } },
                onDone = {
                    handler.post {
                        btnPlay.text = "▶ Play"
                        status.text = "অন্য ভয়েস ট্রাই করুন!"
                    }
                }
            )
        }

        btnLive.setOnClickListener {
            if (!hasMicPermission()) {
                status.text = "আগে Setup ট্যাবে Microphone পারমিশন দিন"
                return@setOnClickListener
            }
            if (voiceEngine.isMonitoring) {
                voiceEngine.stopLiveMonitor()
                btnLive.text = "🎧 Live"
                status.text = "লাইভ মনিটর বন্ধ"
            } else {
                btnRec.text = "● Rec"
                btnPlay.text = "▶ Play"
                btnLive.text = "■ Stop"
                status.text = "হেডফোন লাগিয়ে কথা বলুন (লাইভ বদলাবে!)"
                voiceEngine.startLiveMonitor(
                    presetProvider = { VoicePreset.fromId(prefs.voicePreset) },
                    pitchFineProvider = { prefs.voicePitchFine },
                    echoFineProvider = { prefs.voiceEchoFine },
                    noiseGateProvider = { prefs.noiseGateEnabled },
                    onLevel = { lvl -> handler.post { meter.progress = lvl } },
                    onError = { err ->
                        handler.post {
                            btnLive.text = "🎧 Live"
                            status.text = err
                        }
                    }
                )
            }
        }
    }

    private fun renderOverlayVoiceGrid(root: View) {
        val grid = root.findViewById<LinearLayout>(R.id.ovVoiceGrid)
        grid.removeAllViews()
        val presets = VoicePreset.entries
        for (rowIdx in presets.indices step 2) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
            }
            for (col in 0..1) {
                val i = rowIdx + col
                if (i >= presets.size) {
                    row.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
                    continue
                }
                val p = presets[i]
                val accent = Color.parseColor(p.accentHex)
                val selected = prefs.voicePreset == p.id
                val chip = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(14).toFloat()
                        setColor(if (selected) Color.argb(68, Color.red(accent), Color.green(accent), Color.blue(accent)) else Color.argb(26, 255, 255, 255))
                        setStroke(dp(1), if (selected) accent else Color.argb(46, 255, 255, 255))
                    }
                    layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f).apply {
                        marginEnd = if (col == 0) dp(6) else 0
                    }
                    addView(TextView(context).apply {
                        text = p.tag
                        textSize = 9.5f
                        setTypeface(null, android.graphics.Typeface.BOLD)
                        setTextColor(accent)
                    })
                    addView(TextView(context).apply {
                        text = p.label
                        textSize = 11.5f
                        maxLines = 1
                        setTypeface(null, android.graphics.Typeface.BOLD)
                        setTextColor(Color.WHITE)
                    })
                    setOnClickListener {
                        prefs.voicePreset = p.id
                        root.findViewById<TextView>(R.id.tvOvVoiceStatus).text =
                            "${p.label} — ${p.subtitle}"
                        renderOverlayVoiceGrid(root)
                    }
                }
                row.addView(chip)
            }
            grid.addView(row)
        }
    }

    // ==================== IN-GAME COLOR ENHANCE SUB-PANEL ====================

    private fun bindColorSubPanel(view: View) {
        view.findViewById<View>(R.id.btnColorBack).setOnClickListener { showSubPanel(view, "main") }

        val btnToggle = view.findViewById<TextView>(R.id.btnColorToggle)
        val seekTint = view.findViewById<SeekBar>(R.id.seekOvColorTint)
        val tvTint = view.findViewById<TextView>(R.id.tvOvColorTint)
        val seekLift = view.findViewById<SeekBar>(R.id.seekOvShadowLift)
        val tvLift = view.findViewById<TextView>(R.id.tvOvShadowLift)
        val btnVignette = view.findViewById<TextView>(R.id.btnOvVignette)

        btnToggle.setOnClickListener {
            prefs.colorEnabled = !prefs.colorEnabled
            if (prefs.colorEnabled && prefs.colorPreset == ColorPreset.OFF.id) {
                prefs.applyColorPresetDefaults(ColorPreset.CODM_PRO)
            }
            syncColorOverlay()
            renderOverlayColorGrid(view)
            refreshSidebarVisuals()
        }

        seekTint.progress = prefs.colorIntensity
        tvTint.text = "Color Intensity: ${prefs.colorIntensity}%"
        seekTint.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                if (progress > 0) {
                    prefs.colorEnabled = true
                    if (prefs.colorPreset == ColorPreset.OFF.id) {
                        prefs.colorPreset = ColorPreset.CODM_PRO.id
                        renderOverlayColorGrid(view)
                    }
                    btnToggle.text = "ON"
                    btnToggle.setTextColor(Color.parseColor("#FFD52E"))
                }
                prefs.colorIntensity = progress
                tvTint.text = "Color Intensity: $progress%"
                syncColorOverlay()
                refreshSidebarVisuals()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        seekLift.progress = prefs.shadowLift
        tvLift.text = "Shadow Lift (অন্ধকার স্পষ্ট): ${prefs.shadowLift}%"
        seekLift.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                if (progress > 0) {
                    prefs.colorEnabled = true
                    if (prefs.colorPreset == ColorPreset.OFF.id) {
                        prefs.colorPreset = ColorPreset.SHADOW_LIFT.id
                        renderOverlayColorGrid(view)
                    }
                    btnToggle.text = "ON"
                    btnToggle.setTextColor(Color.parseColor("#FFD52E"))
                }
                prefs.shadowLift = progress
                tvLift.text = "Shadow Lift (অন্ধকার স্পষ্ট): $progress%"
                syncColorOverlay()
                refreshSidebarVisuals()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        btnVignette.setOnClickListener {
            prefs.vignetteEnabled = !prefs.vignetteEnabled
            btnVignette.text = if (prefs.vignetteEnabled) "Vignette: ON" else "Vignette: OFF"
            syncColorOverlay()
        }

        view.findViewById<View>(R.id.btnOvDisplaySettings).setOnClickListener {
            closeSidebar()
            try {
                startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {
            }
        }
    }

    private fun renderOverlayColorGrid(root: View) {
        val grid = root.findViewById<LinearLayout>(R.id.ovColorGrid)
        grid.removeAllViews()
        val presets = ColorPreset.entries.filter { it != ColorPreset.CUSTOM }
        for (rowIdx in presets.indices step 3) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(5) }
            }
            for (col in 0..2) {
                val i = rowIdx + col
                if (i >= presets.size) {
                    row.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
                    continue
                }
                val p = presets[i]
                val selected = (prefs.colorEnabled && prefs.colorPreset == p.id) ||
                    (!prefs.colorEnabled && p == ColorPreset.OFF)
                val chip = TextView(this).apply {
                    text = p.shortLabel
                    gravity = Gravity.CENTER
                    textSize = 10.5f
                    setTypeface(null, if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                    setTextColor(if (selected) Color.parseColor("#FFD52E") else Color.WHITE)
                    background = getDrawable(if (selected) R.drawable.bg_gt_chip_active else R.drawable.bg_gt_chip)
                    layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                        marginEnd = if (col < 2) dp(5) else 0
                    }
                    setOnClickListener {
                        prefs.applyColorPresetDefaults(p)
                        root.findViewById<SeekBar>(R.id.seekOvColorTint).progress = prefs.colorIntensity
                        root.findViewById<TextView>(R.id.tvOvColorTint).text = "Color Intensity: ${prefs.colorIntensity}%"
                        root.findViewById<SeekBar>(R.id.seekOvShadowLift).progress = prefs.shadowLift
                        root.findViewById<TextView>(R.id.tvOvShadowLift).text = "Shadow Lift (অন্ধকার স্পষ্ট): ${prefs.shadowLift}%"
                        root.findViewById<TextView>(R.id.btnOvVignette).text =
                            if (prefs.vignetteEnabled) "Vignette: ON" else "Vignette: OFF"
                        syncColorOverlay()
                        renderOverlayColorGrid(root)
                        refreshSidebarVisuals()
                    }
                }
                row.addView(chip)
            }
            grid.addView(row)
        }
        root.findViewById<TextView>(R.id.btnColorToggle).apply {
            text = if (prefs.colorEnabled) "ON" else "OFF"
            setTextColor(if (prefs.colorEnabled) Color.parseColor("#FFD52E") else Color.WHITE)
        }
        root.findViewById<TextView>(R.id.btnOvVignette).text =
            if (prefs.vignetteEnabled) "Vignette: ON" else "Vignette: OFF"
    }

    // ==================== VISUAL STATE & TELEMETRY ====================

    private fun refreshSidebarVisuals() {
        val v = sidebarView ?: return
        val perfLabel = when (prefs.performanceMode) {
            0 -> "Balanced"
            1 -> "Performance"
            else -> "Turbo Boost"
        }
        v.findViewById<TextView>(R.id.tvGtPerfLabel).text = perfLabel

        val nm = getSystemService(NotificationManager::class.java)
        val dndActive = nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        val colorOn = prefs.colorEnabled && ColorPreset.fromId(prefs.colorPreset) != ColorPreset.OFF

        setCircleActive(v, R.id.circleDnd, dndActive)
        setCircleActive(v, R.id.circleTimer, prefs.timerHudEnabled)
        setCircleActive(v, R.id.circleColor, colorOn)
        setCircleActive(v, R.id.circleAim, prefs.crosshairEnabled)
        setCircleActive(v, R.id.circleHud, prefs.fpsHudEnabled)
        setCircleActive(v, R.id.circleVoice, voiceEngine.isMonitoring || voiceEngine.isPlaying || voiceEngine.isRecording)
    }

    private fun setCircleActive(root: View, id: Int, active: Boolean) {
        root.findViewById<View>(id)?.background =
            getDrawable(if (active) R.drawable.bg_gt_circle_active else R.drawable.bg_gt_circle)
    }

    private fun toggleDnd() {
        val nm = getSystemService(NotificationManager::class.java)
        if (!nm.isNotificationPolicyAccessGranted) {
            showGtToast("আগে Settings > DND পারমিশন দিন")
            return
        }
        val active = nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        nm.setInterruptionFilter(
            if (active) NotificationManager.INTERRUPTION_FILTER_ALL
            else NotificationManager.INTERRUPTION_FILTER_PRIORITY
        )
        showGtToast(if (active) "DND বন্ধ" else "DND চালু — কল/নোটিফিকেশন মিউট")
    }

    private fun performQuickBoost() {
        showGtToast("RAM অপ্টিমাইজ হচ্ছে...")
        Thread {
            val res = monitor.boostMemory()
            handler.post {
                showGtToast(
                    if (res.freedMb > 0) "বুস্ট সফল! +${res.freedMb} MB ফ্রি হয়েছে"
                    else "RAM ইতিমধ্যেই ক্লিন (${res.killedPackages} অ্যাপ স্ক্যান)"
                )
                updateTelemetryViews()
            }
        }.start()
    }

    private fun showGtToast(msg: String) {
        val tv = sidebarView?.findViewById<TextView>(R.id.tvGtToast) ?: return
        toastHideRunnable?.let { handler.removeCallbacks(it) }
        tv.text = msg
        tv.alpha = 0f
        tv.visibility = View.VISIBLE
        tv.animate().alpha(1f).setDuration(140L).start()
        val r = Runnable {
            tv.animate().alpha(0f).setDuration(180L).withEndAction {
                tv.visibility = View.GONE
            }.start()
        }
        toastHideRunnable = r
        handler.postDelayed(r, 2600L)
    }

    private fun updateTelemetryViews() {
        monitor.readSnapshotAsync { snap ->
            if (!isRunning) return@readSnapshotAsync
            val pingText = if (snap.pingMs > 0) "${snap.pingMs} ms" else "-- ms"
            val pingColor = when {
                snap.pingMs in 1..60 -> getColor(R.color.neon_green)
                snap.pingMs in 61..120 -> getColor(R.color.neon_amber)
                snap.pingMs > 120 -> getColor(R.color.neon_red)
                else -> Color.WHITE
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
                s.findViewById<TextView>(R.id.tvGtTelemetryTop).text =
                    String.format("%d FPS • %.0f°C ▸", snap.fps, snap.batteryTempC)
                s.findViewById<TextView>(R.id.tvTilePingVal).apply {
                    text = if (snap.pingMs > 0) "${snap.pingMs}" else "--"
                    setTextColor(pingColor)
                }
                s.findViewById<TextView>(R.id.tvGtFooterStats).text =
                    String.format("Free RAM: %.1f GB • Batt %d%%", snap.ramFreeMb / 1024f, snap.batteryPercent)
            }
        }
    }

    private fun openMainAppTab(tab: String) {
        val i = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra("open_tab", tab)
        }
        startActivity(i)
    }

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun makeDraggable(
        view: View,
        params: WindowManager.LayoutParams,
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
                    val maxW = (resources.displayMetrics.widthPixels - view.width).coerceAtLeast(100)
                    val maxH = (resources.displayMetrics.heightPixels - view.height).coerceAtLeast(100)
                    val nextX = initX + if ((params.gravity and Gravity.END) == Gravity.END) -dx else dx
                    params.x = nextX.coerceIn(0, maxW)
                    params.y = (initY + dy).coerceIn(0, maxH)
                    safeUpdateLayout(view, params)
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (!moved) onTap()
                    true
                }

                else -> false
            }
        }
    }

    private fun safeAddView(view: View, params: WindowManager.LayoutParams): Boolean {
        return try {
            windowManager.addView(view, params)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun safeUpdateLayout(view: View, params: WindowManager.LayoutParams) {
        try { if (view.isAttachedToWindow) windowManager.updateViewLayout(view, params) } catch (_: Exception) {}
    }

    private fun safeRemoveView(view: View) {
        try { if (view.isAttachedToWindow) windowManager.removeView(view) } catch (_: Exception) {}
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        isRunning = false
        handler.removeCallbacksAndMessages(null)
        voiceEngine.release()
        monitor.shutdown()
        sidebarView?.let { safeRemoveView(it) }
        edgeHandleView?.let { safeRemoveView(it) }
        hudView?.let { safeRemoveView(it) }
        timerView?.let { safeRemoveView(it) }
        crosshairOverlayView?.let { safeRemoveView(it) }
        colorOverlayView?.let { safeRemoveView(it) }
        super.onDestroy()
    }
}
