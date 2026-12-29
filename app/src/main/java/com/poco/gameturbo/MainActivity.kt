package com.poco.gameturbo

import android.Manifest
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.poco.gameturbo.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: GameTurboPrefs
    private lateinit var monitor: SystemMonitor
    private lateinit var voiceEngine: VoiceChangerEngine
    private lateinit var seedVc: SeedVcClient
    private val handler = Handler(Looper.getMainLooper())

    private var pingTick = 0
    private var lastBoostGamePackage: String? = null
    private var aiRefFile: java.io.File? = null

    private val pickRefAudioLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        binding.tvAiRefName.text = "কপি হচ্ছে..."
        Thread {
            val copied = seedVc.copyReferenceAudioToCache(uri)
            runOnUiThread {
                if (copied != null) {
                    aiRefFile = copied.first
                    binding.tvAiRefName.text = "✅ ${copied.second}"
                    binding.tvAiStatus.text = "রেফারেন্স ক্লিপ রেডি! এখন ওপরে Record করে Convert চাপুন।"
                } else {
                    binding.tvAiRefName.text = "অডিও ফাইল পড়া যায়নি (সর্বোচ্চ ১৫ MB)"
                }
            }
        }.start()
    }

    private val audioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        toast(if (granted) "মাইক্রোফোন পারমিশন পাওয়া গেছে!" else "ভয়েস চেঞ্জারের জন্য মাইক্রোফোন পারমিশন দরকার")
        refreshPermissionsChecklist()
    }

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        refreshPermissionsChecklist()
    }

    private val dashRunnable = object : Runnable {
        override fun run() {
            if (pingTick % 4 == 0) {
                monitor.measurePingAsync()
            }
            pingTick++
            updateDashboardTelemetry()
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.mainContentRoot) { v, insets ->
            val bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        prefs = GameTurboPrefs(this)
        monitor = SystemMonitor(this)
        voiceEngine = VoiceChangerEngine(this)
        seedVc = SeedVcClient(this)

        val deviceName = "${Build.MANUFACTURER.uppercase()} ${Build.MODEL}"
        binding.tvDeviceSubtitle.text = "$deviceName • LIQUID GLASS EDITION"

        setupBottomNav()
        setupGamesTab()
        setupCrosshairTab()
        setupColorTab()
        setupVoiceTab()
        setupSetupTab()

        handleOpenTabIntent(intent)
        UpdateChecker.checkForUpdates(this, manual = false)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleOpenTabIntent(intent)
    }

    private fun handleOpenTabIntent(intent: Intent?) {
        when (intent?.getStringExtra("open_tab")) {
            "games" -> binding.bottomNav.selectedItemId = R.id.nav_games
            "aim" -> binding.bottomNav.selectedItemId = R.id.nav_crosshair
            "color" -> binding.bottomNav.selectedItemId = R.id.nav_color
            "voice" -> binding.bottomNav.selectedItemId = R.id.nav_voice
            "setup" -> binding.bottomNav.selectedItemId = R.id.nav_setup
        }
    }

    override fun onResume() {
        super.onResume()
        monitor.startFpsTracking()
        handler.post(dashRunnable)
        syncMasterSwitchState()
        refreshQuickChips()
        refreshPermissionsChecklist()
        loadGamesList()
        UpdateChecker.resumePendingInstallIfReady(this)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(dashRunnable)
        monitor.stopFpsTracking()
    }

    override fun onDestroy() {
        voiceEngine.release()
        seedVc.release()
        super.onDestroy()
    }

    private fun setupBottomNav() {
        binding.bottomNav.setOnItemSelectedListener { item ->
            val target: View = when (item.itemId) {
                R.id.nav_crosshair -> binding.tabCrosshair
                R.id.nav_color -> binding.tabColor
                R.id.nav_voice -> binding.tabVoice
                R.id.nav_setup -> binding.tabSetup
                else -> binding.tabGames
            }
            val tabs = listOf(
                binding.tabGames,
                binding.tabCrosshair,
                binding.tabColor,
                binding.tabVoice,
                binding.tabSetup
            )
            for (t in tabs) {
                if (t === target) {
                    if (t.visibility != View.VISIBLE) {
                        t.alpha = 0f
                        t.translationY = dp(10).toFloat()
                        t.visibility = View.VISIBLE
                        t.animate().alpha(1f).translationY(0f).setDuration(190L).start()
                    }
                } else {
                    t.visibility = View.GONE
                }
            }
            if (item.itemId == R.id.nav_setup) {
                refreshPermissionsChecklist()
            }
            true
        }
    }

    // ==================== TAB 1: GAMES ====================

    private fun setupGamesTab() {
        binding.switchOverlayMaster.setOnCheckedChangeListener { buttonView, isChecked ->
            if (!buttonView.isPressed) return@setOnCheckedChangeListener
            if (isChecked) {
                if (!ensureOverlayPermission()) {
                    buttonView.isChecked = false
                    return@setOnCheckedChangeListener
                }
                ensureNotificationPermission()
                startOverlayService()
            } else {
                stopOverlayService()
            }
            handler.postDelayed({ syncMasterSwitchState() }, 250L)
        }

        binding.btnBoostNow.setOnClickListener {
            runBoost(null)
        }

        binding.chipQuickAim.setOnClickListener {
            prefs.crosshairEnabled = !prefs.crosshairEnabled
            binding.switchCrosshair.isChecked = prefs.crosshairEnabled
            refreshQuickChips()
            pushOverlayRefresh()
        }

        binding.chipQuickColor.setOnClickListener {
            prefs.colorEnabled = !prefs.colorEnabled
            if (prefs.colorEnabled && prefs.colorPreset == ColorPreset.OFF.id) {
                prefs.colorPreset = ColorPreset.VIVID.id
                prefs.colorIntensity = ColorPreset.VIVID.defaultIntensity
            }
            binding.switchColorFilter.isChecked = prefs.colorEnabled
            updateColorPreview()
            refreshQuickChips()
            pushOverlayRefresh()
        }

        binding.chipQuickHud.setOnClickListener {
            prefs.fpsHudEnabled = !prefs.fpsHudEnabled
            binding.switchHudEnabled.isChecked = prefs.fpsHudEnabled
            refreshQuickChips()
            pushOverlayRefresh()
        }

        binding.btnAddApp.setOnClickListener {
            showAddGameDialog()
        }

        setupAiAssistantCard()
    }

    private fun setupAiAssistantCard() {
        val prompts = listOf(
            "CODM Night" to "CODM dark map enemy spot + red dot",
            "Battery Save" to "Phone gorom ho6e battery save",
            "Gold Glass" to "Gold theme + more glass",
            "Right Edge" to "Overlay right side",
            "Boost FPS" to "Boost RAM and FPS lag fix",
            "Madara Voice" to "Madara voice clear no echo",
            "Goku Voice" to "Goku voice clear no echo"
        )
        val row = binding.aiQuickChipsRow
        row.removeAllViews()
        for ((chipLabel, cmd) in prompts) {
            val tv = TextView(this).apply {
                text = chipLabel
                textSize = 11f
                setTextColor(Color.WHITE)
                setTypeface(null, android.graphics.Typeface.BOLD)
                background = getDrawable(R.drawable.bg_tile)
                setPadding(dp(12), dp(7), dp(12), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
                setOnClickListener {
                    binding.etAiCommand.setText(cmd)
                    runAiQuery(cmd)
                }
            }
            row.addView(tv)
        }

        binding.btnRunAiCmd.setOnClickListener {
            runAiQuery(binding.etAiCommand.text.toString())
        }
    }

    private fun runAiQuery(query: String) {
        binding.btnRunAiCmd.isEnabled = false
        binding.btnRunAiCmd.text = "..."
        HyperAiAssistant.executeCommand(query, prefs) { res ->
            runOnUiThread {
                binding.btnRunAiCmd.isEnabled = true
                binding.btnRunAiCmd.text = "Ask AI"

                val summary = if (res.appliedChanges.isNotEmpty()) {
                    res.reply + "\n• " + res.appliedChanges.joinToString("\n• ")
                } else {
                    res.reply
                }
                binding.tvAiAssistantReply.text = summary
                binding.tvAiAssistantReply.visibility = View.VISIBLE

                // Sync all UI controls live
                applyAppTheme()
                binding.switchCrosshair.isChecked = prefs.crosshairEnabled
                binding.crosshairPreview.applyPrefs(prefs)
                renderCrosshairStyles()
                renderCrosshairColors()
                binding.switchColorFilter.isChecked = prefs.colorEnabled
                binding.seekColorIntensity.progress = prefs.colorIntensity
                binding.seekShadowLift.progress = prefs.shadowLift
                binding.switchColorVignette.isChecked = prefs.vignetteEnabled
                updateColorPreview()
                renderColorPresets()
                renderVoicePresets()
                binding.switchHudEnabled.isChecked = prefs.fpsHudEnabled
                binding.switchOverlayRight.isChecked = prefs.overlayOnRight
                binding.seekOverlayAlpha.progress = (prefs.overlayPanelAlpha - 45).coerceIn(0, 47)
                binding.seekGlassGlow.progress = (prefs.glassGlowPercent - 15).coerceIn(0, 85)
                refreshQuickChips()
                pushOverlayRefresh()

                if (res.toggleDnd != null) {
                    val nm = getSystemService(NotificationManager::class.java)
                    if (nm.isNotificationPolicyAccessGranted) {
                        nm.setInterruptionFilter(
                            if (res.toggleDnd) NotificationManager.INTERRUPTION_FILTER_PRIORITY
                            else NotificationManager.INTERRUPTION_FILTER_ALL
                        )
                    }
                }
                if (res.triggerBoost) {
                    runBoost(null)
                }
                when (res.openTab) {
                    "voice" -> binding.bottomNav.selectedItemId = R.id.nav_voice
                    "color" -> binding.bottomNav.selectedItemId = R.id.nav_color
                    "aim" -> binding.bottomNav.selectedItemId = R.id.nav_crosshair
                    "setup" -> binding.bottomNav.selectedItemId = R.id.nav_setup
                }
            }
        }
    }

    private fun runBoost(gamePkg: String?, onDone: (() -> Unit)? = null) {
        binding.btnBoostNow.isEnabled = false
        binding.btnBoostNow.text = "OPTIMIZING..."
        Thread {
            val res = monitor.boostMemory(excludePackage = gamePkg ?: packageName)
            runOnUiThread {
                binding.btnBoostNow.isEnabled = true
                binding.btnBoostNow.text = "🚀 TURBO BOOST NOW"
                binding.tvBoostFeedback.visibility = View.VISIBLE
                binding.tvBoostFeedback.text = if (res.freedMb > 0) {
                    "✅ বুস্ট সম্পন্ন! +${res.freedMb} MB RAM ফ্রি হয়েছে (${res.killedPackages} অ্যাপ ক্লিন)"
                } else {
                    "✅ সিস্টেম ক্লিন আছে! (${res.killedPackages} ব্যাকগ্রাউন্ড অ্যাপ অপ্টিমাইজড)"
                }
                updateDashboardTelemetry()
                onDone?.invoke()
            }
        }.start()
    }

    private fun updateDashboardTelemetry() {
        val s = monitor.readSnapshot()
        binding.tvDashHz.text = "${s.displayHz} Hz"
        binding.tvDashTemp.text = String.format("%.1f°C", s.batteryTempC)
        binding.tvDashTemp.setTextColor(
            when {
                s.batteryTempC < 38f -> getColor(R.color.neon_green)
                s.batteryTempC < 42f -> getColor(R.color.neon_amber)
                else -> getColor(R.color.neon_red)
            }
        )
        binding.tvDashRam.text = "${s.ramPercent}%"
        binding.tvDashRamDetail.text =
            "Free RAM: ${s.ramFreeMb} MB / Total: ${s.ramTotalMb} MB • Battery: ${s.batteryPercent}%" +
                if (s.cpuFreqMhz > 0) " • CPU: ${s.cpuFreqMhz} MHz" else ""
        binding.tvDashPing.text = if (s.pingMs > 0) "${s.pingMs} ms" else "-- ms"
        syncMasterSwitchState()
    }

    private fun syncMasterSwitchState() {
        val running = OverlayService.isRunning
        if (binding.switchOverlayMaster.isChecked != running) {
            binding.switchOverlayMaster.isChecked = running
        }
        binding.tvOverlayBadge.text = if (running) "● LIVE" else "● IDLE"
        binding.tvOverlayBadge.setTextColor(
            getColor(if (running) R.color.neon_green else R.color.text_secondary)
        )
    }

    private fun refreshQuickChips() {
        binding.chipQuickAim.apply {
            text = if (prefs.crosshairEnabled) "Aim\nON" else "Aim\nOFF"
            background = getDrawable(if (prefs.crosshairEnabled) R.drawable.bg_tile_selected else R.drawable.bg_tile)
            setTextColor(getColor(if (prefs.crosshairEnabled) R.color.neon_cyan else R.color.text_secondary))
        }
        val preset = ColorPreset.fromId(prefs.colorPreset)
        binding.chipQuickColor.apply {
            text = if (prefs.colorEnabled && preset != ColorPreset.OFF) {
                "Color\n${preset.label.substringBefore(" ")}"
            } else {
                "Color\nOFF"
            }
            background = getDrawable(
                if (prefs.colorEnabled && preset != ColorPreset.OFF) R.drawable.bg_tile_selected else R.drawable.bg_tile
            )
            setTextColor(
                getColor(
                    if (prefs.colorEnabled && preset != ColorPreset.OFF) R.color.neon_amber else R.color.text_secondary
                )
            )
        }
        binding.chipQuickHud.apply {
            text = if (prefs.fpsHudEnabled) "FPS HUD\nON" else "FPS HUD\nOFF"
            background = getDrawable(if (prefs.fpsHudEnabled) R.drawable.bg_tile_selected else R.drawable.bg_tile)
            setTextColor(getColor(if (prefs.fpsHudEnabled) R.color.neon_green else R.color.text_secondary))
        }
    }

    private fun loadGamesList() {
        val container = binding.gamesListContainer
        container.removeAllViews()

        val pm = packageManager
        val pinned = prefs.pinnedPackages
        val installed = try {
            pm.getInstalledApplications(0)
        } catch (_: Exception) {
            emptyList()
        }

        val gameKeywords = listOf(
            "pubg", "bgmi", "freefire", "dts.freefire", "codm", "callofduty", "activision",
            "mihoyo", "genshin", "mobilelegends", "moonton", "supercell", "clash", "brawl",
            "minecraft", "mojang", "roblox", "efootball", "konami", "asphalt", "gameloft",
            "standoff", "axlebolt", "ea.gp", "fifa", "fc.mobile", "valorant", "riot",
            "subway", "kiloo", "garena", "tencent.ig", "krafton", "shadowfight", "nekki"
        )

        val games = installed.filter { app ->
            if (app.packageName == packageName) return@filter false
            if (pm.getLaunchIntentForPackage(app.packageName) == null) return@filter false
            val isPinned = pinned.contains(app.packageName)
            val isCatGame = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                app.category == ApplicationInfo.CATEGORY_GAME
            val matchesName = gameKeywords.any { app.packageName.lowercase().contains(it) }
            isPinned || isCatGame || matchesName
        }.sortedBy { pm.getApplicationLabel(it).toString().lowercase() }

        if (games.isEmpty()) {
            binding.tvNoGames.visibility = View.VISIBLE
            return
        }
        binding.tvNoGames.visibility = View.GONE

        val inflater = LayoutInflater.from(this)
        for (app in games) {
            val row = inflater.inflate(R.layout.item_game, container, false)
            val label = pm.getApplicationLabel(app).toString()
            row.findViewById<ImageView>(R.id.ivGameIcon).setImageDrawable(pm.getApplicationIcon(app))
            row.findViewById<TextView>(R.id.tvGameName).text = label
            row.findViewById<TextView>(R.id.tvGamePkg).text = app.packageName
            row.findViewById<TextView>(R.id.btnPlayGame).setOnClickListener {
                launchGameWithTurbo(app.packageName, label)
            }
            row.setOnLongClickListener {
                if (pinned.contains(app.packageName)) {
                    AlertDialog.Builder(this)
                        .setTitle(label)
                        .setMessage("এই অ্যাপটি গেম লিস্ট থেকে সরাতে চান?")
                        .setPositiveButton("Remove") { _, _ ->
                            prefs.pinnedPackages = prefs.pinnedPackages - app.packageName
                            loadGamesList()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
                true
            }
            container.addView(row)
        }
    }

    private fun launchGameWithTurbo(pkg: String, label: String) {
        lastBoostGamePackage = pkg
        if (prefs.autoDndOnLaunch) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.isNotificationPolicyAccessGranted) {
                nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
            }
        }
        if (Settings.canDrawOverlays(this)) {
            startOverlayService()
        } else {
            toast("ফ্লোটিং সাইডবার পেতে Setup ট্যাবে Overlay পারমিশন দিন")
        }
        toast("$label অপ্টিমাইজ করে চালু হচ্ছে...")
        runBoost(pkg) {
            val launch = packageManager.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(launch)
            }
        }
    }

    private fun showAddGameDialog() {
        val pm = packageManager
        val apps = pm.getInstalledApplications(0)
            .filter { it.packageName != packageName && pm.getLaunchIntentForPackage(it.packageName) != null }
            .sortedBy { pm.getApplicationLabel(it).toString().lowercase() }

        val labels = apps.map { pm.getApplicationLabel(it).toString() }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("গেম বা অ্যাপ অ্যাড করুন")
            .setItems(labels) { _, which ->
                val selected = apps[which].packageName
                prefs.pinnedPackages = prefs.pinnedPackages + selected
                toast("${labels[which]} অ্যাড হয়েছে!")
                loadGamesList()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ==================== TAB 2: CROSSHAIR ====================

    private fun setupCrosshairTab() {
        binding.switchCrosshair.isChecked = prefs.crosshairEnabled
        binding.switchCrosshair.setOnCheckedChangeListener { _, isChecked ->
            prefs.crosshairEnabled = isChecked
            refreshQuickChips()
            pushOverlayRefresh()
        }

        renderCrosshairStyles()
        renderCrosshairColors()

        binding.seekAimSize.progress = prefs.crosshairSizeDp - 10
        binding.tvAimSize.text = "Size: ${prefs.crosshairSizeDp} dp"
        binding.seekAimSize.setOnSeekBarChangeListener(simpleSeek { p ->
            prefs.crosshairSizeDp = p + 10
            binding.tvAimSize.text = "Size: ${prefs.crosshairSizeDp} dp"
            binding.crosshairPreview.applyPrefs(prefs)
            pushOverlayRefresh()
        })

        binding.seekAimStroke.progress = prefs.crosshairStrokePx - 2
        binding.tvAimStroke.text = "Thickness: ${prefs.crosshairStrokePx} px"
        binding.seekAimStroke.setOnSeekBarChangeListener(simpleSeek { p ->
            prefs.crosshairStrokePx = p + 2
            binding.tvAimStroke.text = "Thickness: ${prefs.crosshairStrokePx} px"
            binding.crosshairPreview.applyPrefs(prefs)
            pushOverlayRefresh()
        })

        binding.seekAimOpacity.progress = prefs.crosshairOpacity - 25
        binding.tvAimOpacity.text = "Opacity: ${prefs.crosshairOpacity}%"
        binding.seekAimOpacity.setOnSeekBarChangeListener(simpleSeek { p ->
            prefs.crosshairOpacity = p + 25
            binding.tvAimOpacity.text = "Opacity: ${prefs.crosshairOpacity}%"
            binding.crosshairPreview.applyPrefs(prefs)
            pushOverlayRefresh()
        })

        binding.switchAimOutline.isChecked = prefs.crosshairOutline
        binding.switchAimOutline.setOnCheckedChangeListener { _, checked ->
            prefs.crosshairOutline = checked
            binding.crosshairPreview.applyPrefs(prefs)
            pushOverlayRefresh()
        }

        val updateOffsetLabel = {
            binding.tvAimOffset.text = "Position Offset: X=${prefs.crosshairOffsetX}, Y=${prefs.crosshairOffsetY}"
            pushOverlayRefresh()
        }
        updateOffsetLabel()

        binding.btnAimLeft.setOnClickListener { prefs.crosshairOffsetX -= 4; updateOffsetLabel() }
        binding.btnAimRight.setOnClickListener { prefs.crosshairOffsetX += 4; updateOffsetLabel() }
        binding.btnAimUp.setOnClickListener { prefs.crosshairOffsetY -= 4; updateOffsetLabel() }
        binding.btnAimDown.setOnClickListener { prefs.crosshairOffsetY += 4; updateOffsetLabel() }
        binding.btnAimReset.setOnClickListener {
            prefs.crosshairOffsetX = 0
            prefs.crosshairOffsetY = 0
            updateOffsetLabel()
        }

        binding.crosshairPreview.applyPrefs(prefs)
    }

    private fun renderCrosshairStyles() {
        binding.crosshairStyleRow1.removeAllViews()
        binding.crosshairStyleRow2.removeAllViews()
        val styles = CrosshairStyle.entries
        styles.forEachIndexed { idx, style ->
            val selected = style.id == prefs.crosshairStyle
            val chip = TextView(this).apply {
                text = style.label
                gravity = Gravity.CENTER
                textSize = 11f
                setTextColor(getColor(if (selected) R.color.neon_cyan else R.color.text_primary))
                background = getDrawable(if (selected) R.drawable.bg_tile_selected else R.drawable.bg_tile)
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                    marginEnd = if (idx % 3 != 2) dp(6) else 0
                }
                setOnClickListener {
                    prefs.crosshairStyle = style.id
                    binding.crosshairPreview.applyPrefs(prefs)
                    renderCrosshairStyles()
                    pushOverlayRefresh()
                }
            }
            if (idx < 3) binding.crosshairStyleRow1.addView(chip)
            else binding.crosshairStyleRow2.addView(chip)
        }
    }

    private fun renderCrosshairColors() {
        binding.crosshairColorRow.removeAllViews()
        val palette = listOf(
            Color.parseColor("#00E676"),
            Color.parseColor("#00E5FF"),
            Color.parseColor("#FF2E63"),
            Color.parseColor("#FFB300"),
            Color.parseColor("#FFFFFF"),
            Color.parseColor("#FF00FF")
        )
        for (color in palette) {
            val selected = prefs.crosshairColor == color
            val swatch = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color)
                    setStroke(if (selected) dp(3) else dp(1), if (selected) Color.WHITE else Color.DKGRAY)
                }
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                    marginEnd = dp(10)
                }
                setOnClickListener {
                    prefs.crosshairColor = color
                    binding.crosshairPreview.applyPrefs(prefs)
                    renderCrosshairColors()
                    pushOverlayRefresh()
                }
            }
            binding.crosshairColorRow.addView(swatch)
        }
    }

    // ==================== TAB 3: COLOR ENHANCE ====================

    private fun setupColorTab() {
        binding.switchColorFilter.isChecked = prefs.colorEnabled
        binding.switchColorFilter.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked && prefs.colorPreset == ColorPreset.OFF.id) {
                prefs.applyColorPresetDefaults(ColorPreset.CODM_PRO)
                binding.seekColorIntensity.progress = prefs.colorIntensity
                binding.seekShadowLift.progress = prefs.shadowLift
                binding.switchColorVignette.isChecked = prefs.vignetteEnabled
            } else {
                prefs.colorEnabled = isChecked
            }
            updateColorPreview()
            renderColorPresets()
            refreshQuickChips()
            pushOverlayRefresh()
        }

        renderColorPresets()

        binding.seekColorIntensity.progress = prefs.colorIntensity
        binding.tvColorIntensity.text = "Color Intensity: ${prefs.colorIntensity}%"
        binding.seekColorIntensity.setOnSeekBarChangeListener(simpleSeek { p ->
            prefs.colorIntensity = p
            binding.tvColorIntensity.text = "Color Intensity: $p%"
            updateColorPreview()
            pushOverlayRefresh()
        })

        binding.seekShadowLift.progress = prefs.shadowLift
        binding.tvShadowLift.text = "Shadow Lift (অন্ধকার কোণা উজ্জ্বল): ${prefs.shadowLift}%"
        binding.seekShadowLift.setOnSeekBarChangeListener(simpleSeek { p ->
            prefs.shadowLift = p
            binding.tvShadowLift.text = "Shadow Lift (অন্ধকার কোণা উজ্জ্বল): $p%"
            updateColorPreview()
            pushOverlayRefresh()
        })

        binding.switchColorVignette.isChecked = prefs.vignetteEnabled
        binding.switchColorVignette.setOnCheckedChangeListener { _, checked ->
            prefs.vignetteEnabled = checked
            updateColorPreview()
            pushOverlayRefresh()
        }

        binding.seekRgbR.progress = prefs.customR
        binding.seekRgbG.progress = prefs.customG
        binding.seekRgbB.progress = prefs.customB
        binding.tvRgbR.text = "Red: ${prefs.customR}"
        binding.tvRgbG.text = "Green: ${prefs.customG}"
        binding.tvRgbB.text = "Blue: ${prefs.customB}"

        binding.seekRgbR.setOnSeekBarChangeListener(simpleSeek { p ->
            prefs.customR = p
            binding.tvRgbR.text = "Red: $p"
            updateColorPreview()
            pushOverlayRefresh()
        })
        binding.seekRgbG.setOnSeekBarChangeListener(simpleSeek { p ->
            prefs.customG = p
            binding.tvRgbG.text = "Green: $p"
            updateColorPreview()
            pushOverlayRefresh()
        })
        binding.seekRgbB.setOnSeekBarChangeListener(simpleSeek { p ->
            prefs.customB = p
            binding.tvRgbB.text = "Blue: $p"
            updateColorPreview()
            pushOverlayRefresh()
        })

        binding.btnOpenDisplayColor.setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS))
            } catch (_: Exception) {
                toast("Display Settings খোলা যায়নি")
            }
        }

        // Copyable ADB/Shizuku commands for real HyperOS hardware tuning
        binding.btnCopySatVivid.setOnClickListener {
            copyCommand(
                "Saturation 1.25x Vivid",
                "settings put system display_color_mode 2 && service call SurfaceFlinger 1022 f 1.25"
            )
        }
        binding.btnCopyDisplayVivid.setOnClickListener {
            copyCommand(
                "Saturation 1.45x Ultra",
                "settings put system display_color_mode 2 && service call SurfaceFlinger 1022 f 1.45"
            )
        }
        binding.btnCopySatReset.setOnClickListener {
            copyCommand(
                "Saturation Reset 1.0x",
                "service call SurfaceFlinger 1022 f 1.0"
            )
        }
        binding.btnCopy120Hz.setOnClickListener {
            copyCommand(
                "120Hz + Animation Speed",
                "settings put system peak_refresh_rate 120 && settings put system min_refresh_rate 120 && settings put global window_animation_scale 0.5 && settings put global transition_animation_scale 0.5 && settings put global animator_duration_scale 0.5"
            )
        }
        binding.btnCopyGameMode.setOnClickListener {
            val targetPkg = lastBoostGamePackage ?: "com.activision.callofduty.shooter"
            copyCommand(
                "Game Mode Performance",
                "cmd game mode performance $targetPkg && cmd game set --fps 120 --downscale 0.9 $targetPkg"
            )
        }

        updateColorPreview()
    }

    private fun renderColorPresets() {
        val container = binding.colorPresetsContainer
        container.removeAllViews()
        val presets = ColorPreset.entries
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
                    row.addView(View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                    })
                    continue
                }
                val preset = presets[i]
                val selected = prefs.colorPreset == preset.id
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    background = getDrawable(if (selected) R.drawable.bg_tile_selected else R.drawable.bg_tile)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = if (col == 0) dp(6) else 0
                    }
                    addView(TextView(context).apply {
                        text = preset.label
                        textSize = 12f
                        setTypeface(null, android.graphics.Typeface.BOLD)
                        setTextColor(getColor(if (selected) R.color.neon_amber else R.color.text_primary))
                    })
                    addView(TextView(context).apply {
                        text = preset.subtitle
                        textSize = 10f
                        setTextColor(getColor(R.color.text_secondary))
                    })
                    setOnClickListener {
                        prefs.applyColorPresetDefaults(preset)
                        binding.seekColorIntensity.progress = prefs.colorIntensity
                        binding.tvColorIntensity.text = "Color Intensity: ${prefs.colorIntensity}%"
                        binding.seekShadowLift.progress = prefs.shadowLift
                        binding.tvShadowLift.text = "Shadow Lift (অন্ধকার কোণা উজ্জ্বল): ${prefs.shadowLift}%"
                        binding.switchColorVignette.isChecked = prefs.vignetteEnabled
                        binding.switchColorFilter.isChecked = prefs.colorEnabled
                        binding.customRgbBox.visibility =
                            if (preset == ColorPreset.CUSTOM) View.VISIBLE else View.GONE
                        updateColorPreview()
                        renderColorPresets()
                        refreshQuickChips()
                        pushOverlayRefresh()
                    }
                }
                row.addView(card)
            }
            container.addView(row)
        }
        binding.customRgbBox.visibility =
            if (prefs.colorPreset == ColorPreset.CUSTOM.id) View.VISIBLE else View.GONE
    }

    private fun updateColorPreview() {
        val preset = ColorPreset.fromId(prefs.colorPreset)
        binding.colorPreviewTint.applyPrefs(prefs)
        binding.tvColorPreviewLabel.text = if (prefs.colorEnabled && preset != ColorPreset.OFF) {
            "ACTIVE • ${preset.label.uppercase()} | Tint ${prefs.colorIntensity}% | Lift ${prefs.shadowLift}%"
        } else {
            "FILTER OFF • NORMAL DISPLAY"
        }
    }

    // ==================== TAB 4: VOICE CHANGER STUDIO ====================

    private fun setupVoiceTab() {
        renderVoicePresets()
        renderSoundboard()

        binding.switchNoiseGate.isChecked = prefs.noiseGateEnabled
        binding.switchNoiseGate.setOnCheckedChangeListener { _, checked ->
            prefs.noiseGateEnabled = checked
        }

        binding.seekVoicePitch.max = 70
        binding.seekVoicePitch.progress = (prefs.voicePitchFine + 35).coerceIn(0, 70)
        binding.tvVoicePitchFine.text = "Pitch Fine-Tune: ${prefs.voicePitchFine}%"
        binding.seekVoicePitch.setOnSeekBarChangeListener(simpleSeek { p ->
            prefs.voicePitchFine = p - 35
            binding.tvVoicePitchFine.text = "Pitch Fine-Tune: ${prefs.voicePitchFine}%"
        })

        binding.seekVoiceEcho.max = 45
        binding.seekVoiceEcho.progress = prefs.voiceEchoFine.coerceIn(0, 45)
        binding.tvVoiceEchoFine.text = "Optional Echo (0% = Clear): ${prefs.voiceEchoFine}%"
        binding.seekVoiceEcho.setOnSeekBarChangeListener(simpleSeek { p ->
            prefs.voiceEchoFine = p
            binding.tvVoiceEchoFine.text = "Optional Echo (0% = Clear): ${prefs.voiceEchoFine}%"
        })

        binding.btnVoiceRecord.setOnClickListener {
            if (!ensureMicPermission()) return@setOnClickListener
            if (voiceEngine.isRecording) {
                voiceEngine.stopRecording()
                binding.btnVoiceRecord.text = "● Record"
            } else {
                binding.btnVoiceLive.text = "🎧 Live"
                binding.btnVoicePlay.text = "▶ Play FX"
                binding.btnVoiceRecord.text = "■ Stop Rec"
                binding.tvVoiceStatus.text = "কথা বলুন... (সর্বোচ্চ ২০ সেকেন্ড রেকর্ড হবে)"
                voiceEngine.startRecording(
                    onLevel = { lvl -> runOnUiThread { binding.progressVoiceLevel.progress = lvl } },
                    onFinished = { sec ->
                        runOnUiThread {
                            binding.btnVoiceRecord.text = "● Record"
                            binding.tvVoiceStatus.text =
                                String.format("রেকর্ড সম্পন্ন (%.1fs)! Play FX চেপে লাইভ ভয়েস সুইচ করুন।", sec)
                        }
                    },
                    onError = { err ->
                        runOnUiThread {
                            binding.btnVoiceRecord.text = "● Record"
                            binding.tvVoiceStatus.text = "এরর: $err"
                        }
                    }
                )
            }
        }

        binding.btnVoicePlay.setOnClickListener {
            if (voiceEngine.isPlaying) {
                voiceEngine.stopPlayback()
                binding.btnVoicePlay.text = "▶ Play FX"
                return@setOnClickListener
            }
            if (!voiceEngine.hasRecording()) {
                toast("আগে Record বাটন চেপে কিছু বলুন!")
                return@setOnClickListener
            }
            binding.btnVoicePlay.text = "■ Stop"
            binding.tvVoiceStatus.text =
                "প্লে হচ্ছে: ${VoicePreset.fromId(prefs.voicePreset).label} (চলাকালেও প্রিসেট বদলান!)"
            voiceEngine.playTransformedLive(
                presetProvider = { VoicePreset.fromId(prefs.voicePreset) },
                pitchFineProvider = { prefs.voicePitchFine },
                echoFineProvider = { prefs.voiceEchoFine },
                noiseGateProvider = { prefs.noiseGateEnabled },
                onLevel = { lvl -> runOnUiThread { binding.progressVoiceLevel.progress = lvl } },
                onDone = {
                    runOnUiThread {
                        binding.btnVoicePlay.text = "▶ Play FX"
                        binding.tvVoiceStatus.text = "প্লে শেষ — অন্য ভয়েস ট্রাই করুন বা Save/Share চাপুন!"
                    }
                }
            )
        }

        binding.btnVoiceLive.setOnClickListener {
            if (!ensureMicPermission()) return@setOnClickListener
            if (voiceEngine.isMonitoring) {
                voiceEngine.stopLiveMonitor()
                binding.btnVoiceLive.text = "🎧 Live"
                binding.tvVoiceStatus.text = "লাইভ মনিটর বন্ধ করা হয়েছে"
            } else {
                binding.btnVoiceRecord.text = "● Record"
                binding.btnVoicePlay.text = "▶ Play FX"
                binding.btnVoiceLive.text = "■ Stop"
                binding.tvVoiceStatus.text = "হেডফোন লাগান! কথা বলুন ও প্রিসেট বদলান..."
                voiceEngine.startLiveMonitor(
                    presetProvider = { VoicePreset.fromId(prefs.voicePreset) },
                    pitchFineProvider = { prefs.voicePitchFine },
                    echoFineProvider = { prefs.voiceEchoFine },
                    noiseGateProvider = { prefs.noiseGateEnabled },
                    onLevel = { lvl -> runOnUiThread { binding.progressVoiceLevel.progress = lvl } },
                    onError = { err ->
                        runOnUiThread {
                            binding.btnVoiceLive.text = "🎧 Live"
                            binding.tvVoiceStatus.text = err
                        }
                    }
                )
            }
        }

        binding.btnVoiceSave.setOnClickListener {
            saveCurrentVoice(shareAfter = false)
        }

        binding.btnVoiceShare.setOnClickListener {
            saveCurrentVoice(shareAfter = true)
        }

        setupAiVoiceSection()
    }

    private fun setupAiVoiceSection() {
        binding.etAiServerUrl.setText(prefs.aiServerUrl)
        binding.switchAiV2Style.isChecked = prefs.aiUseV2Style
        binding.switchAiV2Style.setOnCheckedChangeListener { _, checked ->
            prefs.aiUseV2Style = checked
        }

        binding.seekAiSteps.progress = (prefs.aiSteps - 8).coerceIn(0, 27)
        binding.tvAiSteps.text = "AI Quality Steps: ${prefs.aiSteps} (বেশি = আরও ক্লিয়ার, একটু সময় বেশি)"
        binding.seekAiSteps.setOnSeekBarChangeListener(simpleSeek { p ->
            prefs.aiSteps = p + 8
            binding.tvAiSteps.text = "AI Quality Steps: ${prefs.aiSteps} (বেশি = আরও ক্লিয়ার, একটু সময় বেশি)"
        })

        binding.seekAiPitch.progress = (prefs.aiPitchShift + 12).coerceIn(0, 24)
        binding.tvAiPitch.text = "V1 Pitch Shift: ${prefs.aiPitchShift} semitones"
        binding.seekAiPitch.setOnSeekBarChangeListener(simpleSeek { p ->
            prefs.aiPitchShift = p - 12
            binding.tvAiPitch.text = "V1 Pitch Shift: ${prefs.aiPitchShift} semitones"
        })

        binding.btnAiPickRef.setOnClickListener {
            pickRefAudioLauncher.launch(arrayOf("audio/*"))
        }

        binding.btnAiConvert.setOnClickListener {
            if (seedVc.isConverting) {
                seedVc.cancelConversion()
                binding.btnAiConvert.text = "✨ AI Convert My Voice"
                binding.tvAiStatus.text = "বাতিল করা হচ্ছে..."
                return@setOnClickListener
            }
            if (!voiceEngine.hasRecording()) {
                toast("আগে ওপরে '● Record' চেপে কিছু কথা বলুন!")
                return@setOnClickListener
            }
            val ref = aiRefFile
            if (ref == null || !ref.exists()) {
                toast("আগে 'Pick Ref Clip' চেপে একটি রেফারেন্স অডিও সিলেক্ট করুন!")
                return@setOnClickListener
            }
            val serverUrl = binding.etAiServerUrl.text.toString().trim()
                .ifEmpty { SeedVcClient.DEFAULT_SPACE_URL }
            prefs.aiServerUrl = serverUrl

            val srcWav = voiceEngine.exportRawWavToCache()
            if (srcWav == null) {
                toast("রেকর্ডেড অডিও তৈরি করা যায়নি")
                return@setOnClickListener
            }

            voiceEngine.stopAll()
            seedVc.stopPlayback()
            binding.btnAiConvert.text = "■ Cancel Conversion"
            binding.tvAiStatus.text = "AI প্রসেস শুরু হচ্ছে..."

            seedVc.convertAsync(
                baseUrlRaw = serverUrl,
                sourceWav = srcWav,
                referenceFile = ref,
                useV2Style = prefs.aiUseV2Style,
                diffusionSteps = prefs.aiSteps,
                pitchShiftSemitones = prefs.aiPitchShift,
                onProgress = { msg ->
                    runOnUiThread { binding.tvAiStatus.text = msg }
                },
                onSuccess = { outFile ->
                    runOnUiThread {
                        binding.btnAiConvert.text = "✨ AI Convert My Voice"
                        binding.tvAiStatus.text = "✅ কনভার্সন সফল (${outFile.length() / 1024} KB)! প্লে হচ্ছে..."
                        seedVc.playLastOutput(
                            onDone = {
                                runOnUiThread { binding.tvAiStatus.text = "✅ রেডি! Play / Save / Share করতে পারেন।" }
                            },
                            onError = { err ->
                                runOnUiThread { toast(err) }
                            }
                        )
                    }
                },
                onError = { err ->
                    runOnUiThread {
                        binding.btnAiConvert.text = "✨ AI Convert My Voice"
                        binding.tvAiStatus.text = "❌ $err"
                    }
                }
            )
        }

        binding.btnAiPlay.setOnClickListener {
            seedVc.playLastOutput(
                onDone = { runOnUiThread { binding.tvAiStatus.text = "প্লে শেষ — Save বা Share চাপুন!" } },
                onError = { err -> toast(err) }
            )
        }

        binding.btnAiSave.setOnClickListener { saveAiOutput(shareAfter = false) }
        binding.btnAiShare.setOnClickListener { saveAiOutput(shareAfter = true) }
    }

    private fun saveAiOutput(shareAfter: Boolean) {
        val file = seedVc.lastOutputFile
        if (file == null || !file.exists()) {
            toast("আগে 'AI Convert My Voice' দিয়ে একটি ক্লিপ তৈরি করুন!")
            return
        }
        Thread {
            val savedPath = voiceEngine.saveExternalAudioFile(file, "SeedVC")
            runOnUiThread {
                if (savedPath != null) {
                    binding.tvAiStatus.text = "✅ সেভ হয়েছে: $savedPath"
                    if (shareAfter) {
                        voiceEngine.buildShareIntent()?.let { share ->
                            startActivity(Intent.createChooser(share, "Share AI Voice"))
                        }
                    } else {
                        toast("AI ভয়েস ফাইল সেভ হয়েছে!")
                    }
                } else {
                    toast("ফাইল সেভ করা যায়নি")
                }
            }
        }.start()
    }

    private fun saveCurrentVoice(shareAfter: Boolean) {
        if (!voiceEngine.hasRecording()) {
            toast("আগে একটি ভয়েস রেকর্ড করুন!")
            return
        }
        val preset = VoicePreset.fromId(prefs.voicePreset)
        binding.tvVoiceStatus.text = "${preset.label} ভয়েস রেন্ডার হচ্ছে..."
        Thread {
            val path = voiceEngine.saveTransformedWav(
                preset,
                prefs.voicePitchFine,
                prefs.voiceEchoFine,
                prefs.noiseGateEnabled
            )
            runOnUiThread {
                if (path != null) {
                    binding.tvVoiceStatus.text = "✅ সেভ হয়েছে: $path"
                    if (shareAfter) {
                        voiceEngine.buildShareIntent()?.let { share ->
                            startActivity(Intent.createChooser(share, "Share Voice Clip"))
                        }
                    } else {
                        toast("WAV ফাইল সেভ হয়েছে!")
                    }
                } else {
                    toast("ফাইল সেভ করতে সমস্যা হয়েছে")
                }
            }
        }.start()
    }

    private fun renderVoicePresets() {
        val container = binding.voicePresetsContainer
        container.removeAllViews()
        val presets = VoicePreset.entries
        for (rowIdx in presets.indices step 2) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            for (col in 0..1) {
                val i = rowIdx + col
                if (i >= presets.size) {
                    row.addView(View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                    })
                    continue
                }
                val preset = presets[i]
                val accent = Color.parseColor(preset.accentHex)
                val selected = prefs.voicePreset == preset.id
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(18).toFloat()
                        setColor(
                            if (selected) Color.argb(66, Color.red(accent), Color.green(accent), Color.blue(accent))
                            else Color.argb(26, 255, 255, 255)
                        )
                        setStroke(
                            if (selected) dp(2) else dp(1),
                            if (selected) accent else Color.argb(56, 255, 255, 255)
                        )
                    }
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = if (col == 0) dp(8) else 0
                    }

                    // Glowing character tag badge
                    addView(TextView(context).apply {
                        text = preset.tag
                        textSize = 10f
                        gravity = Gravity.CENTER
                        setTypeface(null, android.graphics.Typeface.BOLD)
                        setTextColor(accent)
                        background = GradientDrawable().apply {
                            cornerRadius = dp(12).toFloat()
                            setColor(Color.argb(46, Color.red(accent), Color.green(accent), Color.blue(accent)))
                            setStroke(dp(1), Color.argb(110, Color.red(accent), Color.green(accent), Color.blue(accent)))
                        }
                        layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                            marginEnd = dp(10)
                        }
                    })

                    addView(LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        addView(TextView(context).apply {
                            text = preset.label
                            textSize = 13f
                            maxLines = 1
                            setTypeface(null, android.graphics.Typeface.BOLD)
                            setTextColor(Color.WHITE)
                        })
                        addView(TextView(context).apply {
                            text = preset.subtitle
                            textSize = 9.5f
                            maxLines = 1
                            setTextColor(Color.argb(200, 226, 232, 240))
                        })
                    })

                    setOnClickListener {
                        prefs.voicePreset = preset.id
                        renderVoicePresets()
                        binding.tvVoiceStatus.text = if (voiceEngine.isPlaying || voiceEngine.isMonitoring) {
                            "লাইভ সুইচড: ${preset.label} (${preset.subtitle})"
                        } else {
                            "সিলেক্টেড: ${preset.label} — Record / Play FX চেপে শুনুন!"
                        }
                    }
                }
                row.addView(card)
            }
            container.addView(row)
        }
    }

    private fun renderSoundboard() {
        binding.soundboardRow1.removeAllViews()
        binding.soundboardRow2.removeAllViews()
        SoundFx.entries.forEachIndexed { idx, fx ->
            val btn = TextView(this).apply {
                text = "▶ ${fx.label}"
                gravity = Gravity.CENTER
                textSize = 11f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(getColor(R.color.neon_cyan))
                background = getDrawable(R.drawable.bg_tile)
                layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                    marginEnd = if (idx % 3 != 2) dp(6) else 0
                }
                setOnClickListener { SoundboardPlayer.play(fx) }
            }
            if (idx < 3) binding.soundboardRow1.addView(btn)
            else binding.soundboardRow2.addView(btn)
        }
    }

    // ==================== TAB 5: SETUP & HYPEROS ====================

    private fun setupSetupTab() {
        binding.switchHudEnabled.isChecked = prefs.fpsHudEnabled
        binding.switchHudEnabled.setOnCheckedChangeListener { _, checked ->
            prefs.fpsHudEnabled = checked
            refreshQuickChips()
            pushOverlayRefresh()
        }

        binding.switchHudTemp.isChecked = prefs.showTempInHud
        binding.switchHudTemp.setOnCheckedChangeListener { _, checked ->
            prefs.showTempInHud = checked
            pushOverlayRefresh()
        }

        binding.switchHudRam.isChecked = prefs.showRamInHud
        binding.switchHudRam.setOnCheckedChangeListener { _, checked ->
            prefs.showRamInHud = checked
            pushOverlayRefresh()
        }

        binding.switchHudPing.isChecked = prefs.showPingInHud
        binding.switchHudPing.setOnCheckedChangeListener { _, checked ->
            prefs.showPingInHud = checked
            pushOverlayRefresh()
        }

        binding.switchAutoDnd.isChecked = prefs.autoDndOnLaunch
        binding.switchAutoDnd.setOnCheckedChangeListener { _, checked ->
            prefs.autoDndOnLaunch = checked
            if (checked) {
                val nm = getSystemService(NotificationManager::class.java)
                if (!nm.isNotificationPolicyAccessGranted) {
                    toast("Auto DND-এর জন্য নিচে থেকে DND পারমিশন দিন")
                }
            }
        }

        binding.tvCurrentVersion.text =
            "Current Version: v${UpdateChecker.currentVersionName(this)} (অ্যাপ ওপেন করলেই অটো-চেক হয়)"
        binding.btnCheckUpdate.setOnClickListener {
            toast("আপডেট চেক করা হচ্ছে...")
            UpdateChecker.checkForUpdates(this, manual = true)
        }

        binding.btnOpenAppInfo.setOnClickListener {
            val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(i)
        }

        setupCustomizerCard()
        applyAppTheme()
    }

    private fun setupCustomizerCard() {
        renderThemeAccents()

        binding.seekGlassGlow.progress = (prefs.glassGlowPercent - 15).coerceIn(0, 85)
        binding.tvGlassGlow.text = "Aurora Glass Glow: ${prefs.glassGlowPercent}%"
        binding.seekGlassGlow.setOnSeekBarChangeListener(simpleSeek { p ->
            prefs.glassGlowPercent = p + 15
            binding.tvGlassGlow.text = "Aurora Glass Glow: ${prefs.glassGlowPercent}%"
            applyAppTheme()
        })

        binding.switchOverlayRight.isChecked = prefs.overlayOnRight
        binding.switchOverlayRight.setOnCheckedChangeListener { _, checked ->
            prefs.overlayOnRight = checked
            pushOverlayRefresh()
            toast(if (checked) "Slide Handle ডান পাশে নেওয়া হয়েছে" else "Slide Handle বাম পাশে নেওয়া হয়েছে")
        }

        binding.seekOverlayAlpha.progress = (prefs.overlayPanelAlpha - 45).coerceIn(0, 47)
        binding.tvOverlayAlpha.text = "Overlay Panel Opacity: ${prefs.overlayPanelAlpha}%"
        binding.seekOverlayAlpha.setOnSeekBarChangeListener(simpleSeek { p ->
            prefs.overlayPanelAlpha = p + 45
            binding.tvOverlayAlpha.text = "Overlay Panel Opacity: ${prefs.overlayPanelAlpha}%"
            pushOverlayRefresh()
        })

        binding.seekHandleWidth.progress = (prefs.handleWidthDp - 4).coerceIn(0, 10)
        binding.tvHandleWidth.text = "Slide Handle Width: ${prefs.handleWidthDp} dp"
        binding.seekHandleWidth.setOnSeekBarChangeListener(simpleSeek { p ->
            prefs.handleWidthDp = p + 4
            binding.tvHandleWidth.text = "Slide Handle Width: ${prefs.handleWidthDp} dp"
            pushOverlayRefresh()
        })

        binding.seekHandleAlpha.progress = (prefs.handleAlphaPercent - 25).coerceIn(0, 75)
        binding.tvHandleAlpha.text = "Slide Handle Opacity: ${prefs.handleAlphaPercent}%"
        binding.seekHandleAlpha.setOnSeekBarChangeListener(simpleSeek { p ->
            prefs.handleAlphaPercent = p + 25
            binding.tvHandleAlpha.text = "Slide Handle Opacity: ${prefs.handleAlphaPercent}%"
            pushOverlayRefresh()
        })

        binding.etGeminiKey.setText(prefs.geminiApiKey)
        binding.btnSaveGeminiKey.setOnClickListener {
            val key = binding.etGeminiKey.text.toString().trim()
            prefs.geminiApiKey = key
            toast(
                if (key.isNotEmpty()) "✅ Gemini Cloud AI Key সেভ হয়েছে!"
                else "Key মুছে ফেলা হয়েছে — Smart Local AI চালু আছে"
            )
        }
    }

    private fun renderThemeAccents() {
        val row = binding.themeAccentRow
        row.removeAllViews()
        val colors = listOf("#00E5FF", "#FFD52E", "#FF3D57", "#00E676", "#9C6BFF", "#64D2FF")
        for (hex in colors) {
            val c = Color.parseColor(hex)
            val selected = prefs.themeAccentHex.equals(hex, ignoreCase = true)
            val dot = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(c)
                    setStroke(if (selected) dp(3) else dp(1), if (selected) Color.WHITE else Color.DKGRAY)
                }
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(10) }
                setOnClickListener {
                    prefs.themeAccentHex = hex
                    renderThemeAccents()
                    applyAppTheme()
                }
            }
            row.addView(dot)
        }
    }

    private fun applyAppTheme() {
        val accent = try {
            Color.parseColor(prefs.themeAccentHex)
        } catch (_: Exception) {
            Color.parseColor("#00E5FF")
        }
        binding.glassAmbientBg.applyTheme(prefs.themeAccentHex, prefs.glassGlowPercent)
        binding.tvDeviceSubtitle.setTextColor(accent)
        binding.btnBoostNow.backgroundTintList = android.content.res.ColorStateList.valueOf(accent)
        binding.btnRunAiCmd.backgroundTintList = android.content.res.ColorStateList.valueOf(accent)
        binding.btnAiConvert.backgroundTintList = android.content.res.ColorStateList.valueOf(accent)
        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf()
        )
        val tintList = android.content.res.ColorStateList(
            states,
            intArrayOf(accent, Color.argb(175, 255, 255, 255))
        )
        binding.bottomNav.itemIconTintList = tintList
        binding.bottomNav.itemTextColor = tintList
    }

    private fun refreshPermissionsChecklist() {
        val c = binding.permissionsContainer
        c.removeAllViews()

        val overlayOk = Settings.canDrawOverlays(this)
        val micOk = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val nm = getSystemService(NotificationManager::class.java)
        val dndOk = nm.isNotificationPolicyAccessGranted
        val writeSettingsOk = Settings.System.canWrite(this)
        val installOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            packageManager.canRequestPackageInstalls()
        } else true
        val pm = getSystemService(PowerManager::class.java)
        val batteryOk = pm.isIgnoringBatteryOptimizations(packageName)
        val notifOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else true

        addPermRow(c, "Display Over Other Apps (Overlay)", overlayOk) {
            ensureOverlayPermission()
        }
        addPermRow(c, "Microphone (Voice Changer)", micOk) {
            ensureMicPermission()
        }
        addPermRow(c, "Install Unknown Apps (Auto-Update)", installOk) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                    data = Uri.parse("package:$packageName")
                })
            }
        }
        addPermRow(c, "Modify System Settings (Brightness Slider)", writeSettingsOk) {
            startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                data = Uri.parse("package:$packageName")
            })
        }
        addPermRow(c, "Notifications (Foreground Service)", notifOk) {
            ensureNotificationPermission()
        }
        addPermRow(c, "Do Not Disturb (Call/Alert Mute)", dndOk) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }
        addPermRow(c, "Battery: No Restrictions (HyperOS)", batteryOk) {
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                })
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
    }

    private fun addPermRow(parent: LinearLayout, title: String, granted: Boolean, onFix: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(9), dp(10), dp(9))
            background = getDrawable(R.drawable.bg_tile)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }

            addView(TextView(context).apply {
                text = if (granted) "✅ $title" else "⚠️ $title"
                textSize = 12f
                setTextColor(getColor(if (granted) R.color.neon_green else R.color.text_primary))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })

            if (!granted) {
                addView(TextView(context).apply {
                    text = "ALLOW"
                    textSize = 10f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(getColor(R.color.neon_cyan))
                    background = getDrawable(R.drawable.bg_tile_selected)
                    setPadding(dp(10), dp(5), dp(10), dp(5))
                    setOnClickListener { onFix() }
                })
            }
        }
        parent.addView(row)
    }

    // ==================== HELPERS ====================

    private fun ensureOverlayPermission(): Boolean {
        if (Settings.canDrawOverlays(this)) return true
        toast("অনুগ্রহ করে HyperTurbo X-এর 'Display over other apps' Allow করুন")
        startActivity(
            Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
        )
        return false
    }

    private fun ensureMicPermission(): Boolean {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) return true
        audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        return false
    }

    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun startOverlayService() {
        val intent = Intent(this, OverlayService::class.java).apply {
            action = OverlayService.ACTION_START
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun stopOverlayService() {
        val intent = Intent(this, OverlayService::class.java).apply {
            action = OverlayService.ACTION_STOP
        }
        startService(intent)
    }

    private fun pushOverlayRefresh() {
        if (OverlayService.isRunning) {
            startService(Intent(this, OverlayService::class.java).apply {
                action = OverlayService.ACTION_REFRESH
            })
        }
    }

    private fun copyCommand(label: String, cmd: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, cmd))
        toast("$label কমান্ড কপি হয়েছে! Shizuku / ADB-তে পেস্ট করুন")
    }

    private fun simpleSeek(onChange: (Int) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
            if (fromUser) onChange(progress)
        }

        override fun onStartTrackingTouch(seekBar: SeekBar?) {}
        override fun onStopTrackingTouch(seekBar: SeekBar?) {}
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
