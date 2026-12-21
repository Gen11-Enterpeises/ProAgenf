package com.personalguardian.accountability.service

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import com.personalguardian.accountability.R
import com.personalguardian.accountability.security.SecureKeyStore
import com.personalguardian.accountability.ui.AiTutorActivity
import com.personalguardian.accountability.ui.QuickMenuActivity
import com.personalguardian.accountability.util.Constants
import com.personalguardian.accountability.util.PermissionUtils
import com.personalguardian.accountability.voice.JarvisVoiceState

/**
 * A single small floating "chat head" style view: Guardian's always-on-home-screen
 * companion. It only ever shows a status icon (active / paused / listening /
 * speaking) — it never shows, logs, or reacts to anything about what's on
 * screen beneath it.
 *
 * Tap launches a hands-free voice conversation directly (see AiTutorActivity's
 * EXTRA_AUTO_LISTEN mode) — "press the floater and it listens, then speaks
 * back." Long-press opens the quick menu (explain-screen, dashboard, etc.),
 * which is where the dashboard and pause control now live since tap no longer
 * goes there.
 */
class FloatingBotController(private val context: Context) {

    private var windowManager: WindowManager? = null
    private var botRoot: FrameLayout? = null
    private var botIcon: ImageView? = null
    private var botGlow: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var pulseAnimator: ObjectAnimator? = null
    private var currentlyPaused = false

    private val voiceStateListener: (JarvisVoiceState.State) -> Unit = { state -> applyVoiceState(state) }

    fun show(secureKeyStore: SecureKeyStore) {
        if (botRoot != null) {
            refreshIcon(secureKeyStore)
            return
        }
        if (!secureKeyStore.floatingBotEnabled || !PermissionUtils.hasOverlayPermission(context)) return

        windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 300
        }
        layoutParams = params

        currentlyPaused = secureKeyStore.monitoringPaused
        val glow = View(context).apply {
            background = context.getDrawable(R.drawable.bg_minibot_glow)?.mutate()
        }
        val icon = ImageView(context).apply {
            setImageResource(if (currentlyPaused) R.drawable.ic_minibot_paused else R.drawable.ic_minibot)
            setPadding(8, 8, 8, 8)
        }
        val root = FrameLayout(context).apply {
            addView(
                glow,
                FrameLayout.LayoutParams(64.dp, 64.dp).apply { gravity = Gravity.CENTER }
            )
            addView(
                icon,
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT)
                    .apply { gravity = Gravity.CENTER }
            )
        }
        botRoot = root
        botIcon = icon
        botGlow = glow

        attachDragAndTapBehavior(root, params)
        JarvisVoiceState.addListener(voiceStateListener)

        try {
            windowManager?.addView(root, params)
        } catch (t: Throwable) {
            // Some OEM launchers/guest profiles restrict overlays even when the
            // permission is granted — fail silently rather than crash the service.
            JarvisVoiceState.removeListener(voiceStateListener)
            botRoot = null
            botIcon = null
            botGlow = null
        }
    }

    fun refreshIcon(secureKeyStore: SecureKeyStore) {
        currentlyPaused = secureKeyStore.monitoringPaused
        botIcon?.setImageResource(if (currentlyPaused) R.drawable.ic_minibot_paused else R.drawable.ic_minibot)
    }

    fun hide() {
        botRoot?.let {
            try { windowManager?.removeView(it) } catch (t: Throwable) { /* already gone */ }
        }
        pulseAnimator?.cancel()
        pulseAnimator = null
        JarvisVoiceState.removeListener(voiceStateListener)
        botRoot = null
        botIcon = null
        botGlow = null
        layoutParams = null
    }

    /** Recolors and pulses the glow behind the bubble to match the live voice
     * conversation (if any) — idle most of the time, since a conversation is
     * only running while a voice screen opened from this bubble is active. */
    private fun applyVoiceState(state: JarvisVoiceState.State) {
        val glow = botGlow ?: return
        val colorRes = when (state) {
            JarvisVoiceState.State.IDLE -> android.R.color.transparent
            JarvisVoiceState.State.LISTENING -> R.color.dash_neon_cyan
            JarvisVoiceState.State.THINKING -> R.color.dash_neon_green
            JarvisVoiceState.State.SPEAKING -> R.color.dash_neon_magenta
        }
        pulseAnimator?.cancel()
        if (state == JarvisVoiceState.State.IDLE) {
            glow.background?.clearColorFilter()
            glow.scaleX = 1f
            glow.scaleY = 1f
            glow.alpha = 1f
        } else {
            glow.background?.mutate()?.setTint(context.resources.getColor(colorRes, null))
            val scaleX = PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.4f, 1f)
            val scaleY = PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.4f, 1f)
            val alpha = PropertyValuesHolder.ofFloat(View.ALPHA, 0.6f, 1f, 0.6f)
            pulseAnimator = ObjectAnimator.ofPropertyValuesHolder(glow, scaleX, scaleY, alpha).apply {
                duration = if (state == JarvisVoiceState.State.LISTENING) 900L else 1400L
                repeatCount = ValueAnimator.INFINITE
                start()
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragAndTapBehavior(view: View, params: WindowManager.LayoutParams) {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var moved = false
        var downAtMillis = 0L
        val longPressThresholdMillis = 450L
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        var longPressFired = false
        val longPressRunnable = Runnable {
            if (!moved) {
                longPressFired = true
                openQuickMenu()
            }
        }

        view.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    moved = false
                    longPressFired = false
                    downAtMillis = System.currentTimeMillis()
                    handler.postDelayed(longPressRunnable, longPressThresholdMillis)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (kotlin.math.abs(dx) > 12 || kotlin.math.abs(dy) > 12) {
                        moved = true
                        handler.removeCallbacks(longPressRunnable)
                    }
                    params.x = initialX + dx
                    params.y = initialY + dy
                    windowManager?.updateViewLayout(v, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(longPressRunnable)
                    if (!moved && !longPressFired) openVoiceConversation()
                    true
                }
                else -> false
            }
        }
    }

    /** Tap: jump straight into a hands-free voice conversation. */
    private fun openVoiceConversation() {
        val intent = Intent(context, AiTutorActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(Constants.EXTRA_AUTO_LISTEN, true)
        }
        context.startActivity(intent)
    }

    /** Long-press: the quick menu (explain-screen, open dashboard, etc.). */
    private fun openQuickMenu() {
        val intent = Intent(context, QuickMenuActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    private val Int.dp: Int
        get() = (this * context.resources.displayMetrics.density).toInt()
}
