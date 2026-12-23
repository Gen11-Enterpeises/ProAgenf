package com.personalguardian.accountability.service

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import com.personalguardian.accountability.voice.JarvisVoiceState
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** The floating orb: a glowing core, two counter-rotating arc rings and a cloud
 * of orbiting particles. Colour and speed follow the voice conversation. */
class JarvisOrbView(context: Context) : View(context) {

    var voiceState = JarvisVoiceState.State.IDLE
        set(value) { field = value; invalidate() }
    var frozen = false
        set(value) { field = value; invalidate() }

    private class Particle(val angle: Float, val radius: Float, val speed: Float, val size: Float)

    private val particles = List(42) {
        Particle(
            Random.nextFloat() * 6.2832f,
            0.45f + Random.nextFloat() * 0.5f,
            (0.3f + Random.nextFloat()) * if (it % 3 == 0) -1f else 1f,
            0.008f + Random.nextFloat() * 0.018f
        )
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bounds = RectF()
    private var glowColor = 0
    private var phase = 0f
    private var lastFrame = SystemClock.uptimeMillis()

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        val speed = when (voiceState) {
            JarvisVoiceState.State.IDLE -> 0.6f
            JarvisVoiceState.State.LISTENING -> 1.6f
            JarvisVoiceState.State.THINKING -> 3.2f
            JarvisVoiceState.State.SPEAKING -> 2.0f
        }
        phase += (now - lastFrame).coerceAtMost(100L) / 1000f * speed
        lastFrame = now

        val color = when {
            frozen -> Color.rgb(120, 130, 145)
            voiceState == JarvisVoiceState.State.THINKING -> Color.rgb(0, 255, 198)
            voiceState == JarvisVoiceState.State.SPEAKING -> Color.rgb(255, 45, 149)
            else -> Color.rgb(0, 229, 255)
        }
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(cx, cy)
        val active = voiceState != JarvisVoiceState.State.IDLE
        val pulse = 1f + sin(phase * 4f) * if (active) 0.12f else 0.04f

        if (color != glowColor) {
            glowColor = color
            glow.shader = RadialGradient(
                cx, cy, r, intArrayOf(withAlpha(color, 150), withAlpha(color, 40), 0),
                floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, r, glow)

        ring.color = color
        ring.strokeWidth = r * 0.05f
        drawArcs(canvas, cx, cy, r * 0.66f, phase * 60f, 3, 70f)
        ring.strokeWidth = r * 0.025f
        drawArcs(canvas, cx, cy, r * 0.82f, -phase * 40f, 5, 30f)

        particles.forEach {
            val a = it.angle + phase * it.speed
            val d = r * it.radius * pulse
            fill.color = withAlpha(color, (130 + 100 * sin(a * 3f)).toInt().coerceIn(40, 230))
            canvas.drawCircle(cx + cos(a) * d, cy + sin(a) * d * 0.92f, r * it.size, fill)
        }

        fill.color = withAlpha(color, 230)
        canvas.drawCircle(cx, cy, r * 0.30f * pulse, fill)
        fill.color = withAlpha(Color.WHITE, 220)
        canvas.drawCircle(cx, cy, r * 0.13f * pulse, fill)

        // Slower frame rate while idle to go easy on the battery.
        postInvalidateDelayed(if (active) 16L else 50L)
    }

    private fun drawArcs(canvas: Canvas, cx: Float, cy: Float, radius: Float, start: Float, count: Int, sweep: Float) {
        bounds.set(cx - radius, cy - radius, cx + radius, cy + radius)
        repeat(count) { canvas.drawArc(bounds, start + it * 360f / count, sweep, false, ring) }
    }

    private fun withAlpha(color: Int, alpha: Int) =
        Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
}
