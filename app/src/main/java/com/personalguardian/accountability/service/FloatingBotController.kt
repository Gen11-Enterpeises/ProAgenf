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
import android.widget.ImageView
import com.personalguardian.accountability.R
import com.personalguardian.accountability.security.SecureKeyStore
import com.personalguardian.accountability.ui.MainActivity
import com.personalguardian.accountability.ui.QuickMenuActivity
import com.personalguardian.accountability.util.PermissionUtils

/**
 * A single small floating "chat head" style view: Guardian's always-on-home-screen
 * companion. It only ever shows a status icon (active / paused) — it never shows,
 * logs, or reacts to anything about what's on screen beneath it. Tap opens the
 * dashboard; the pause control lives in the dashboard itself, not hidden here.
 *
 * Kept to a single small view with no animation loop running in the background,
 * so its memory/battery footprint is close to zero while idle.
 */
class FloatingBotController(private val context: Context) {

    private var windowManager: WindowManager? = null
    private var botView: ImageView? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    fun show(secureKeyStore: SecureKeyStore) {
        if (botView != null) {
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

        val icon = ImageView(context).apply {
            setImageResource(
                if (secureKeyStore.monitoringPaused) R.drawable.ic_minibot_paused else R.drawable.ic_minibot
            )
            setPadding(8, 8, 8, 8)
        }
        botView = icon

        attachDragAndTapBehavior(icon, params)

        try {
            windowManager?.addView(icon, params)
        } catch (t: Throwable) {
            // Some OEM launchers/guest profiles restrict overlays even when the
            // permission is granted — fail silently rather than crash the service.
            botView = null
        }
    }

    fun refreshIcon(secureKeyStore: SecureKeyStore) {
        botView?.setImageResource(
            if (secureKeyStore.monitoringPaused) R.drawable.ic_minibot_paused else R.drawable.ic_minibot
        )
    }

    fun hide() {
        botView?.let {
            try { windowManager?.removeView(it) } catch (t: Throwable) { /* already gone */ }
        }
        botView = null
        layoutParams = null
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
                    if (!moved && !longPressFired) openDashboard()
                    true
                }
                else -> false
            }
        }
    }

    private fun openDashboard() {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    /** Long-press: the "Ask Guardian" / "Explain what's on screen" quick menu. */
    private fun openQuickMenu() {
        val intent = Intent(context, QuickMenuActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
