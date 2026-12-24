package com.personalguardian.accountability.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.sin

/**
 * A slowly rotating outer dial of tick marks framing the real-data
 * GaugeRingView it sits around — the "arc-reactor bezel" that turns a plain
 * progress ring into a dashboard centerpiece. Purely decorative, cheap
 * Canvas drawing, carries no data of its own.
 */
class HudTickRingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private var phase = 0f
    private var lastFrame = SystemClock.uptimeMillis()

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lastFrame = SystemClock.uptimeMillis()
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        phase += (now - lastFrame).coerceAtMost(100L) / 1000f * 10f
        lastFrame = now

        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(cx, cy) - 2f
        val count = 40
        repeat(count) { i ->
            val major = i % 5 == 0
            val inner = if (major) r * 0.88f else r * 0.94f
            tick.strokeWidth = if (major) 3f else 1.3f
            tick.color = if (major) Color.parseColor("#9900E5FF") else Color.parseColor("#3300E5FF")
            val angle = Math.toRadians((phase + i * 360f / count).toDouble())
            val cosA = cos(angle).toFloat()
            val sinA = sin(angle).toFloat()
            canvas.drawLine(cx + cosA * inner, cy + sinA * inner, cx + cosA * r, cy + sinA * r, tick)
        }
        postInvalidateDelayed(40L)
    }
}
