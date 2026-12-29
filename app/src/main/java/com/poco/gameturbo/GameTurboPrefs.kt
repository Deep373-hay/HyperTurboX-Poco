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
    val subtitle: String,
    val r: Int,
    val g: Int,
    val b: Int,
    val defaultIntensity: Int
) {
    OFF(0, "Off", "স্বাভাবিক ডিসপ্লে", 0, 0, 0, 0),
    VIVID(1, "Vivid Pop", "ব্রাইট ও রঙিন ক্ল্যারিটি", 255, 220, 140, 10),
    ENEMY_SPOT(2, "Enemy Spot", "অন্ধকার কোণা স্পষ্ট করে", 255, 195, 65, 16),
    COOL_CRISP(3, "Cool Crisp", "দিনের আলোয় শার্প ভিউ", 100, 210, 255, 12),
    WARM_NIGHT(4, "Eye Care", "রাতের জন্য আরামদায়ক", 255, 145, 50, 18),
    NIGHT_VISION(5, "Tactical", "নাইট ভিশন সবুজ টিন্ট", 40, 255, 120, 14),
    CUSTOM(6, "Custom RGB", "নিজের মতো কালার সেট করুন", 0, 229, 255, 14);

    companion object {
        fun fromId(id: Int): ColorPreset = entries.firstOrNull { it.id == id } ?: OFF
    }
}

enum class VoicePreset(
    val id: Int,
    val label: String,
    val subtitle: String,
    val pitchFactor: Float,
    val ringModHz: Float,
    val echoMix: Float,
    val overdrive: Float,
    val wobbleHz: Float,
    val radioFilter: Boolean
) {
    NORMAL(0, "Normal", "আসল ভয়েস", 1.0f, 0f, 0f, 0f, 0f, false),
    GIRL(1, "Girl / High", "চিকন / ফিমেল টোন", 1.48f, 0f, 0.05f, 0f, 0f, false),
    DEEP(2, "Deep Bass", "ভারী গম্ভীর ভয়েস", 0.72f, 0f, 0.12f, 0.1f, 0f, false),
    ROBOT(3, "Robot", "সাইবর্গ মেটালিক", 0.96f, 58f, 0.18f, 0.2f, 0f, false),
    CHIPMUNK(4, "Chipmunk", "কার্টুন / হিলিয়াম", 1.85f, 0f, 0f, 0f, 0f, false),
    MONSTER(5, "Monster", "ডেমন / বস ভয়েস", 0.58f, 22f, 0.32f, 0.45f, 0f, false),
    ALIEN(6, "Alien", "সায়েন্স-ফিকশন ভয়েস", 1.18f, 36f, 0.28f, 0.1f, 5.5f, false),
    RADIO(7, "Walkie-Talkie", "স্কোয়াড রেডিও কমস", 1.0f, 0f, 0.04f, 0.38f, 0f, true),
    CAVE(8, "Cave Echo", "বড় ইকো ইফেক্ট", 0.95f, 0f, 0.55f, 0f, 0f, false);

    companion object {
        fun fromId(id: Int): VoicePreset = entries.firstOrNull { it.id == id } ?: NORMAL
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

    // Color Enhancement Overlay (capped at 32% opacity so HyperOS Android 12+ never blocks game touches)
    var colorEnabled: Boolean
        get() = prefs.getBoolean("color_enabled", false)
        set(value) = prefs.edit().putBoolean("color_enabled", value).apply()

    var colorPreset: Int
        get() = prefs.getInt("color_preset", ColorPreset.VIVID.id)
        set(value) = prefs.edit().putInt("color_preset", value).apply()

    var colorIntensity: Int
        get() = prefs.getInt("color_intensity", 12)
        set(value) = prefs.edit().putInt("color_intensity", value.coerceIn(0, 32)).apply()

    var customR: Int
        get() = prefs.getInt("custom_r", 0)
        set(value) = prefs.edit().putInt("custom_r", value.coerceIn(0, 255)).apply()

    var customG: Int
        get() = prefs.getInt("custom_g", 229)
        set(value) = prefs.edit().putInt("custom_g", value.coerceIn(0, 255)).apply()

    var customB: Int
        get() = prefs.getInt("custom_b", 255)
        set(value) = prefs.edit().putInt("custom_b", value.coerceIn(0, 255)).apply()

    // Floating FPS / Telemetry HUD
    var fpsHudEnabled: Boolean
        get() = prefs.getBoolean("fps_hud_enabled", true)
        set(value) = prefs.edit().putBoolean("fps_hud_enabled", value).apply()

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

    var brightnessLock: Boolean
        get() = prefs.getBoolean("brightness_lock", false)
        set(value) = prefs.edit().putBoolean("brightness_lock", value).apply()

    var gameBrightnessLevel: Int
        get() = prefs.getInt("game_brightness", 210)
        set(value) = prefs.edit().putInt("game_brightness", value.coerceIn(20, 255)).apply()

    // Voice Changer Settings
    var voicePreset: Int
        get() = prefs.getInt("voice_preset", VoicePreset.GIRL.id)
        set(value) = prefs.edit().putInt("voice_preset", value).apply()

    var voicePitchFine: Int
        get() = prefs.getInt("voice_pitch_fine", 0) // -40 to +40 %
        set(value) = prefs.edit().putInt("voice_pitch_fine", value.coerceIn(-40, 40)).apply()

    var voiceEchoFine: Int
        get() = prefs.getInt("voice_echo_fine", 0) // 0 to 65 %
        set(value) = prefs.edit().putInt("voice_echo_fine", value.coerceIn(0, 65)).apply()

    // Pinned Games
    var pinnedPackages: Set<String>
        get() = prefs.getStringSet("pinned_games", emptySet())?.toSet() ?: emptySet()
        set(value) = prefs.edit().putStringSet("pinned_games", value).apply()

    fun resolvedFilterColor(): Int {
        if (!colorEnabled) return Color.TRANSPARENT
        val preset = ColorPreset.fromId(colorPreset)
        if (preset == ColorPreset.OFF) return Color.TRANSPARENT
        val r = if (preset == ColorPreset.CUSTOM) customR else preset.r
        val g = if (preset == ColorPreset.CUSTOM) customG else preset.g
        val b = if (preset == ColorPreset.CUSTOM) customB else preset.b
        val alphaPercent = colorIntensity.coerceIn(0, 32)
        val alpha = (alphaPercent * 255 / 100).coerceIn(0, 82)
        return Color.argb(alpha, r, g, b)
    }
}
