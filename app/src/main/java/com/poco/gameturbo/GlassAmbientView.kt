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
 * Rich cosmic aurora mesh background that makes transparent frosted glass cards truly pop.
 * On Android 12+ (including Poco X7 Pro HyperOS), applies native GPU RenderEffect blur
 * for an ultra-smooth liquid glass aesthetic with negligible battery overhead.
 */
class GlassAmbientView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            setRenderEffect(RenderEffect.createBlurEffect(42f, 42f, Shader.TileMode.CLAMP))
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Deep luxury obsidian base
        canvas.drawColor(Color.parseColor("#05070E"))

        // Top-left electric cyan aurora orb
        drawOrb(canvas, w * 0.14f, h * 0.08f, w * 0.78f, Color.parseColor("#6600D9FF"))
        // Top-right royal violet nebula orb
        drawOrb(canvas, w * 0.92f, h * 0.22f, w * 0.72f, Color.parseColor("#627C3AED"))
        // Mid-left neon magenta-rose accent orb
        drawOrb(canvas, w * 0.10f, h * 0.54f, w * 0.66f, Color.parseColor("#44FF2E88"))
        // Lower-right warm solar gold glow
        drawOrb(canvas, w * 0.88f, h * 0.76f, w * 0.70f, Color.parseColor("#40FFB300"))
        // Bottom emerald-cyan glow under floating glass dock
        drawOrb(canvas, w * 0.35f, h * 0.96f, w * 0.62f, Color.parseColor("#4D00E676"))

        // Delicate diagonal sheen veil for liquid crystal depth
        tintPaint.color = Color.argb(26, 255, 255, 255)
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
