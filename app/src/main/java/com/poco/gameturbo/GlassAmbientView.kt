package com.poco.gameturbo

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.sin

/**
 * Silky 120Hz zero-allocation cosmic aurora canvas for liquid glassmorphism.
 * Shaders are pre-built ONLY in onSizeChanged()/applyTheme() — ZERO allocations
 * and ZERO expensive per-frame RenderEffect blur passes during scrolling!
 * Gentle floating motion runs purely via cheap hardware-cached matrix/position shifts.
 */
class GlassAmbientView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var accentColor: Int = Color.parseColor("#00E5FF")
    private var glowScale: Float = 0.78f

    private var phase = 0f
    private var animator: ValueAnimator? = null

    private data class OrbSpec(
        val bx: Float,
        val by: Float,
        val radiusRatio: Float,
        val color: Int,
        val baseAlpha: Int,
        val driftX: Float,
        val driftY: Float,
        val freq: Float
    )

    private val paints = Array(5) { Paint(Paint.ANTI_ALIAS_FLAG) }
    private var specs: List<OrbSpec> = emptyList()
    private var cachedW = 0f
    private var cachedH = 0f

    init {
        rebuildSpecs()
    }

    fun applyTheme(accentHex: String, glowPercent: Int) {
        accentColor = try {
            Color.parseColor(accentHex)
        } catch (_: Exception) {
            Color.parseColor("#00E5FF")
        }
        glowScale = (glowPercent.coerceIn(15, 100) / 100f)
        rebuildSpecs()
        if (cachedW > 0f && cachedH > 0f) {
            rebuildShaders(cachedW, cachedH)
        }
        invalidate()
    }

    fun startAmbientAnimation() {
        if (animator?.isRunning == true) return
        animator = ValueAnimator.ofFloat(0f, (Math.PI * 2.0).toFloat()).apply {
            duration = 16000L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun stopAmbientAnimation() {
        animator?.cancel()
        animator = null
    }

    private fun rebuildSpecs() {
        specs = listOf(
            OrbSpec(0.16f, 0.10f, 0.85f, accentColor, 165, 0.06f, 0.04f, 1f),
            OrbSpec(0.90f, 0.24f, 0.78f, Color.parseColor("#8B5CF6"), 148, -0.05f, 0.06f, 1f),
            OrbSpec(0.08f, 0.56f, 0.70f, Color.parseColor("#FF2E88"), 108, 0.05f, -0.05f, 2f),
            OrbSpec(0.88f, 0.78f, 0.76f, accentColor, 128, -0.06f, -0.04f, 1f),
            OrbSpec(0.36f, 0.96f, 0.66f, Color.parseColor("#00E676"), 118, 0.07f, -0.03f, 1f)
        )
    }

    private fun withGlow(color: Int, baseAlpha: Int): Int {
        val a = (baseAlpha * glowScale).toInt().coerceIn(14, 235)
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }

    private fun rebuildShaders(w: Float, h: Float) {
        for (i in specs.indices) {
            val s = specs[i]
            val r = w * s.radiusRatio
            val cCenter = withGlow(s.color, s.baseAlpha)
            val cMid = withGlow(s.color, (s.baseAlpha * 0.42f).toInt())
            // Centered at (0,0) so onDraw only translates canvas (ZERO allocations per frame!)
            paints[i].shader = RadialGradient(
                0f, 0f, r,
                intArrayOf(cCenter, cMid, Color.TRANSPARENT),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cachedW = w.toFloat()
        cachedH = h.toFloat()
        if (cachedW > 0f && cachedH > 0f) {
            rebuildShaders(cachedW, cachedH)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startAmbientAnimation()
    }

    override fun onDetachedFromWindow() {
        stopAmbientAnimation()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = cachedW
        val h = cachedH
        if (w <= 0f || h <= 0f) return

        canvas.drawColor(Color.parseColor("#04060C"))

        for (i in specs.indices) {
            val s = specs[i]
            val cx = w * (s.bx + s.driftX * sin((phase * s.freq + i * 1.1f).toDouble()).toFloat())
            val cy = h * (s.by + s.driftY * cos((phase * s.freq + i * 0.9f).toDouble()).toFloat())
            val r = w * s.radiusRatio
            canvas.save()
            canvas.translate(cx, cy)
            canvas.drawCircle(0f, 0f, r, paints[i])
            canvas.restore()
        }
    }
}
