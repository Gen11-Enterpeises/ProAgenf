package com.personalguardian.accountability.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View

/**
 * A small, dependency-free "futuristic" ring gauge: draws a dark track with two
 * glowing arcs (useful time in cyan, wasted time in magenta) swept proportionally
 * out of a total. Pure Canvas drawing — no chart library, trivial memory cost.
 */
class GaugeRingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var usefulMinutes = 0
    private var wasteMinutes = 0
    private var unknownMinutes = 0

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 28f
        color = Color.parseColor("#1C2733")
        strokeCap = Paint.Cap.ROUND
    }

    private val usefulPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 28f
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#00E5FF")
    }

    private val wastePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 28f
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#FF2D95")
    }

    private val bounds = RectF()

    fun setValues(useful: Int, waste: Int, unknown: Int) {
        usefulMinutes = useful
        wasteMinutes = waste
        unknownMinutes = unknown
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val stroke = trackPaint.strokeWidth
        bounds.set(stroke / 2, stroke / 2, w - stroke / 2, h - stroke / 2)
        usefulPaint.shader = SweepGradient(
            w / 2f, h / 2f,
            intArrayOf(Color.parseColor("#00E5FF"), Color.parseColor("#00FFC6")),
            null
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawArc(bounds, 0f, 360f, false, trackPaint)

        val total = (usefulMinutes + wasteMinutes + unknownMinutes).coerceAtLeast(1)
        val usefulSweep = 360f * usefulMinutes / total
        val wasteSweep = 360f * wasteMinutes / total

        var start = -90f
        if (usefulMinutes > 0) {
            canvas.drawArc(bounds, start, usefulSweep, false, usefulPaint)
            start += usefulSweep
        }
        if (wasteMinutes > 0) {
            canvas.drawArc(bounds, start, wasteSweep, false, wastePaint)
        }
    }
}
