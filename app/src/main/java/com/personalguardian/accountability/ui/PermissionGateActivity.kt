package com.personalguardian.accountability.ui

import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.personalguardian.accountability.GuardianApplication
import com.personalguardian.accountability.R
import com.personalguardian.accountability.ai.AiAccountabilityClient
import com.personalguardian.accountability.data.GrantSource
import com.personalguardian.accountability.databinding.ActivityPermissionGateBinding
import com.personalguardian.accountability.util.Constants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Shown the instant a monitored app is about to come to the foreground
 * (requirement 2: require permission before granting entertainment sessions).
 * Every path out of this screen is visible and under the user's control — there
 * is no hidden auto-deny and no disguised dark pattern; "Go back to Home" and
 * "Emergency override" are always present and always work.
 */
class PermissionGateActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPermissionGateBinding
    private lateinit var packageName_: String
    private lateinit var appLabel: String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPermissionGateBinding.inflate(layoutInflater)
        setContentView(binding.root)

        packageName_ = intent.getStringExtra(Constants.EXTRA_PACKAGE_NAME) ?: run {
            goHome(); return
        }
        appLabel = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName_, 0)).toString()
        } catch (e: PackageManager.NameNotFoundException) {
            packageName_
        }

        binding.gateTitle.text = getString(R.string.gate_title, appLabel)

        binding.goBackButton.setOnClickListener { goHome() }
        binding.grantSessionButton.setOnClickListener { onGrantRequested() }
        binding.emergencyButton.setOnClickListener { confirmEmergencyOverride() }

        checkExistingSession()
    }

    private fun checkExistingSession() {
        lifecycleScope.launch {
            val repo = GuardianApplication.from(this@PermissionGateActivity).repository
            val remaining = repo.remainingMillis(packageName_)
            if (remaining > 0) {
                showActiveSession(remaining)
            }
        }
    }

    /**
     * A race can occur if the accessibility service's own "already active?" check
     * ran a moment before a session was granted elsewhere. Rather than showing a
     * confusing gate dialog for an app the user is already allowed into, just let
     * them through to it directly.
     */
    private fun showActiveSession(initialRemainingMillis: Long) {
        launchTargetApp()
    }

    private fun onGrantRequested() {
        val app = GuardianApplication.from(this)
        val keyStore = app.secureKeyStore
        val reasonText = binding.reasonInput.text?.toString()?.trim()

        if (!keyStore.aiEnabled) {
            grantAndLaunch(reasonText, GrantSource.MANUAL)
            return
        }

        binding.grantSessionButton.isEnabled = false
        binding.aiAdviceText.visibility = android.view.View.VISIBLE
        binding.aiAdviceText.text = getString(R.string.gate_ai_thinking)

        lifecycleScope.launch {
            val repo = app.repository
            val usedMinutes = repo.totalDistractionMinutesToday()
            val target = repo.observeTodayTarget().first()?.targetMinutes

            val result = withContext(Dispatchers.IO) {
                AiAccountabilityClient().getAccountabilityAdvice(
                    apiKey = keyStore.openAiApiKey,
                    appLabel = appLabel,
                    reasonText = reasonText,
                    distractionMinutesToday = usedMinutes,
                    studyTargetMinutes = target,
                    hasNetwork = AiAccountabilityClient.hasNetwork(this@PermissionGateActivity),
                    baseUrl = keyStore.aiBaseUrl,
                    model = keyStore.aiModel
                )
            }

            binding.aiAdviceText.text = result.advice
            binding.grantSessionButton.isEnabled = true
            binding.grantSessionButton.text = getString(R.string.gate_grant_session) // user still decides
            // The advice is informational only; grant still requires the user to tap again,
            // which keeps the final call in their hands.
            binding.grantSessionButton.setOnClickListener {
                grantAndLaunch(
                    reasonText,
                    if (result.usedAi) GrantSource.AI_ASSISTED else GrantSource.MANUAL
                )
            }
        }
    }

    private fun grantAndLaunch(reasonText: String?, source: GrantSource) {
        lifecycleScope.launch {
            val app = GuardianApplication.from(this@PermissionGateActivity)
            app.repository.grantSession(
                packageName = packageName_,
                source = source,
                reasonText = reasonText,
                minutes = app.secureKeyStore.defaultSessionMinutes
            )
            launchTargetApp()
        }
    }

    private fun confirmEmergencyOverride() {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.gate_emergency_override))
            .setMessage(getString(R.string.gate_emergency_confirm))
            .setPositiveButton(getString(R.string.gate_emergency_override)) { _, _ ->
                grantAndLaunch(binding.reasonInput.text?.toString()?.trim(), GrantSource.EMERGENCY_OVERRIDE)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun launchTargetApp() {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName_)
        if (launchIntent != null) {
            startActivity(launchIntent)
        }
        finish()
    }

    private fun goHome() {
        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(homeIntent)
        finish()
    }
}
