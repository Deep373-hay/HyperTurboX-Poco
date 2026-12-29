package com.poco.gameturbo

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

class CrosshairView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var style: CrosshairStyle = CrosshairStyle.GAP_CROSS
        set(value) {
            field = value
            invalidate()
        }

    var reticleColor: Int = Color.parseColor("#00E676")
        set(value) {
            field = value
            invalidate()
        }

    var sizeDp: Int = 24
        set(value) {
            field = value
            invalidate()
        }

    var strokePx: Float = 4f
        set(value) {
            field = value
            invalidate()
        }

    var opacityPercent: Int = 92
        set(value) {
            field = value.coerceIn(20, 100)
            invalidate()
        }

    var drawOutline: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val fillOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.FILL
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    fun applyPrefs(prefs: GameTurboPrefs) {
        style = CrosshairStyle.fromId(prefs.crosshairStyle)
        reticleColor = prefs.crosshairColor
        sizeDp = prefs.crosshairSizeDp
        strokePx = prefs.crosshairStrokePx.toFloat()
        opacityPercent = prefs.crosshairOpacity
        drawOutline = prefs.crosshairOutline
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val density = resources.displayMetrics.density
        val r = (sizeDp * density) / 2f
        val gap = r * 0.30f
        val alpha = (opacityPercent * 255 / 100).coerceIn(40, 255)

        val colorWithAlpha = Color.argb(
            alpha,
            Color.red(reticleColor),
            Color.green(reticleColor),
            Color.blue(reticleColor)
        )
        val outlineAlpha = (alpha * 0.85f).toInt()
        outlinePaint.color = Color.argb(outlineAlpha, 0, 0, 0)
        outlinePaint.strokeWidth = strokePx + 3f
        fillOutlinePaint.color = Color.argb(outlineAlpha, 0, 0, 0)

        paint.color = colorWithAlpha
        paint.strokeWidth = strokePx
        dotPaint.color = colorWithAlpha

        val dotRadius = (strokePx * 0.95f).coerceAtLeast(3.5f)

        when (style) {
            CrosshairStyle.DOT -> {
                if (drawOutline) canvas.drawCircle(cx, cy, dotRadius + 2f, fillOutlinePaint)
                canvas.drawCircle(cx, cy, dotRadius, dotPaint)
            }

            CrosshairStyle.PLUS -> {
                drawLinePair(canvas, cx - r, cy, cx + r, cy)
                drawLinePair(canvas, cx, cy - r, cx, cy + r)
            }

            CrosshairStyle.GAP_CROSS -> {
                drawLinePair(canvas, cx - r, cy, cx - gap, cy)
                drawLinePair(canvas, cx + gap, cy, cx + r, cy)
                drawLinePair(canvas, cx, cy - r, cx, cy - gap)
                drawLinePair(canvas, cx, cy + gap, cx, cy + r)
                if (drawOutline) canvas.drawCircle(cx, cy, dotRadius * 0.6f + 1.5f, fillOutlinePaint)
                canvas.drawCircle(cx, cy, dotRadius * 0.6f, dotPaint)
            }

            CrosshairStyle.CIRCLE_DOT -> {
                if (drawOutline) canvas.drawCircle(cx, cy, r * 0.78f, outlinePaint)
                canvas.drawCircle(cx, cy, r * 0.78f, paint)
                if (drawOutline) canvas.drawCircle(cx, cy, dotRadius * 0.7f + 1.5f, fillOutlinePaint)
                canvas.drawCircle(cx, cy, dotRadius * 0.7f, dotPaint)
            }

            CrosshairStyle.T_SHAPE -> {
                drawLinePair(canvas, cx - r, cy, cx - gap, cy)
                drawLinePair(canvas, cx + gap, cy, cx + r, cy)
                drawLinePair(canvas, cx, cy + gap, cx, cy + r)
                if (drawOutline) canvas.drawCircle(cx, cy, dotRadius * 0.65f + 1.5f, fillOutlinePaint)
                canvas.drawCircle(cx, cy, dotRadius * 0.65f, dotPaint)
            }

            CrosshairStyle.SNIPER -> {
                val bLen = r * 0.42f
                // Left bracket
                drawLinePair(canvas, cx - r, cy - bLen, cx - r, cy + bLen)
                drawLinePair(canvas, cx - r, cy - bLen, cx - r + bLen * 0.5f, cy - bLen)
                drawLinePair(canvas, cx - r, cy + bLen, cx - r + bLen * 0.5f, cy + bLen)
                // Right bracket
                drawLinePair(canvas, cx + r, cy - bLen, cx + r, cy + bLen)
                drawLinePair(canvas, cx + r, cy - bLen, cx + r - bLen * 0.5f, cy - bLen)
                drawLinePair(canvas, cx + r, cy + bLen, cx + r - bLen * 0.5f, cy + bLen)
                // Center precision dot
                if (drawOutline) canvas.drawCircle(cx, cy, dotRadius * 0.65f + 1.5f, fillOutlinePaint)
                canvas.drawCircle(cx, cy, dotRadius * 0.65f, dotPaint)
            }
        }
    }

    private fun drawLinePair(canvas: Canvas, x1: Float, y1: Float, x2: Float, y2: Float) {
        if (drawOutline) canvas.drawLine(x1, y1, x2, y2, outlinePaint)
        canvas.drawLine(x1, y1, x2, y2, paint)
    }
}
