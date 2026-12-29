package com.poco.gameturbo

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.View

/**
 * Dynamic cosmic aurora mesh background driven by user themeAccentHex & glassGlowPercent.
 * Uses native Android 12+ RenderEffect GPU blur on Poco X7 Pro HyperOS.
 */
class GlassAmbientView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var accentColor: Int = Color.parseColor("#00E5FF")
    private var glowScale: Float = 0.70f

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            setRenderEffect(RenderEffect.createBlurEffect(42f, 42f, Shader.TileMode.CLAMP))
        }
    }

    fun applyTheme(accentHex: String, glowPercent: Int) {
        accentColor = try {
            Color.parseColor(accentHex)
        } catch (_: Exception) {
            Color.parseColor("#00E5FF")
        }
        glowScale = (glowPercent.coerceIn(15, 100) / 100f)
        invalidate()
    }

    private fun withGlow(color: Int, baseAlpha: Int): Int {
        val a = (baseAlpha * glowScale).toInt().coerceIn(10, 220)
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        canvas.drawColor(Color.parseColor("#05070E"))

        // Primary user-accent aurora orb
        drawOrb(canvas, w * 0.14f, h * 0.08f, w * 0.82f, withGlow(accentColor, 130))
        // Secondary violet nebula orb
        drawOrb(canvas, w * 0.92f, h * 0.22f, w * 0.74f, withGlow(Color.parseColor("#7C3AED"), 115))
        // Mid-left warm rose glow
        drawOrb(canvas, w * 0.10f, h * 0.56f, w * 0.66f, withGlow(Color.parseColor("#FF2E88"), 82))
        // Lower-right accent echo orb
        drawOrb(canvas, w * 0.88f, h * 0.78f, w * 0.72f, withGlow(accentColor, 95))
        // Bottom emerald glow under floating dock
        drawOrb(canvas, w * 0.35f, h * 0.96f, w * 0.62f, withGlow(Color.parseColor("#00E676"), 88))

        tintPaint.color = Color.argb((28 * glowScale).toInt(), 255, 255, 255)
        canvas.drawCircle(w * 0.5f, h * 0.35f, w * 0.45f, tintPaint)
    }

    private fun drawOrb(canvas: Canvas, cx: Float, cy: Float, radius: Float, centerColor: Int) {
        orbPaint.shader = RadialGradient(
            cx,
            cy,
            radius,
            intArrayOf(centerColor, Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius, orbPaint)
    }
}
