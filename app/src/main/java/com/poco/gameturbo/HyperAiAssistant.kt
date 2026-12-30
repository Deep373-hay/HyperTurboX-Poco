package com.poco.gameturbo

import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class AiActionResult(
    val reply: String,
    val appliedChanges: List<String>,
    val triggerBoost: Boolean = false,
    val toggleDnd: Boolean? = null,
    val startOverlay: Boolean? = null,
    val openTab: String? = null
)

/**
 * Fixed & upgraded Dual-Mode AI Command Engine:
 * - Uses word-boundary matching so "off" NEVER falsely matches "ff" and "bright" NEVER matches "br"!
 * - Supports English, Bengali & Banglish commands offline with instant execution.
 * - Optional BYO Gemini API key (tries gemini-2.5-flash then gemini-2.0-flash with clear error reporting).
 */
object HyperAiAssistant {

    fun executeCommand(
        rawQuery: String,
        prefs: GameTurboPrefs,
        onDone: (AiActionResult) -> Unit
    ) {
        val query = rawQuery.trim()
        if (query.isEmpty()) {
            onDone(
                AiActionResult(
                    "একটি কমান্ড লিখুন! যেমন:\n• CODM dark map enemy spot\n• red dot aim on\n• aim off / color off\n• phone gorom ho6e\n• gold theme + more glass\n• goku / madara / hinata voice",
                    emptyList()
                )
            )
            return
        }

        val apiKey = prefs.geminiApiKey.trim()
        if (apiKey.isNotEmpty()) {
            Thread {
                val (remote, errMsg) = tryGeminiCommand(query, apiKey, prefs)
                if (remote != null) {
                    onDone(remote)
                } else {
                    val local = runLocalParser(query, prefs)
                    val note = errMsg ?: "Cloud AI busy"
                    onDone(local.copy(reply = "⚠ ($note — Smart Local AI চালু)\n${local.reply}"))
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
        val q = query.lowercase().replace(Regex("\\s+"), " ").trim()
        val changes = mutableListOf<String>()
        var triggerBoost = false
        var toggleDnd: Boolean? = null
        var startOverlay: Boolean? = null
        var openTab: String? = null

        // Global Reset / All Off
        if (hasPhrase(q, "all off", "sob bondho", "reset all", "stop overlay", "overlay off")) {
            prefs.crosshairEnabled = false
            prefs.colorEnabled = false
            prefs.fpsHudEnabled = false
            prefs.timerHudEnabled = false
            startOverlay = false
            toggleDnd = false
            changes.add("Overlay, Crosshair, Color, HUD, Timer & DND → OFF")
            return AiActionResult(
                reply = "✅ সব ওভারলে ও ফিল্টার বন্ধ করা হয়েছে।",
                appliedChanges = changes,
                toggleDnd = false,
                startOverlay = false
            )
        }

        // Overlay ON
        if (hasPhrase(q, "overlay on", "start overlay", "turbo on", "game turbo on", "sidebar on")) {
            startOverlay = true
            changes.add("Floating Game Turbo Overlay → ON")
        }

        // --- Game & Scenario Smart Profiles (Word-boundary safe! "off" won't match "ff"!) ---
        val isGameScenario = hasWord(q, "codm", "cod", "bgmi", "pubg", "ff", "br", "rank", "ranked", "valorant", "mlbb", "ml", "genshin") ||
            hasPhrase(q, "call of duty", "free fire", "dark map", "night map", "enemy spot")
        if (isGameScenario) {
            if (hasWord(q, "dark", "night", "ondhokar", "shadow", "enemy", "spot", "camp", "camper")) {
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
            startOverlay = true
            changes.add("Performance → Turbo Boost + RAM Clean")
            changes.add("Overlay, Crosshair, FPS HUD & DND → ON")
        }

        // --- Heating / Battery Save ---
        if (hasWord(q, "heat", "heating", "hot", "gorom", "battery", "save", "thanda", "charge", "cool")) {
            prefs.performanceMode = 0
            prefs.colorEnabled = false
            prefs.vignetteEnabled = false
            prefs.fpsHudEnabled = true
            prefs.showTempInHud = true
            triggerBoost = true
            changes.add("Mode → Balanced (কম গরম ও ব্যাটারি সেভ)")
            changes.add("Color Overlay → OFF, Temp HUD → ON")
        }

        // --- Explicit Color Off / Presets ---
        if (hasPhrase(q, "color off", "colour off", "filter off", "tint off", "normal display", "color bondho")) {
            prefs.applyColorPresetDefaults(ColorPreset.OFF)
            changes.add("Color Enhance → OFF")
        } else {
            when {
                hasWord(q, "vivid", "bright", "colorful", "pop") || hasPhrase(q, "color barao", "colour barao", "color on", "colour on", "enhance color") -> {
                    prefs.applyColorPresetDefaults(ColorPreset.VIVID)
                    startOverlay = true
                    changes.add("Color Enhance → Vivid Pop (ON)")
                }
                hasWord(q, "shadow", "ondhokar", "visibility") -> {
                    prefs.applyColorPresetDefaults(ColorPreset.SHADOW_LIFT)
                    prefs.shadowLift = 15
                    startOverlay = true
                    changes.add("Color Enhance → Shadow Lift 15% (ON)")
                }
                hasWord(q, "amoled", "punch", "contrast") -> {
                    prefs.applyColorPresetDefaults(ColorPreset.AMOLED_PUNCH)
                    startOverlay = true
                    changes.add("Color Enhance → AMOLED Pro (ON)")
                }
                hasWord(q, "warm", "chokh", "rat", "raat") || hasPhrase(q, "eye care", "blue light") -> {
                    prefs.applyColorPresetDefaults(ColorPreset.WARM_CARE)
                    startOverlay = true
                    changes.add("Color Enhance → Eye Care Warm (ON)")
                }
                hasWord(q, "tactical", "night vision") -> {
                    prefs.applyColorPresetDefaults(ColorPreset.TACTICAL)
                    startOverlay = true
                    changes.add("Color Enhance → Night Tactical (ON)")
                }
                hasWord(q, "crisp", "day", "din", "sun", "ice") -> {
                    prefs.applyColorPresetDefaults(ColorPreset.COOL_CRISP)
                    startOverlay = true
                    changes.add("Color Enhance → Cool Crisp (ON)")
                }
            }
        }

        // --- Crosshair / Aim Reticle ---
        if (hasPhrase(q, "aim off", "crosshair off", "reticle off", "aim bondho", "crosshair bondho")) {
            prefs.crosshairEnabled = false
            changes.add("Crosshair → OFF")
        } else if (hasWord(q, "aim", "crosshair", "reticle", "dot", "sniper", "circle", "plus", "bracket", "scope") || hasPhrase(q, "t-aim", "t shape")) {
            prefs.crosshairEnabled = true
            startOverlay = true
            when {
                hasWord(q, "dot") -> { prefs.crosshairStyle = CrosshairStyle.DOT.id; changes.add("Aim → Dot (ON)") }
                hasWord(q, "circle") -> { prefs.crosshairStyle = CrosshairStyle.CIRCLE_DOT.id; changes.add("Aim → Circle (ON)") }
                hasWord(q, "plus") -> { prefs.crosshairStyle = CrosshairStyle.PLUS.id; changes.add("Aim → Plus (ON)") }
                hasWord(q, "bracket", "sniper", "scope") -> { prefs.crosshairStyle = CrosshairStyle.SNIPER.id; changes.add("Aim → Sniper Bracket (ON)") }
                hasPhrase(q, "t-aim", "t shape") -> { prefs.crosshairStyle = CrosshairStyle.T_SHAPE.id; changes.add("Aim → T-Aim (ON)") }
                else -> changes.add("Crosshair Overlay → ON")
            }
            when {
                hasWord(q, "red", "lal") -> { prefs.crosshairColor = Color.parseColor("#FF2E63"); changes.add("Aim Color → Red") }
                hasWord(q, "cyan", "blue", "neel") -> { prefs.crosshairColor = Color.parseColor("#00E5FF"); changes.add("Aim Color → Cyan") }
                hasWord(q, "yellow", "gold", "holud") -> { prefs.crosshairColor = Color.parseColor("#FFD52E"); changes.add("Aim Color → Gold") }
                hasWord(q, "white", "sada") -> { prefs.crosshairColor = Color.parseColor("#FFFFFF"); changes.add("Aim Color → White") }
                hasWord(q, "green", "sobuj") -> { prefs.crosshairColor = Color.parseColor("#00E676"); changes.add("Aim Color → Green") }
            }
            if (hasWord(q, "small", "choto", "tiny")) { prefs.crosshairSizeDp = 16; changes.add("Aim Size → 16dp") }
            if (hasWord(q, "big", "large", "boro")) { prefs.crosshairSizeDp = 34; changes.add("Aim Size → 34dp") }
        }

        // --- Anime / Voice Presets ---
        when {
            hasWord(q, "goku", "ssj") -> { prefs.voicePreset = VoicePreset.GOKU.id; openTab = "voice"; changes.add("Voice → Goku (SSJ)") }
            hasWord(q, "naruto") -> { prefs.voicePreset = VoicePreset.NARUTO.id; openTab = "voice"; changes.add("Voice → Naruto") }
            hasWord(q, "jinwoo", "sung", "monarch") -> { prefs.voicePreset = VoicePreset.JINWOO.id; openTab = "voice"; changes.add("Voice → Sung Jinwoo") }
            hasWord(q, "madara", "uchiha") -> { prefs.voicePreset = VoicePreset.MADARA.id; openTab = "voice"; changes.add("Voice → Madara") }
            hasWord(q, "itachi") -> { prefs.voicePreset = VoicePreset.ITACHI.id; openTab = "voice"; changes.add("Voice → Itachi") }
            hasWord(q, "alya") -> { prefs.voicePreset = VoicePreset.ALYA.id; openTab = "voice"; changes.add("Voice → Alya") }
            hasWord(q, "hinata") -> { prefs.voicePreset = VoicePreset.HINATA.id; openTab = "voice"; changes.add("Voice → Hinata") }
            hasPhrase(q, "original voice", "normal voice", "real voice") -> {
                prefs.voicePreset = VoicePreset.ORIGINAL.id; openTab = "voice"; changes.add("Voice → Original")
            }
            hasWord(q, "voice") && !hasPhrase(q, "no echo") -> {
                openTab = "voice"; changes.add("Voice Studio খোলা হয়েছে")
            }
        }
        if (hasPhrase(q, "no echo", "clear voice", "echo off", "zero echo", "kotha clear")) {
            prefs.voiceEchoFine = 0
            prefs.noiseGateEnabled = true
            changes.add("Voice → Echo 0% + Noise Gate ON")
        }

        // --- Theme & Glass Customization ---
        when {
            hasPhrase(q, "gold theme", "yellow theme", "poco theme") || (hasWord(q, "gold") && hasWord(q, "theme", "glass")) -> {
                prefs.themeAccentHex = "#FFD52E"; changes.add("Theme → Gold")
            }
            hasPhrase(q, "red theme", "crimson theme", "itachi theme", "madara theme") || hasWord(q, "crimson") -> {
                prefs.themeAccentHex = "#FF3D57"; changes.add("Theme → Crimson")
            }
            hasPhrase(q, "purple theme", "violet theme", "jinwoo theme") -> {
                prefs.themeAccentHex = "#9C6BFF"; changes.add("Theme → Shadow Violet")
            }
            hasPhrase(q, "green theme", "emerald theme") -> {
                prefs.themeAccentHex = "#00E676"; changes.add("Theme → Emerald")
            }
            hasPhrase(q, "cyan theme", "blue theme", "ice theme") -> {
                prefs.themeAccentHex = "#00E5FF"; changes.add("Theme → Cyan")
            }
        }
        if (hasPhrase(q, "right side", "dan dik", "right edge", "dan pase")) {
            prefs.overlayOnRight = true
            changes.add("Slide Handle → ডান পাশে (Right)")
        } else if (hasPhrase(q, "left side", "bam dik", "left edge", "bam pase")) {
            prefs.overlayOnRight = false
            changes.add("Slide Handle → বাম পাশে (Left)")
        }
        if (hasWord(q, "glass", "glassy", "transparent", "aurora") && !hasPhrase(q, "less transparent", "dark panel")) {
            prefs.overlayPanelAlpha = 50
            prefs.glassGlowPercent = 96
            changes.add("Glass Effect → Ultra Transparent + Max Glow (96%)")
        } else if (hasPhrase(q, "dark panel", "less transparent", "solid")) {
            prefs.overlayPanelAlpha = 86
            prefs.glassGlowPercent = 45
            changes.add("Glass → High Contrast Dark Glass")
        }

        // --- Boost / Lag / DND / HUD / Timer ---
        if (hasWord(q, "boost", "lag", "slow", "ram", "clean", "fast", "fps", "smooth", "optimize")) {
            triggerBoost = true
            prefs.performanceMode = 2
            changes.add("Turbo Boost → RAM Clean + Performance Mode")
        }
        if (hasPhrase(q, "dnd on", "mute call", "call bondho") || hasWord(q, "silent")) {
            toggleDnd = true; changes.add("DND → ON")
        } else if (hasPhrase(q, "dnd off", "unmute")) {
            toggleDnd = false; changes.add("DND → OFF")
        }
        if (hasPhrase(q, "timer on", "start timer")) {
            prefs.timerHudEnabled = true; startOverlay = true; changes.add("Match Timer → ON")
        } else if (hasPhrase(q, "timer off", "stop timer")) {
            prefs.timerHudEnabled = false; changes.add("Match Timer → OFF")
        }
        if (hasPhrase(q, "hud off", "hide fps", "fps off")) {
            prefs.fpsHudEnabled = false; changes.add("FPS HUD → OFF")
        } else if (hasPhrase(q, "hud on", "show fps", "fps on")) {
            prefs.fpsHudEnabled = true; startOverlay = true; changes.add("FPS HUD → ON")
        }

        return if (changes.isEmpty()) {
            AiActionResult(
                reply = "একটু স্পষ্ট লিখুন! উদাহরণ:\n• \"CODM dark map enemy spot\"\n• \"Red dot aim on\" বা \"Aim off\"\n• \"Color off\" বা \"Vivid bright\"\n• \"Phone gorom ho6e battery save\"\n• \"Gold theme + more glass\"\n• \"Madara voice clear no echo\"",
                appliedChanges = emptyList()
            )
        } else {
            AiActionResult(
                reply = "✅ হয়ে গেছে! ${changes.size}টি সেটিং সাথে সাথে আপডেট করেছি।",
                appliedChanges = changes,
                triggerBoost = triggerBoost,
                toggleDnd = toggleDnd,
                startOverlay = startOverlay,
                openTab = openTab
            )
        }
    }

    private fun tryGeminiCommand(
        query: String,
        apiKey: String,
        prefs: GameTurboPrefs
    ): Pair<AiActionResult?, String?> {
        val models = listOf("gemini-2.5-flash", "gemini-2.0-flash")
        var lastError: String? = null
        for (model in models) {
            var conn: HttpURLConnection? = null
            try {
                val endpoint =
                    "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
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
                      "glass_glow": null or 15..100,
                      "overlay_on_right": null or bool,
                      "overlay_alpha": null or 45..92,
                      "start_overlay": null or bool,
                      "hud_enabled": null or bool,
                      "timer_enabled": null or bool,
                      "perf_mode": null or 0/1/2,
                      "boost_ram": false,
                      "dnd": null or bool,
                      "open_tab": null or one of ["games","aim","color","voice","setup"]
                    }
                """.trimIndent()

                val body = JSONObject().put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put(
                            "parts",
                            JSONArray().put(JSONObject().put("text", "$sysPrompt\n\nUser request: $query"))
                        )
                    )
                )

                conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 9000
                    readTimeout = 14000
                    setRequestProperty("Content-Type", "application/json")
                }
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                if (code !in 200..299) {
                    lastError = "HTTP $code ($model)"
                    if (code == 400 || code == 401 || code == 403) {
                        return Pair(null, "Gemini Key ভুল/অনুমোদিত নয় (HTTP $code)")
                    }
                    continue
                }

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
                    ColorPreset.entries.firstOrNull { it.name == cmd.optString("color_preset") }?.let {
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
                if (!cmd.isNull("glass_glow")) {
                    val g = cmd.optInt("glass_glow").coerceIn(15, 100)
                    prefs.glassGlowPercent = g
                    changes.add("Glass Glow → $g%")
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

                return Pair(
                    AiActionResult(
                        reply = cmd.optString("reply", "✅ AI দিয়ে সেটিংস আপডেট করেছি!"),
                        appliedChanges = changes,
                        triggerBoost = cmd.optBoolean("boost_ram", false),
                        toggleDnd = if (cmd.isNull("dnd")) null else cmd.optBoolean("dnd"),
                        startOverlay = if (cmd.isNull("start_overlay")) null else cmd.optBoolean("start_overlay"),
                        openTab = if (cmd.isNull("open_tab")) null else cmd.optString("open_tab")
                    ),
                    null
                )
            } catch (e: Exception) {
                lastError = e.message ?: "Network error"
            } finally {
                conn?.disconnect()
            }
        }
        return Pair(null, lastError ?: "Cloud AI ব্যস্ত")
    }

    private fun hasWord(text: String, vararg words: String): Boolean {
        return words.any { w ->
            Regex("(?<![a-z0-9])${Regex.escape(w)}(?![a-z0-9])").containsMatchIn(text)
        }
    }

    private fun hasPhrase(text: String, vararg phrases: String): Boolean =
        phrases.any { text.contains(it) }
}
