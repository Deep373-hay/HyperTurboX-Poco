package com.poco.gameturbo

import android.graphics.Color
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class AiActionResult(
    val reply: String,
    val appliedChanges: List<String>,
    val triggerBoost: Boolean = false,
    val toggleDnd: Boolean? = null,
    val openTab: String? = null
)

/**
 * Dual-mode AI Command Engine for HyperTurbo X:
 * 1) Instant offline NLP parser (supports English, Bengali & Banglish) — zero API key required!
 * 2) Optional Gemini API mode (BYO API key stored locally on-device) for complex natural-language tuning.
 */
object HyperAiAssistant {

    fun executeCommand(
        rawQuery: String,
        prefs: GameTurboPrefs,
        onDone: (AiActionResult) -> Unit
    ) {
        val query = rawQuery.trim()
        if (query.isEmpty()) {
            onDone(AiActionResult("কিছু একটা লিখুন! যেমন: 'CODM enemy spot', 'red dot aim', 'gold theme', 'phone gorom ho6e'", emptyList()))
            return
        }

        val apiKey = prefs.geminiApiKey.trim()
        if (apiKey.isNotEmpty()) {
            Thread {
                val remote = tryGeminiCommand(query, apiKey, prefs)
                if (remote != null) {
                    onDone(remote)
                } else {
                    val local = runLocalParser(query, prefs)
                    onDone(
                        local.copy(
                            reply = "(Cloud AI busy — Smart Local AI দিয়ে কাজ করেছি)\n${local.reply}"
                        )
                    )
                }
            }.apply {
                isDaemon = true
                start()
            }
        } else {
            onDone(runLocalParser(query, prefs))
        }
    }

    private fun runLocalParser(query: String, prefs: GameTurboPrefs): AiActionResult {
        val q = query.lowercase()
        val changes = mutableListOf<String>()
        var triggerBoost = false
        var toggleDnd: Boolean? = null
        var openTab: String? = null

        // --- Game & Scenario Smart Profiles ---
        if (hasAny(q, "codm", "call of duty", "bgmi", "pubg", "free fire", "ff", "br", "rank", "ranked", "night", "dark", "ondhokar")) {
            if (hasAny(q, "dark", "night", "ondhokar", "shadow", "enemy", "spot")) {
                prefs.applyColorPresetDefaults(ColorPreset.ENEMY_SPOT)
                prefs.shadowLift = 14
                changes.add("Color → Enemy Spot (Shadow Lift 14%)")
            } else {
                prefs.applyColorPresetDefaults(ColorPreset.CODM_PRO)
                changes.add("Color → CODM Crisp")
            }
            prefs.performanceMode = 2
            prefs.fpsHudEnabled = true
            prefs.crosshairEnabled = true
            triggerBoost = true
            toggleDnd = true
            changes.add("Performance → Turbo Boost + RAM Clean")
            changes.add("Crosshair → ON, FPS HUD → ON, DND → ON")
        }

        // --- Heating / Battery Save ---
        if (hasAny(q, "heat", "hot", "gorom", "battery", "save", "cool down", "thanda", "charge")) {
            prefs.performanceMode = 0
            prefs.colorEnabled = false
            prefs.vignetteEnabled = false
            prefs.fpsHudEnabled = true
            prefs.showTempInHud = true
            triggerBoost = true
            changes.add("Mode → Balanced (কম গরম ও ব্যাটারি সেভ)")
            changes.add("Color Overlay → OFF, Temp HUD → ON")
        }

        // --- Color Enhancement ---
        when {
            hasAny(q, "vivid", "bright", "color barao", "colour barao", "colorful", "pop") -> {
                prefs.applyColorPresetDefaults(ColorPreset.VIVID)
                changes.add("Color → Vivid Pop")
            }
            hasAny(q, "shadow", "ondhokar") -> {
                prefs.applyColorPresetDefaults(ColorPreset.SHADOW_LIFT)
                changes.add("Color → Shadow Lift")
            }
            hasAny(q, "amoled", "punch", "contrast") -> {
                prefs.applyColorPresetDefaults(ColorPreset.AMOLED_PUNCH)
                changes.add("Color → AMOLED Pro")
            }
            hasAny(q, "eye care", "warm", "chokh", "rat", "raat") -> {
                prefs.applyColorPresetDefaults(ColorPreset.WARM_CARE)
                changes.add("Color → Eye Care Warm")
            }
            hasAny(q, "tactical", "green filter", "night vision") -> {
                prefs.applyColorPresetDefaults(ColorPreset.TACTICAL)
                changes.add("Color → Night Tactical")
            }
            hasAny(q, "cool crisp", "day", "din", "sun", "ice") -> {
                prefs.applyColorPresetDefaults(ColorPreset.COOL_CRISP)
                changes.add("Color → Cool Crisp")
            }
            hasAny(q, "color off", "colour off", "filter off", "normal display") -> {
                prefs.applyColorPresetDefaults(ColorPreset.OFF)
                changes.add("Color Overlay → OFF")
            }
        }

        // --- Crosshair / Aim Customization ---
        if (hasAny(q, "aim off", "crosshair off", "reticle off")) {
            prefs.crosshairEnabled = false
            changes.add("Crosshair → OFF")
        } else if (hasAny(q, "aim", "crosshair", "reticle", "dot", "sniper", "circle", "plus", "bracket", "t-aim")) {
            prefs.crosshairEnabled = true
            when {
                hasAny(q, "dot") -> { prefs.crosshairStyle = CrosshairStyle.DOT.id; changes.add("Aim → Dot") }
                hasAny(q, "circle") -> { prefs.crosshairStyle = CrosshairStyle.CIRCLE_DOT.id; changes.add("Aim → Circle") }
                hasAny(q, "plus") -> { prefs.crosshairStyle = CrosshairStyle.PLUS.id; changes.add("Aim → Plus") }
                hasAny(q, "bracket", "sniper") -> { prefs.crosshairStyle = CrosshairStyle.SNIPER.id; changes.add("Aim → Sniper Bracket") }
                hasAny(q, "t-aim", "t shape") -> { prefs.crosshairStyle = CrosshairStyle.T_SHAPE.id; changes.add("Aim → T-Aim") }
                else -> changes.add("Crosshair → ON")
            }
            when {
                hasAny(q, "red", "lal") -> { prefs.crosshairColor = Color.parseColor("#FF2E63"); changes.add("Aim Color → Red") }
                hasAny(q, "cyan", "blue", "neel") -> { prefs.crosshairColor = Color.parseColor("#00E5FF"); changes.add("Aim Color → Cyan") }
                hasAny(q, "yellow", "gold", "holud") -> { prefs.crosshairColor = Color.parseColor("#FFD52E"); changes.add("Aim Color → Gold") }
                hasAny(q, "white", "sada") -> { prefs.crosshairColor = Color.parseColor("#FFFFFF"); changes.add("Aim Color → White") }
                hasAny(q, "green", "sobuj") -> { prefs.crosshairColor = Color.parseColor("#00E676"); changes.add("Aim Color → Green") }
            }
            if (hasAny(q, "small", "choto", "tiny")) { prefs.crosshairSizeDp = 16; changes.add("Aim Size → 16dp") }
            if (hasAny(q, "big", "large", "boro")) { prefs.crosshairSizeDp = 34; changes.add("Aim Size → 34dp") }
        }

        // --- Anime / Voice Presets ---
        when {
            hasAny(q, "goku") -> { prefs.voicePreset = VoicePreset.GOKU.id; openTab = "voice"; changes.add("Voice → Goku (SSJ)") }
            hasAny(q, "naruto") -> { prefs.voicePreset = VoicePreset.NARUTO.id; openTab = "voice"; changes.add("Voice → Naruto") }
            hasAny(q, "jinwoo", "sung") -> { prefs.voicePreset = VoicePreset.JINWOO.id; openTab = "voice"; changes.add("Voice → Sung Jinwoo") }
            hasAny(q, "madara") -> { prefs.voicePreset = VoicePreset.MADARA.id; openTab = "voice"; changes.add("Voice → Madara") }
            hasAny(q, "itachi") -> { prefs.voicePreset = VoicePreset.ITACHI.id; openTab = "voice"; changes.add("Voice → Itachi") }
            hasAny(q, "alya") -> { prefs.voicePreset = VoicePreset.ALYA.id; openTab = "voice"; changes.add("Voice → Alya") }
            hasAny(q, "hinata") -> { prefs.voicePreset = VoicePreset.HINATA.id; openTab = "voice"; changes.add("Voice → Hinata") }
            hasAny(q, "original voice", "normal voice", "real voice") -> {
                prefs.voicePreset = VoicePreset.ORIGINAL.id; openTab = "voice"; changes.add("Voice → Original")
            }
        }
        if (hasAny(q, "no echo", "clear voice", "echo off", "zero echo", "kotha clear")) {
            prefs.voiceEchoFine = 0
            prefs.noiseGateEnabled = true
            changes.add("Voice → Echo 0% + Noise Gate ON")
        }

        // --- Theme & Overlay Customization ---
        when {
            hasAny(q, "gold theme", "yellow theme", "poco theme") -> {
                prefs.themeAccentHex = "#FFD52E"; changes.add("Theme Accent → Gold")
            }
            hasAny(q, "red theme", "crimson", "itachi theme", "madara theme") -> {
                prefs.themeAccentHex = "#FF3D57"; changes.add("Theme Accent → Crimson")
            }
            hasAny(q, "purple theme", "violet", "jinwoo theme") -> {
                prefs.themeAccentHex = "#9C6BFF"; changes.add("Theme Accent → Shadow Violet")
            }
            hasAny(q, "green theme", "emerald", "neon green") -> {
                prefs.themeAccentHex = "#00E676"; changes.add("Theme Accent → Emerald")
            }
            hasAny(q, "cyan theme", "blue theme") -> {
                prefs.themeAccentHex = "#00E5FF"; changes.add("Theme Accent → Cyan")
            }
        }
        if (hasAny(q, "right side", "dan dik", "right edge")) {
            prefs.overlayOnRight = true
            changes.add("Slide Handle → ডান পাশে (Right)")
        } else if (hasAny(q, "left side", "bam dik", "left edge")) {
            prefs.overlayOnRight = false
            changes.add("Slide Handle → বাম পাশে (Left)")
        }
        if (hasAny(q, "more glass", "more transparent", "full glass", "beshi transparent")) {
            prefs.overlayPanelAlpha = 52
            prefs.glassGlowPercent = 90
            changes.add("Glass → Extra Transparent + High Aurora Glow")
        } else if (hasAny(q, "dark panel", "less transparent", "solid")) {
            prefs.overlayPanelAlpha = 86
            prefs.glassGlowPercent = 45
            changes.add("Glass → High Contrast Dark Glass")
        }

        // --- Boost / DND / HUD / Timer ---
        if (hasAny(q, "boost", "lag", "slow", "ram", "clean", "fast", "fps")) {
            triggerBoost = true
            prefs.performanceMode = 2
            changes.add("Turbo Boost → RAM Clean + Performance")
        }
        if (hasAny(q, "dnd on", "mute call", "call bondho", "silent")) {
            toggleDnd = true
            changes.add("DND → ON")
        } else if (hasAny(q, "dnd off", "unmute")) {
            toggleDnd = false
            changes.add("DND → OFF")
        }
        if (hasAny(q, "timer on", "start timer")) {
            prefs.timerHudEnabled = true; changes.add("Match Timer → ON")
        } else if (hasAny(q, "timer off", "stop timer")) {
            prefs.timerHudEnabled = false; changes.add("Match Timer → OFF")
        }
        if (hasAny(q, "hud off", "hide fps")) {
            prefs.fpsHudEnabled = false; changes.add("FPS HUD → OFF")
        } else if (hasAny(q, "hud on", "show fps")) {
            prefs.fpsHudEnabled = true; changes.add("FPS HUD → ON")
        }

        return if (changes.isEmpty()) {
            AiActionResult(
                reply = "আমি বুঝতে পেরেছি, তবে আরও স্পষ্ট লিখুন। উদাহরণ:\n• \"CODM dark map enemy spot\"\n• \"Phone gorom ho6e battery save\"\n• \"Red dot crosshair + gold theme\"\n• \"Overlay right side + more glass\"\n• \"Madara voice clear no echo\"",
                appliedChanges = emptyList()
            )
        } else {
            AiActionResult(
                reply = "✅ হয়ে গেছে! আপনার নির্দেশ অনুযায়ী ${changes.size}টি সেটিং অটো-অ্যাপ্লাই করেছি।",
                appliedChanges = changes,
                triggerBoost = triggerBoost,
                toggleDnd = toggleDnd,
                openTab = openTab
            )
        }
    }

    private fun tryGeminiCommand(
        query: String,
        apiKey: String,
        prefs: GameTurboPrefs
    ): AiActionResult? {
        var conn: HttpURLConnection? = null
        return try {
            val endpoint =
                "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent?key=$apiKey"
            val sysPrompt = """
                You are HyperTurbo AI inside an Android Game Turbo app. Convert the user's request (English/Bengali/Banglish/Hindi) into STRICT JSON only (no markdown fences):
                {
                  "reply": "short friendly Banglish/Bengali confirmation",
                  "color_preset": null or one of ["OFF","CODM_PRO","VIVID","SHADOW_LIFT","ENEMY_SPOT","COOL_CRISP","AMOLED_PUNCH","TACTICAL","WARM_CARE"],
                  "shadow_lift": null or 0..18,
                  "crosshair_enabled": null or bool,
                  "crosshair_style": null or one of ["DOT","PLUS","GAP_CROSS","CIRCLE_DOT","T_SHAPE","SNIPER"],
                  "crosshair_color": null or hex like "#FF2E63",
                  "voice_preset": null or one of ["ORIGINAL","GOKU","NARUTO","JINWOO","MADARA","ITACHI","ALYA","HINATA"],
                  "theme_accent": null or one of ["#00E5FF","#FFD52E","#FF3D57","#00E676","#9C6BFF","#64D2FF"],
                  "overlay_on_right": null or bool,
                  "overlay_alpha": null or 45..92,
                  "hud_enabled": null or bool,
                  "timer_enabled": null or bool,
                  "perf_mode": null or 0/1/2,
                  "boost_ram": false,
                  "dnd": null or bool,
                  "open_tab": null or one of ["games","aim","color","voice","setup"]
                }
            """.trimIndent()

            val body = JSONObject().apply {
                put(
                    "contents",
                    org.json.JSONArray().put(
                        JSONObject().put(
                            "parts",
                            org.json.JSONArray()
                                .put(JSONObject().put("text", "$sysPrompt\n\nUser request: $query"))
                        )
                    )
                )
            }

            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 10000
                readTimeout = 15000
                setRequestProperty("Content-Type", "application/json")
            }
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return null

            val resp = conn.inputStream.bufferedReader().use { it.readText() }
            val text = JSONObject(resp)
                .getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
                .trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()

            val cmd = JSONObject(text)
            val changes = mutableListOf<String>()

            if (!cmd.isNull("color_preset")) {
                val pName = cmd.optString("color_preset")
                ColorPreset.entries.firstOrNull { it.name == pName }?.let {
                    prefs.applyColorPresetDefaults(it)
                    changes.add("Color → ${it.label}")
                }
            }
            if (!cmd.isNull("shadow_lift")) {
                val sl = cmd.optInt("shadow_lift").coerceIn(0, 18)
                prefs.shadowLift = sl
                changes.add("Shadow Lift → $sl%")
            }
            if (!cmd.isNull("crosshair_enabled")) {
                val en = cmd.optBoolean("crosshair_enabled")
                prefs.crosshairEnabled = en
                changes.add("Crosshair → ${if (en) "ON" else "OFF"}")
            }
            if (!cmd.isNull("crosshair_style")) {
                CrosshairStyle.entries.firstOrNull { it.name == cmd.optString("crosshair_style") }?.let {
                    prefs.crosshairStyle = it.id
                    changes.add("Aim Style → ${it.label}")
                }
            }
            if (!cmd.isNull("crosshair_color")) {
                try {
                    val hex = cmd.optString("crosshair_color")
                    prefs.crosshairColor = Color.parseColor(hex)
                    changes.add("Aim Color → $hex")
                } catch (_: Exception) {}
            }
            if (!cmd.isNull("voice_preset")) {
                VoicePreset.entries.firstOrNull { it.name == cmd.optString("voice_preset") }?.let {
                    prefs.voicePreset = it.id
                    changes.add("Voice → ${it.label}")
                }
            }
            if (!cmd.isNull("theme_accent")) {
                val hex = cmd.optString("theme_accent")
                if (hex.startsWith("#")) {
                    prefs.themeAccentHex = hex
                    changes.add("Theme Accent → $hex")
                }
            }
            if (!cmd.isNull("overlay_on_right")) {
                val r = cmd.optBoolean("overlay_on_right")
                prefs.overlayOnRight = r
                changes.add("Handle → ${if (r) "Right" else "Left"}")
            }
            if (!cmd.isNull("overlay_alpha")) {
                val a = cmd.optInt("overlay_alpha").coerceIn(45, 92)
                prefs.overlayPanelAlpha = a
                changes.add("Glass Opacity → $a%")
            }
            if (!cmd.isNull("hud_enabled")) {
                val h = cmd.optBoolean("hud_enabled")
                prefs.fpsHudEnabled = h
                changes.add("FPS HUD → ${if (h) "ON" else "OFF"}")
            }
            if (!cmd.isNull("timer_enabled")) {
                val t = cmd.optBoolean("timer_enabled")
                prefs.timerHudEnabled = t
                changes.add("Timer → ${if (t) "ON" else "OFF"}")
            }
            if (!cmd.isNull("perf_mode")) {
                val m = cmd.optInt("perf_mode").coerceIn(0, 2)
                prefs.performanceMode = m
                changes.add("Performance Mode → $m")
            }

            AiActionResult(
                reply = cmd.optString("reply", "✅ AI দিয়ে সেটিংস আপডেট করেছি!"),
                appliedChanges = changes,
                triggerBoost = cmd.optBoolean("boost_ram", false),
                toggleDnd = if (cmd.isNull("dnd")) null else cmd.optBoolean("dnd"),
                openTab = if (cmd.isNull("open_tab")) null else cmd.optString("open_tab")
            )
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun hasAny(text: String, vararg keys: String): Boolean =
        keys.any { text.contains(it) }
}
