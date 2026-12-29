package com.poco.gameturbo

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color

enum class CrosshairStyle(val id: Int, val label: String) {
    DOT(0, "Dot"),
    PLUS(1, "Plus"),
    GAP_CROSS(2, "Gap Pro"),
    CIRCLE_DOT(3, "Circle"),
    T_SHAPE(4, "T-Aim"),
    SNIPER(5, "Bracket");

    companion object {
        fun fromId(id: Int): CrosshairStyle = entries.firstOrNull { it.id == id } ?: GAP_CROSS
    }
}

enum class ColorPreset(
    val id: Int,
    val label: String,
    val shortLabel: String,
    val subtitle: String,
    val r: Int,
    val g: Int,
    val b: Int,
    val defaultIntensity: Int,
    val defaultShadowLift: Int,
    val defaultVignette: Boolean
) {
    OFF(0, "Off", "OFF", "স্বাভাবিক ডিসপ্লে", 0, 0, 0, 0, 0, false),
    CODM_PRO(1, "CODM Crisp", "CODM", "শার্প কনট্রাস্ট + ক্লিয়ার শ্যাডো", 255, 224, 150, 8, 8, true),
    VIVID(2, "Vivid Pop", "Vivid", "ব্রাইট ও রঙিন গেমিং বুস্ট", 255, 210, 115, 11, 6, false),
    SHADOW_LIFT(3, "Shadow Lift", "Shadow", "অন্ধকার কোণা ও এনিমি স্পষ্ট করে", 245, 240, 220, 6, 16, false),
    ENEMY_SPOT(4, "Enemy Spot", "Spot", "অ্যাম্বার হাইলাইট + ফোকাস", 255, 185, 50, 14, 10, true),
    COOL_CRISP(5, "Cool Crisp", "Cool", "দিনের আলোয় পরিষ্কার আইস ভিউ", 95, 215, 255, 10, 6, false),
    AMOLED_PUNCH(6, "AMOLED Pro", "AMOLED", "ডিপ কনট্রাস্ট ও ভাইব্র্যান্ট ফিল", 255, 170, 210, 7, 4, true),
    TACTICAL(7, "Night Tactical", "Night", "নাইট ভিশন সবুজ ক্ল্যারিটি", 45, 255, 130, 12, 8, false),
    WARM_CARE(8, "Eye Care", "Warm", "রাতের জন্য চোখের আরাম", 255, 145, 55, 16, 0, false),
    CUSTOM(9, "Custom RGB", "Custom", "নিজের মতো কালার টিউন করুন", 0, 229, 255, 12, 6, false);

    companion object {
        fun fromId(id: Int): ColorPreset = entries.firstOrNull { it.id == id } ?: OFF
    }
}

enum class VoicePreset(
    val id: Int,
    val label: String,
    val badge: String,
    val subtitle: String,
    val pitchFactor: Float,
    val bassGain: Float = 0f,
    val trebleGain: Float = 0f,
    val ringModHz: Float = 0f,
    val echoMix: Float = 0f,
    val echoFeedback: Float = 0.55f,
    val overdrive: Float = 0f,
    val wobbleHz: Float = 0f,
    val tremoloHz: Float = 0f,
    val combMix: Float = 0f,
    val chorusMix: Float = 0f,
    val bitcrushSteps: Int = 0,
    val radioFilter: Boolean = false,
    val megaphoneFilter: Boolean = false
) {
    ORIGINAL(0, "Original", "ORI", "আসল ভয়েস", 1.00f),
    GIRL(1, "Girl", "GRL", "মিষ্টি ফিমেল", 1.50f, bassGain = -0.35f, trebleGain = 0.48f, echoMix = 0.04f),
    WOMAN(2, "Woman", "WMN", "স্মুথ ফিমেল", 1.28f, bassGain = -0.22f, trebleGain = 0.30f, echoMix = 0.05f),
    ANIME(3, "Anime", "ANM", "কিউট অ্যানিমে", 1.72f, bassGain = -0.45f, trebleGain = 0.62f, chorusMix = 0.14f),
    MAN(4, "Man Deep", "MAN", "গম্ভীর মেল", 0.76f, bassGain = 0.55f, trebleGain = -0.18f, echoMix = 0.06f),
    CARTOON(5, "Cartoon", "CRT", "ফানি কার্টুন", 1.88f, bassGain = -0.35f, trebleGain = 0.55f, wobbleHz = 3.2f),
    ROBOT(6, "Robot", "RBT", "মেটালিক সাইবর্গ", 0.96f, ringModHz = 62f, combMix = 0.48f, overdrive = 0.18f, bitcrushSteps = 18),
    AUTOTUNE(7, "Synth", "SYN", "ইলেকট্রো ভোকাল", 1.08f, trebleGain = 0.25f, ringModHz = 110f, chorusMix = 0.45f, echoMix = 0.16f),
    MONSTER(8, "Monster", "MNS", "ডেমন বস", 0.58f, bassGain = 0.78f, trebleGain = -0.25f, ringModHz = 24f, echoMix = 0.28f, echoFeedback = 0.65f, overdrive = 0.38f),
    GHOST(9, "Ghost", "GHT", "ভূতুড়ে ইকো", 0.84f, bassGain = 0.22f, trebleGain = 0.18f, echoMix = 0.52f, echoFeedback = 0.72f, tremoloHz = 5.0f),
    ALIEN(10, "Alien", "ALN", "সাই-ফাই এলিয়েন", 1.18f, ringModHz = 42f, wobbleHz = 6.0f, echoMix = 0.26f, chorusMix = 0.28f),
    RADIO(11, "Radio", "RAD", "স্কোয়াড কমস", 1.00f, overdrive = 0.32f, radioFilter = true, echoMix = 0.03f),
    MEGAPHONE(12, "Mega", "MGP", "লাউডস্পিকার", 1.02f, overdrive = 0.55f, megaphoneFilter = true, echoMix = 0.18f, echoFeedback = 0.45f),
    HELIUM(13, "Helium", "HLM", "সুপার হাই", 1.98f, bassGain = -0.5f, trebleGain = 0.65f);

    companion object {
        fun fromId(id: Int): VoicePreset = entries.firstOrNull { it.id == id } ?: ORIGINAL
    }
}

class GameTurboPrefs(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("hyper_turbo_prefs", Context.MODE_PRIVATE)

    // Crosshair
    var crosshairEnabled: Boolean
        get() = prefs.getBoolean("crosshair_enabled", false)
        set(value) = prefs.edit().putBoolean("crosshair_enabled", value).apply()

    var crosshairStyle: Int
        get() = prefs.getInt("crosshair_style", CrosshairStyle.GAP_CROSS.id)
        set(value) = prefs.edit().putInt("crosshair_style", value).apply()

    var crosshairColor: Int
        get() = prefs.getInt("crosshair_color", Color.parseColor("#00E676"))
        set(value) = prefs.edit().putInt("crosshair_color", value).apply()

    var crosshairSizeDp: Int
        get() = prefs.getInt("crosshair_size", 24)
        set(value) = prefs.edit().putInt("crosshair_size", value.coerceIn(10, 64)).apply()

    var crosshairStrokePx: Int
        get() = prefs.getInt("crosshair_stroke", 4)
        set(value) = prefs.edit().putInt("crosshair_stroke", value.coerceIn(2, 12)).apply()

    var crosshairOpacity: Int
        get() = prefs.getInt("crosshair_opacity", 92)
        set(value) = prefs.edit().putInt("crosshair_opacity", value.coerceIn(25, 100)).apply()

    var crosshairOutline: Boolean
        get() = prefs.getBoolean("crosshair_outline", true)
        set(value) = prefs.edit().putBoolean("crosshair_outline", value).apply()

    var crosshairOffsetX: Int
        get() = prefs.getInt("crosshair_offset_x", 0)
        set(value) = prefs.edit().putInt("crosshair_offset_x", value).apply()

    var crosshairOffsetY: Int
        get() = prefs.getInt("crosshair_offset_y", 0)
        set(value) = prefs.edit().putInt("crosshair_offset_y", value).apply()

    // Layered Color Enhance Overlay (capped total alpha <= 32% for HyperOS Android 12+ touch safety)
    var colorEnabled: Boolean
        get() = prefs.getBoolean("color_enabled", false)
        set(value) = prefs.edit().putBoolean("color_enabled", value).apply()

    var colorPreset: Int
        get() = prefs.getInt("color_preset", ColorPreset.CODM_PRO.id)
        set(value) = prefs.edit().putInt("color_preset", value).apply()

    var colorIntensity: Int
        get() = prefs.getInt("color_intensity", 10)
        set(value) = prefs.edit().putInt("color_intensity", value.coerceIn(0, 24)).apply()

    var shadowLift: Int
        get() = prefs.getInt("shadow_lift", 8)
        set(value) = prefs.edit().putInt("shadow_lift", value.coerceIn(0, 18)).apply()

    var vignetteEnabled: Boolean
        get() = prefs.getBoolean("vignette_enabled", true)
        set(value) = prefs.edit().putBoolean("vignette_enabled", value).apply()

    var customR: Int
        get() = prefs.getInt("custom_r", 0)
        set(value) = prefs.edit().putInt("custom_r", value.coerceIn(0, 255)).apply()

    var customG: Int
        get() = prefs.getInt("custom_g", 229)
        set(value) = prefs.edit().putInt("custom_g", value.coerceIn(0, 255)).apply()

    var customB: Int
        get() = prefs.getInt("custom_b", 255)
        set(value) = prefs.edit().putInt("custom_b", value.coerceIn(0, 255)).apply()

    // Performance mode toggle (Balanced / Performance / Wild Boost)
    var performanceMode: Int
        get() = prefs.getInt("perf_mode", 1) // 0=Balanced, 1=Performance, 2=Turbo
        set(value) = prefs.edit().putInt("perf_mode", value.coerceIn(0, 2)).apply()

    // Floating HUD & Timer
    var fpsHudEnabled: Boolean
        get() = prefs.getBoolean("fps_hud_enabled", true)
        set(value) = prefs.edit().putBoolean("fps_hud_enabled", value).apply()

    var timerHudEnabled: Boolean
        get() = prefs.getBoolean("timer_hud_enabled", false)
        set(value) = prefs.edit().putBoolean("timer_hud_enabled", value).apply()

    var showRamInHud: Boolean
        get() = prefs.getBoolean("hud_ram", true)
        set(value) = prefs.edit().putBoolean("hud_ram", value).apply()

    var showTempInHud: Boolean
        get() = prefs.getBoolean("hud_temp", true)
        set(value) = prefs.edit().putBoolean("hud_temp", value).apply()

    var showPingInHud: Boolean
        get() = prefs.getBoolean("hud_ping", true)
        set(value) = prefs.edit().putBoolean("hud_ping", value).apply()

    // Optimization Toggles
    var autoDndOnLaunch: Boolean
        get() = prefs.getBoolean("auto_dnd", false)
        set(value) = prefs.edit().putBoolean("auto_dnd", value).apply()

    // Voice Changer Settings
    var voicePreset: Int
        get() = prefs.getInt("voice_preset", VoicePreset.GIRL.id)
        set(value) = prefs.edit().putInt("voice_preset", value).apply()

    var voicePitchFine: Int
        get() = prefs.getInt("voice_pitch_fine", 0) // -40 to +40 %
        set(value) = prefs.edit().putInt("voice_pitch_fine", value.coerceIn(-40, 40)).apply()

    var voiceEchoFine: Int
        get() = prefs.getInt("voice_echo_fine", 0) // 0 to 55 %
        set(value) = prefs.edit().putInt("voice_echo_fine", value.coerceIn(0, 55)).apply()

    var noiseGateEnabled: Boolean
        get() = prefs.getBoolean("noise_gate", true)
        set(value) = prefs.edit().putBoolean("noise_gate", value).apply()

    // Pinned Games
    var pinnedPackages: Set<String>
        get() = prefs.getStringSet("pinned_games", emptySet())?.toSet() ?: emptySet()
        set(value) = prefs.edit().putStringSet("pinned_games", value).apply()

    fun applyColorPresetDefaults(preset: ColorPreset) {
        colorPreset = preset.id
        if (preset == ColorPreset.OFF) {
            colorEnabled = false
        } else {
            colorEnabled = true
            if (preset != ColorPreset.CUSTOM) {
                colorIntensity = preset.defaultIntensity
                shadowLift = preset.defaultShadowLift
                vignetteEnabled = preset.defaultVignette
            }
        }
    }

    fun resolvedFilterColor(): Int {
        if (!colorEnabled) return Color.TRANSPARENT
        val preset = ColorPreset.fromId(colorPreset)
        if (preset == ColorPreset.OFF) return Color.TRANSPARENT
        val r = if (preset == ColorPreset.CUSTOM) customR else preset.r
        val g = if (preset == ColorPreset.CUSTOM) customG else preset.g
        val b = if (preset == ColorPreset.CUSTOM) customB else preset.b
        val alphaPct = colorIntensity.coerceIn(0, 24)
        val alpha = (alphaPct * 255 / 100).coerceIn(0, 62)
        return Color.argb(alpha, r, g, b)
    }

    fun resolvedShadowLiftColor(): Int {
        if (!colorEnabled) return Color.TRANSPARENT
        val preset = ColorPreset.fromId(colorPreset)
        if (preset == ColorPreset.OFF || shadowLift <= 0) return Color.TRANSPARENT
        // Combined tint + lift kept safely below ~30% opacity to avoid Android 12+ touch blocking
        val maxLift = (30 - colorIntensity).coerceIn(0, 18)
        val alphaPct = shadowLift.coerceAtMost(maxLift)
        val alpha = (alphaPct * 255 / 100).coerceIn(0, 46)
        return Color.argb(alpha, 255, 250, 238)
    }
}
