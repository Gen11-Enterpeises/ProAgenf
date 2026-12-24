package com.personalguardian.accountability.service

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
import com.personalguardian.accountability.security.SecureKeyStore
import com.personalguardian.accountability.ui.QuickMenuActivity
import com.personalguardian.accountability.util.PermissionUtils
import com.personalguardian.accountability.voice.JarvisHeadlessAssistant
import com.personalguardian.accountability.voice.JarvisVoiceState

/**
 * A single small floating "chat head" style view: Guardian's always-on-home-screen
 * companion. It only ever shows a status icon (active / paused / listening /
 * speaking) — it never shows, logs, or reacts to anything about what's on
 * screen beneath it.
 *
 * Tap speaks and listens right where you are — it never opens a screen or
 * switches you away from whatever app is in front (see
 * [JarvisHeadlessAssistant], which runs the whole conversation from this
 * overlay window). Long-press opens the quick menu (explain-screen, dashboard,
 * etc.), which is where the dashboard and pause control now live since tap no
 * longer goes there.
 */
class FloatingBotController(private val context: Context) {

    private var windowManager: WindowManager? = null
    private var botRoot: FrameLayout? = null
    private var orb: JarvisOrbView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var currentlyPaused = false
    // Constructed here (not lazily on first tap) so the singleton
    // GuardianAccessibilityService reaches for — to speak a block/study-block
    // "why do you need this" challenge — already exists from the moment the
    // floater is alive, not only after the orb has been tapped once.
    private val jarvis = JarvisHeadlessAssistant(context.applicationContext)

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
        val orbView = JarvisOrbView(context).apply { frozen = currentlyPaused }
        val root = FrameLayout(context).apply {
            // Big enough for the orb's bezel ticks and hex plate to actually
            // read as detail instead of smearing into noise at icon size.
            addView(orbView, FrameLayout.LayoutParams(108.dp, 108.dp))
        }
        botRoot = root
        orb = orbView

        attachDragAndTapBehavior(root, params)
        JarvisVoiceState.addListener(voiceStateListener)

        try {
            windowManager?.addView(root, params)
        } catch (t: Throwable) {
            // Some OEM launchers/guest profiles restrict overlays even when the
            // permission is granted — fail silently rather than crash the service.
            JarvisVoiceState.removeListener(voiceStateListener)
            botRoot = null
            orb = null
        }
    }

    fun refreshIcon(secureKeyStore: SecureKeyStore) {
        currentlyPaused = secureKeyStore.monitoringPaused
        orb?.frozen = currentlyPaused
    }

    fun hide() {
        botRoot?.let {
            try { windowManager?.removeView(it) } catch (t: Throwable) { /* already gone */ }
        }
        JarvisVoiceState.removeListener(voiceStateListener)
        botRoot = null
        orb = null
        layoutParams = null
    }

    private fun applyVoiceState(state: JarvisVoiceState.State) {
        orb?.voiceState = state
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

    /** Tap: speak and listen right here, in place — no screen opens, nothing
     * you're doing underneath gets paused or switched away from. */
    private fun openVoiceConversation() {
        jarvis.startConversation()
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
