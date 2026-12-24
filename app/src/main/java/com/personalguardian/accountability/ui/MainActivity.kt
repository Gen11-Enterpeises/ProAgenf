package com.personalguardian.accountability.ui

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.personalguardian.accountability.GuardianApplication
import com.personalguardian.accountability.databinding.ActivityMainBinding
import com.personalguardian.accountability.service.GuardianForegroundService
import com.personalguardian.accountability.util.Constants
import com.personalguardian.accountability.util.PermissionUtils
import com.personalguardian.accountability.util.TimeUtils
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var statusPulseAnimator: ObjectAnimator? = null
    private var gaugeGlowAnimator: ObjectAnimator? = null
    private var scanlineAnimator: ObjectAnimator? = null
    private var entranceAnimationPlayed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.selectAppsButton.setOnClickListener {
            startActivity(Intent(this, AppSelectionActivity::class.java))
        }
        binding.setTargetButton.setOnClickListener {
            startActivity(Intent(this, StudyTargetActivity::class.java))
        }
        binding.reportsButton.setOnClickListener {
            startActivity(Intent(this, ReportsActivity::class.java))
        }
        binding.settingsButton.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        binding.aiTutorButton.setOnClickListener {
            startActivity(Intent(this, AiTutorActivity::class.java))
        }
        binding.alarmsButton.setOnClickListener {
            startActivity(Intent(this, AlarmsActivity::class.java))
        }
        binding.talkToGuardianButton.setOnClickListener {
            startActivity(Intent(this, AiTutorActivity::class.java).putExtra(Constants.EXTRA_AUTO_LISTEN, true))
        }
        binding.pauseButton.setOnClickListener { togglePause() }

        GuardianForegroundService.start(this)
        startAmbientAnimations()
    }

    override fun onResume() {
        super.onResume()
        refresh()
        if (!entranceAnimationPlayed) {
            entranceAnimationPlayed = true
            playEntranceAnimation()
        }
    }

    override fun onDestroy() {
        statusPulseAnimator?.cancel()
        gaugeGlowAnimator?.cancel()
        scanlineAnimator?.cancel()
        super.onDestroy()
    }

    /** Two small continuous "the system is alive" touches: the online dot
     * breathing, and a slow halo pulse behind the gauge ring. Both are cheap,
     * purely cosmetic loops with no effect on any real state. */
    private fun startAmbientAnimations() {
        statusPulseAnimator = ObjectAnimator.ofFloat(binding.statusDot, View.ALPHA, 1f, 0.35f, 1f).apply {
            duration = 1800L
            repeatCount = ValueAnimator.INFINITE
            start()
        }
        val scaleX = PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.12f, 1f)
        val scaleY = PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.12f, 1f)
        val alpha = PropertyValuesHolder.ofFloat(View.ALPHA, 0.7f, 1f, 0.7f)
        gaugeGlowAnimator = ObjectAnimator.ofPropertyValuesHolder(binding.gaugeGlow, scaleX, scaleY, alpha).apply {
            duration = 2600L
            repeatCount = ValueAnimator.INFINITE
            start()
        }
        // The scanline's own height (2dp) is its travel step; it slides from
        // just above the screen to just past the bottom, then jumps back —
        // a one-way sweep repeated, not a ping-pong, closer to how an actual
        // radar/HUD scan reads.
        binding.root.post {
            val travel = binding.root.height.toFloat()
            if (travel <= 0f) return@post
            scanlineAnimator = ObjectAnimator.ofFloat(binding.hudScanline, View.TRANSLATION_Y, -20f, travel).apply {
                duration = 3200L
                repeatCount = ValueAnimator.INFINITE
                start()
            }
        }
    }

    /** A one-time staggered fade/rise-in for the main cards when the
     * dashboard first appears, instead of everything just snapping into
     * place. Runs once per activity instance, not on every onResume. */
    private fun playEntranceAnimation() {
        val cards = listOf(binding.gaugeCard, binding.targetCard, binding.quickActionsRow, binding.navColumn)
        cards.forEachIndexed { index, view ->
            view.alpha = 0f
            view.translationY = 40f
            view.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(index * 80L)
                .setDuration(320L)
                .start()
        }
    }

    private fun togglePause() {
        val keyStore = GuardianApplication.from(this).secureKeyStore
        keyStore.monitoringPaused = !keyStore.monitoringPaused
        GuardianForegroundService.refreshFloatingBot(this)
        refresh()
    }

    private fun refresh() {
        val app = GuardianApplication.from(this)
        val keyStore = app.secureKeyStore

        binding.permissionWarning.visibility =
            if (PermissionUtils.allCorePermissionsGranted(this)) android.view.View.GONE else android.view.View.VISIBLE

        if (keyStore.monitoringPaused) {
            binding.pauseButton.text = "Resume"
            binding.pauseButton.setBackgroundResource(com.personalguardian.accountability.R.drawable.bg_dash_pill_cyan)
            binding.pauseButton.setTextColor(resources.getColor(com.personalguardian.accountability.R.color.dash_neon_cyan, theme))
            binding.statusSubtitle.text = "MONITORING FROZEN"
            binding.statusSubtitle.setTextColor(resources.getColor(com.personalguardian.accountability.R.color.dash_neon_magenta, theme))
            binding.statusDot.background?.mutate()?.setTint(resources.getColor(com.personalguardian.accountability.R.color.dash_neon_magenta, theme))
        } else {
            binding.pauseButton.text = "Freeze"
            binding.pauseButton.setBackgroundResource(com.personalguardian.accountability.R.drawable.bg_dash_pill_magenta)
            binding.pauseButton.setTextColor(resources.getColor(com.personalguardian.accountability.R.color.dash_neon_magenta, theme))
            binding.statusSubtitle.text = "SYSTEM ONLINE"
            binding.statusSubtitle.setTextColor(resources.getColor(com.personalguardian.accountability.R.color.dash_neon_cyan, theme))
            binding.statusDot.background?.mutate()?.setTint(resources.getColor(com.personalguardian.accountability.R.color.dash_neon_green, theme))
        }

        // Telemetry strip: real flags, not decoration.
        val voiceReady = keyStore.hasAiKey()
        binding.telemetryVoice.text = if (voiceReady) "VOICE: READY" else "VOICE: NO KEY"
        binding.telemetryVoice.setTextColor(
            resources.getColor(if (voiceReady) com.personalguardian.accountability.R.color.dash_neon_cyan else com.personalguardian.accountability.R.color.dash_text_secondary, theme)
        )
        val accessibilityOn = PermissionUtils.isAccessibilityServiceEnabled(this)
        binding.telemetryAccessibility.text = if (accessibilityOn) "ACCESS: FULL" else "ACCESS: OFF"
        binding.telemetryAccessibility.setTextColor(
            resources.getColor(if (accessibilityOn) com.personalguardian.accountability.R.color.dash_neon_cyan else com.personalguardian.accountability.R.color.dash_neon_magenta, theme)
        )
        val driveOn = keyStore.driveSyncEnabled && keyStore.isDriveSignedIn()
        binding.telemetryDrive.text = if (driveOn) "DRIVE: SYNCED" else "DRIVE: OFF"
        binding.telemetryDrive.setTextColor(
            resources.getColor(if (driveOn) com.personalguardian.accountability.R.color.dash_neon_cyan else com.personalguardian.accountability.R.color.dash_text_secondary, theme)
        )

        lifecycleScope.launch {
            val totals = app.repository.usefulWasteTotalsToday()
            binding.gaugeRing.setValues(totals.usefulMinutes, totals.wasteMinutes, totals.unknownMinutes)
            binding.usefulValue.text = "● Useful: ${TimeUtils.formatMinutes(totals.usefulMinutes)}"
            binding.wasteValue.text = "● Wasted: ${TimeUtils.formatMinutes(totals.wasteMinutes)}"

            val usedMinutes = app.repository.totalDistractionMinutesToday()
            binding.coreMinutesValue.text = usedMinutes.toString()
            binding.distractionValue.text = "Total monitored time: ${TimeUtils.formatMinutes(usedMinutes)}"

            val target = app.repository.observeTodayTarget().first()
            binding.targetValue.text = target?.let {
                "${TimeUtils.formatMinutes(it.targetMinutes)}${if (it.note.isNullOrBlank()) "" else " — ${it.note}"}"
            } ?: "Not set yet"
        }
    }
}
