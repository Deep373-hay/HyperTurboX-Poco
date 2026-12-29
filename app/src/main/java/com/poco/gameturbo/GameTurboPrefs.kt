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

/**
 * Anime Character Hindi Vocal Profiles (Studio Biquad 3-Band EQ + Compressor + Crisp ~18ms Pitch Shifter).
 * All presets have ZERO echo so Hindi/Bengali words sound sharp and clear.
 */
enum class VoicePreset(
    val id: Int,
    val label: String,
    val tag: String,
    val subtitle: String,
    val accentHex: String,
    val pitchFactor: Float,
    val lowGainDb: Float,      // 180Hz low shelf
    val midFreqHz: Float,      // presence peak center
    val midGainDb: Float,      // vocal clarity / character punch
    val highGainDb: Float,     // 4800Hz air/brightness shelf
    val gritDrive: Float = 0f, // subtle vocal edge/rasp
    val compRatio: Float = 2.4f,
    val outputGain: Float = 1.15f
) {
    ORIGINAL(
        id = 0, label = "Original", tag = "REAL", subtitle = "আসল ক্লিয়ার ভয়েস",
        accentHex = "#CBD5E1", pitchFactor = 1.00f,
        lowGainDb = 0f, midFreqHz = 2200f, midGainDb = 2.0f, highGainDb = 1.5f,
        compRatio = 1.8f, outputGain = 1.08f
    ),
    GOKU(
        id = 1, label = "Goku", tag = "SSJ", subtitle = "এনার্জেটিক হিরো টোন",
        accentHex = "#FF9E00", pitchFactor = 1.11f,
        lowGainDb = 1.5f, midFreqHz = 2100f, midGainDb = 5.5f, highGainDb = 3.2f,
        gritDrive = 0.08f, compRatio = 3.0f, outputGain = 1.24f
    ),
    NARUTO(
        id = 2, label = "Naruto", tag = "9TL", subtitle = "স্পিডি ইয়ুথ র‍্যাস্প",
        accentHex = "#FF6D00", pitchFactor = 1.24f,
        lowGainDb = -1.8f, midFreqHz = 2500f, midGainDb = 5.0f, highGainDb = 4.0f,
        gritDrive = 0.14f, compRatio = 3.2f, outputGain = 1.24f
    ),
    JINWOO(
        id = 3, label = "Sung Jinwoo", tag = "SHW", subtitle = "কোল্ড ডিপ মনার্ক",
        accentHex = "#9C6BFF", pitchFactor = 0.83f,
        lowGainDb = 4.5f, midFreqHz = 1850f, midGainDb = 3.5f, highGainDb = 2.2f,
        gritDrive = 0.04f, compRatio = 2.8f, outputGain = 1.22f
    ),
    MADARA(
        id = 4, label = "Madara", tag = "UCH", subtitle = "হেভি ডিপ ভিলেন",
        accentHex = "#FF3D57", pitchFactor = 0.72f,
        lowGainDb = 6.5f, midFreqHz = 1650f, midGainDb = 4.2f, highGainDb = 1.8f,
        gritDrive = 0.11f, compRatio = 3.4f, outputGain = 1.32f
    ),
    ITACHI(
        id = 5, label = "Itachi", tag = "MNG", subtitle = "কাম লো ব্যারিটোন",
        accentHex = "#E53935", pitchFactor = 0.80f,
        lowGainDb = 4.0f, midFreqHz = 1750f, midGainDb = 2.8f, highGainDb = 1.2f,
        gritDrive = 0.0f, compRatio = 2.5f, outputGain = 1.18f
    ),
    ALYA(
        id = 6, label = "Alya", tag = "ICE", subtitle = "ব্রাইট কিউট গার্ল",
        accentHex = "#64D2FF", pitchFactor = 1.46f,
        lowGainDb = -4.5f, midFreqHz = 2900f, midGainDb = 4.5f, highGainDb = 5.0f,
        gritDrive = 0.0f, compRatio = 2.6f, outputGain = 1.25f
    ),
    HINATA(
        id = 7, label = "Hinata", tag = "BYK", subtitle = "সফট জেন্টল গার্ল",
        accentHex = "#D8B4FE", pitchFactor = 1.34f,
        lowGainDb = -3.2f, midFreqHz = 2600f, midGainDb = 2.8f, highGainDb = 4.4f,
        gritDrive = 0.0f, compRatio = 2.2f, outputGain = 1.20f
    );

    companion object {
        fun fromId(id: Int): VoicePreset = entries.firstOrNull { it.id == id } ?: GOKU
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

    // Layered Color Enhance Overlay (capped total alpha <= 30% for HyperOS touch safety)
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

    var performanceMode: Int
        get() = prefs.getInt("perf_mode", 1)
        set(value) = prefs.edit().putInt("perf_mode", value.coerceIn(0, 2)).apply()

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

    var autoDndOnLaunch: Boolean
        get() = prefs.getBoolean("auto_dnd", false)
        set(value) = prefs.edit().putBoolean("auto_dnd", value).apply()

    // Anime Voice Changer Settings
    var voicePreset: Int
        get() = prefs.getInt("voice_preset_v3", VoicePreset.GOKU.id)
        set(value) = prefs.edit().putInt("voice_preset_v3", value).apply()

    var voicePitchFine: Int
        get() = prefs.getInt("voice_pitch_fine", 0)
        set(value) = prefs.edit().putInt("voice_pitch_fine", value.coerceIn(-35, 35)).apply()

    var voiceEchoFine: Int
        get() = prefs.getInt("voice_echo_fine_v3", 0) // defaults strictly to 0% (crystal clear!)
        set(value) = prefs.edit().putInt("voice_echo_fine_v3", value.coerceIn(0, 45)).apply()

    var noiseGateEnabled: Boolean
        get() = prefs.getBoolean("noise_gate", true)
        set(value) = prefs.edit().putBoolean("noise_gate", value).apply()

    // AI Zero-Shot Voice Conversion (Seed-VC)
    var aiServerUrl: String
        get() = prefs.getString("ai_server_url", SeedVcClient.DEFAULT_SPACE_URL) ?: SeedVcClient.DEFAULT_SPACE_URL
        set(value) = prefs.edit().putString("ai_server_url", value.trim()).apply()

    var aiUseV2Style: Boolean
        get() = prefs.getBoolean("ai_use_v2_style", true)
        set(value) = prefs.edit().putBoolean("ai_use_v2_style", value).apply()

    var aiSteps: Int
        get() = prefs.getInt("ai_steps", 20)
        set(value) = prefs.edit().putInt("ai_steps", value.coerceIn(8, 35)).apply()

    var aiPitchShift: Int
        get() = prefs.getInt("ai_pitch_shift", 0)
        set(value) = prefs.edit().putInt("ai_pitch_shift", value.coerceIn(-12, 12)).apply()

    // Smart AI Assistant (optional BYO Gemini API key stored privately on device)
    var geminiApiKey: String
        get() = prefs.getString("gemini_api_key", "") ?: ""
        set(value) = prefs.edit().putString("gemini_api_key", value.trim()).apply()

    // Full Theme & Liquid Glass Customization
    var themeAccentHex: String
        get() = prefs.getString("theme_accent_hex", "#00E5FF") ?: "#00E5FF"
        set(value) = prefs.edit().putString("theme_accent_hex", value).apply()

    var glassGlowPercent: Int
        get() = prefs.getInt("glass_glow_pct", 70)
        set(value) = prefs.edit().putInt("glass_glow_pct", value.coerceIn(15, 100)).apply()

    // Floating Overlay Customization
    var overlayOnRight: Boolean
        get() = prefs.getBoolean("overlay_on_right", false)
        set(value) = prefs.edit().putBoolean("overlay_on_right", value).apply()

    var overlayPanelAlpha: Int
        get() = prefs.getInt("overlay_panel_alpha", 70) // 45..92%
        set(value) = prefs.edit().putInt("overlay_panel_alpha", value.coerceIn(45, 92)).apply()

    var handleWidthDp: Int
        get() = prefs.getInt("handle_width_dp", 7)
        set(value) = prefs.edit().putInt("handle_width_dp", value.coerceIn(4, 14)).apply()

    var handleAlphaPercent: Int
        get() = prefs.getInt("handle_alpha_pct", 60)
        set(value) = prefs.edit().putInt("handle_alpha_pct", value.coerceIn(25, 100)).apply()

    // User-created custom Voice Studio profiles (JSON)
    var customVoiceName: String
        get() = prefs.getString("custom_voice_name", "My Custom Voice") ?: "My Custom Voice"
        set(value) = prefs.edit().putString("custom_voice_name", value.trim().ifEmpty { "My Custom Voice" }).apply()

    var customVoicePitch: Int
        get() = prefs.getInt("custom_voice_pitch", 100) // 55..195 (%)
        set(value) = prefs.edit().putInt("custom_voice_pitch", value.coerceIn(55, 195)).apply()

    var customVoiceBassDb: Int
        get() = prefs.getInt("custom_voice_bass", 0) // -8..+8 dB
        set(value) = prefs.edit().putInt("custom_voice_bass", value.coerceIn(-8, 8)).apply()

    var customVoiceMidDb: Int
        get() = prefs.getInt("custom_voice_mid", 2) // -6..+8 dB
        set(value) = prefs.edit().putInt("custom_voice_mid", value.coerceIn(-6, 8)).apply()

    var customVoiceHighDb: Int
        get() = prefs.getInt("custom_voice_high", 2) // -6..+8 dB
        set(value) = prefs.edit().putInt("custom_voice_high", value.coerceIn(-6, 8)).apply()

    var useCustomVoice: Boolean
        get() = prefs.getBoolean("use_custom_voice", false)
        set(value) = prefs.edit().putBoolean("use_custom_voice", value).apply()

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
        val maxLift = (30 - colorIntensity).coerceIn(0, 18)
        val alphaPct = shadowLift.coerceAtMost(maxLift)
        val alpha = (alphaPct * 255 / 100).coerceIn(0, 46)
        return Color.argb(alpha, 255, 250, 238)
    }
}
