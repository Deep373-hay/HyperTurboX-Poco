package com.poco.gameturbo

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View

/**
 * Multi-layer visual enhancement overlay (touch-safe, GPU-accelerated):
 * 1) Subtle gaming LUT color tint
 * 2) Shadow Lift luminous veil (brightens dark indoor corners in CODM/BGMI/Free Fire)
 * 3) Optional delicate radial edge vignette (makes center target pop visually)
 *
 * Total opacity is capped below HyperOS Android 12+ maximumObscuringOpacityForTouch
 * so screen touches are never blocked.
 */
class ColorEnhanceOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var tintColor: Int = Color.TRANSPARENT
    private var liftColor: Int = Color.TRANSPARENT
    private var vignetteEnabled: Boolean = false
    private var vignettePaint: Paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var lastW = 0
    private var lastH = 0

    fun applyPrefs(prefs: GameTurboPrefs) {
        tintColor = prefs.resolvedFilterColor()
        liftColor = prefs.resolvedShadowLiftColor()
        vignetteEnabled = prefs.colorEnabled &&
            ColorPreset.fromId(prefs.colorPreset) != ColorPreset.OFF &&
            prefs.vignetteEnabled
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildVignette(w, h)
    }

    private fun rebuildVignette(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        lastW = w
        lastH = h
        val cx = w / 2f
        val cy = h / 2f
        val radius = maxOf(w, h) * 0.68f
        vignettePaint.shader = RadialGradient(
            cx,
            cy,
            radius,
            intArrayOf(
                Color.TRANSPARENT,
                Color.TRANSPARENT,
                Color.argb(42, 0, 0, 0)
            ),
            floatArrayOf(0f, 0.58f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (liftColor != Color.TRANSPARENT) {
            canvas.drawColor(liftColor)
        }
        if (tintColor != Color.TRANSPARENT) {
            canvas.drawColor(tintColor)
        }
        if (vignetteEnabled && width > 0 && height > 0) {
            if (lastW != width || lastH != height) rebuildVignette(width, height)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), vignettePaint)
        }
    }
}
