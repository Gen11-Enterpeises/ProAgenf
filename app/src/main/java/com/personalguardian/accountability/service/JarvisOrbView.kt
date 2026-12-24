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

/** The floating orb: an arc-reactor rim of machined tick marks, a rotating
 * hex core plate, two counter-rotating arc rings and a cloud of orbiting
 * particles, all converging on a bright white-hot center. Colour and speed
 * follow the voice conversation — this is deliberately the single most
 * "look at this" piece of the whole app, so it earns extra layers that a
 * plain status icon wouldn't. */
class JarvisOrbView(context: Context) : View(context) {

    var voiceState = JarvisVoiceState.State.IDLE
        set(value) { field = value; invalidate() }
    var frozen = false
        set(value) { field = value; invalidate() }

    private class Particle(val angle: Float, val radius: Float, val speed: Float, val size: Float)

    private val particles = List(56) {
        Particle(
            Random.nextFloat() * 6.2832f,
            0.45f + Random.nextFloat() * 0.52f,
            (0.3f + Random.nextFloat()) * if (it % 3 == 0) -1f else 1f,
            0.006f + Random.nextFloat() * 0.016f
        )
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val hexPlate = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bounds = RectF()
    private val hexPath = android.graphics.Path()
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
                cx, cy, r * 1.15f, intArrayOf(withAlpha(color, 170), withAlpha(color, 50), 0),
                floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, r, glow)

        // Outer bezel: a machined rim of tick marks, like a reactor housing —
        // every 4th tick longer and brighter, the rest dim and short.
        drawBezelTicks(canvas, cx, cy, r, color, -phase * 12f)

        // A faint rotating hexagon "core plate" behind the arcs — the one
        // piece that reads as mechanical rather than purely a glow.
        hexPlate.color = withAlpha(color, 90)
        drawHexPlate(canvas, cx, cy, r * 0.58f, phase * 10f)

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

    /** 24 ticks evenly spaced around the rim; every 4th one taller and fully
     * bright, the rest short and dim — the "machined housing" look. */
    private fun drawBezelTicks(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int, rotationDeg: Float) {
        val count = 24
        val outer = r * 0.98f
        repeat(count) { i ->
            val major = i % 4 == 0
            val inner = if (major) r * 0.86f else r * 0.91f
            tick.strokeWidth = if (major) 3f else 1.5f
            tick.color = withAlpha(color, if (major) 220 else 90)
            val angle = Math.toRadians((rotationDeg + i * 360f / count).toDouble())
            val cosA = cos(angle).toFloat()
            val sinA = sin(angle).toFloat()
            canvas.drawLine(
                cx + cosA * inner, cy + sinA * inner,
                cx + cosA * outer, cy + sinA * outer,
                tick
            )
        }
    }

    /** A thin rotating hexagon outline, purely decorative — the "reactor
     * core plate" a plain glowing circle wouldn't have on its own. */
    private fun drawHexPlate(canvas: Canvas, cx: Float, cy: Float, radius: Float, rotationDeg: Float) {
        hexPath.reset()
        for (i in 0..6) {
            val angle = Math.toRadians((rotationDeg + i * 60f).toDouble())
            val x = cx + cos(angle).toFloat() * radius
            val y = cy + sin(angle).toFloat() * radius
            if (i == 0) hexPath.moveTo(x, y) else hexPath.lineTo(x, y)
        }
        canvas.drawPath(hexPath, hexPlate)
    }

    private fun withAlpha(color: Int, alpha: Int) =
        Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
}
