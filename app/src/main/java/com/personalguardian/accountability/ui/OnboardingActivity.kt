package com.personalguardian.accountability.ui

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.personalguardian.accountability.GuardianApplication
import com.personalguardian.accountability.R
import com.personalguardian.accountability.databinding.ActivityOnboardingBinding
import com.personalguardian.accountability.util.PermissionUtils

/**
 * Walks the user through each special permission Guardian needs, explaining in
 * plain language *why* (requirement 10: explain all permissions). Every step is
 * skippable — Guardian degrades gracefully rather than refusing to run.
 */
class OnboardingActivity : AppCompatActivity() {

    private lateinit var binding: ActivityOnboardingBinding
    private var stepIndex = 0

    private data class Step(
        val title: String,
        val body: String,
        val isGranted: () -> Boolean,
        val requestAction: () -> Unit,
        val skippable: Boolean = true
    )

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { refreshStep() }

    private lateinit var steps: List<Step>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityOnboardingBinding.inflate(layoutInflater)
        setContentView(binding.root)

        steps = buildSteps()

        binding.grantButton.setOnClickListener { steps[stepIndex].requestAction() }
        binding.nextButton.setOnClickListener { advance() }

        renderStep()
    }

    override fun onResume() {
        super.onResume()
        refreshStep()
    }

    private fun buildSteps(): List<Step> = buildList {
        add(
            Step(
                title = getString(R.string.onboard_title_usage),
                body = getString(R.string.onboard_body_usage),
                isGranted = { PermissionUtils.hasUsageAccess(this@OnboardingActivity) },
                requestAction = { startActivity(PermissionUtils.usageAccessIntent()) }
            )
        )
        add(
            Step(
                title = getString(R.string.onboard_title_accessibility),
                body = getString(R.string.onboard_body_accessibility),
                isGranted = { PermissionUtils.isAccessibilityServiceEnabled(this@OnboardingActivity) },
                requestAction = { startActivity(PermissionUtils.accessibilitySettingsIntent()) },
                skippable = false
            )
        )
        add(
            Step(
                title = getString(R.string.onboard_title_overlay),
                body = getString(R.string.onboard_body_overlay),
                isGranted = { PermissionUtils.hasOverlayPermission(this@OnboardingActivity) },
                requestAction = { startActivity(PermissionUtils.overlayIntent(this@OnboardingActivity)) }
            )
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(
                Step(
                    title = getString(R.string.onboard_title_notifications),
                    body = getString(R.string.onboard_body_notifications),
                    isGranted = { PermissionUtils.notificationsEnabled(this@OnboardingActivity) },
                    requestAction = {
                        notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    }
                )
            )
        }
        add(
            Step(
                title = getString(R.string.onboard_title_battery),
                body = getString(R.string.onboard_body_battery),
                isGranted = { PermissionUtils.isIgnoringBatteryOptimizations(this@OnboardingActivity) },
                requestAction = { startActivity(PermissionUtils.batteryOptimizationIntent(this@OnboardingActivity)) }
            )
        )
    }

    private fun renderStep() {
        val step = steps[stepIndex]
        binding.stepIndicator.text = "Step ${stepIndex + 1} of ${steps.size}"
        binding.title.text = step.title
        binding.body.text = step.body
        updateGrantedLabel(step)
        binding.nextButton.text = if (stepIndex == steps.lastIndex) {
            getString(R.string.finish_setup)
        } else if (step.skippable) {
            getString(R.string.skip_for_now)
        } else {
            getString(R.string.continue_label)
        }
    }

    private fun updateGrantedLabel(step: Step) {
        binding.statusLabel.text = if (step.isGranted()) "✓ Already granted" else ""
        binding.grantButton.isEnabled = !step.isGranted()
        binding.grantButton.text = if (step.isGranted()) "Granted" else getString(R.string.grant_permission)
    }

    private fun refreshStep() {
        if (::steps.isInitialized) updateGrantedLabel(steps[stepIndex])
    }

    private fun advance() {
        val step = steps[stepIndex]
        if (!step.skippable && !step.isGranted()) {
            // The accessibility service is the one truly required permission — everything
            // else works in a degraded-but-honest mode without it.
            android.widget.Toast.makeText(
                this,
                "Guardian can't detect app opens without this one — please grant it to continue.",
                android.widget.Toast.LENGTH_LONG
            ).show()
            return
        }
        if (stepIndex < steps.lastIndex) {
            stepIndex++
            renderStep()
        } else {
            finishOnboarding()
        }
    }

    private fun finishOnboarding() {
        GuardianApplication.from(this).secureKeyStore.onboardingDone = true
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}
