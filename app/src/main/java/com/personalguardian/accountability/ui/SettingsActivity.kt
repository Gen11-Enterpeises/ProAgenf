package com.personalguardian.accountability.ui

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.personalguardian.accountability.GuardianApplication
import com.personalguardian.accountability.R
import com.personalguardian.accountability.databinding.ActivitySettingsBinding
import com.personalguardian.accountability.util.Constants
import com.personalguardian.accountability.util.PermissionUtils

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val keyStore = GuardianApplication.from(this).secureKeyStore

        binding.sessionMinutesInput.setText(keyStore.defaultSessionMinutes.toString())
        binding.aiEnableSwitch.isChecked = keyStore.aiEnabled
        binding.aiKeyStatus.text = if (keyStore.hasAiKey()) getString(R.string.ai_key_saved) else ""

        // Blank fields mean "use the OpenAI default" (see SecureKeyStore.aiBaseUrl/aiModel) —
        // only show a value here if the user actually set something other than that default,
        // so the hint text keeps explaining what leaving it blank does.
        binding.aiBaseUrlInput.setText(
            keyStore.aiBaseUrl.takeIf { it != Constants.DEFAULT_AI_BASE_URL } ?: ""
        )
        binding.aiModelInput.setText(
            keyStore.aiModel.takeIf { it != Constants.DEFAULT_AI_MODEL } ?: ""
        )
        binding.aiBaseUrlInput.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                val value = binding.aiBaseUrlInput.text?.toString()?.trim()
                keyStore.aiBaseUrl = value.takeUnless { it.isNullOrBlank() } ?: Constants.DEFAULT_AI_BASE_URL
            }
        }
        binding.aiModelInput.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                val value = binding.aiModelInput.text?.toString()?.trim()
                keyStore.aiModel = value.takeUnless { it.isNullOrBlank() } ?: Constants.DEFAULT_AI_MODEL
            }
        }

        binding.sessionMinutesInput.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                val minutes = binding.sessionMinutesInput.text.toString().toIntOrNull()
                    ?: Constants.DEFAULT_SESSION_MINUTES
                keyStore.defaultSessionMinutes = minutes.coerceIn(1, Constants.MAX_SESSION_MINUTES)
                binding.sessionMinutesInput.setText(keyStore.defaultSessionMinutes.toString())
            }
        }

        binding.aiEnableSwitch.setOnCheckedChangeListener { _, checked ->
            keyStore.aiEnabled = checked
        }

        binding.saveAiKeyButton.setOnClickListener {
            val key = binding.aiKeyInput.text?.toString()?.trim()
            if (key.isNullOrBlank()) {
                keyStore.clearAiKey()
                binding.aiKeyStatus.text = "Key cleared"
            } else {
                keyStore.openAiApiKey = key
                binding.aiKeyInput.text?.clear()
                binding.aiKeyStatus.text = getString(R.string.ai_key_saved)
            }
        }

        binding.openSystemSettingsButton.setOnClickListener {
            startActivity(PermissionUtils.appDetailsSettingsIntent(this))
        }

        binding.floatingBotSwitch.isChecked = keyStore.floatingBotEnabled
        binding.floatingBotSwitch.setOnCheckedChangeListener { _, checked ->
            keyStore.floatingBotEnabled = checked
            com.personalguardian.accountability.service.GuardianForegroundService.refreshFloatingBot(this)
        }

        binding.monitorAllAppsSwitch.isChecked = keyStore.monitorAllApps
        binding.monitorAllAppsSwitch.setOnCheckedChangeListener { _, checked ->
            keyStore.monitorAllApps = checked
        }

        binding.youtubeKeyInput.setText("")
        binding.youtubeKeyStatus.text = if (keyStore.hasYoutubeKey()) "Key saved securely on this device" else ""
        binding.saveYoutubeKeyButton.setOnClickListener {
            val key = binding.youtubeKeyInput.text?.toString()?.trim()
            if (key.isNullOrBlank()) {
                keyStore.clearYoutubeKey()
                binding.youtubeKeyStatus.text = "Key cleared"
            } else {
                keyStore.youtubeApiKey = key
                binding.youtubeKeyInput.text?.clear()
                binding.youtubeKeyStatus.text = "Key saved securely on this device"
            }
        }

        binding.calendarEnableSwitch.isChecked = keyStore.calendarEnabled
        binding.calendarEnableSwitch.setOnCheckedChangeListener { _, checked ->
            keyStore.calendarEnabled = checked
            if (checked) {
                Toast.makeText(
                    this,
                    "Reconnect Google Drive below to also grant Calendar access.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        binding.studySessionMinutesInput.setText(keyStore.studySessionMinutes.toString())
        binding.studySessionMinutesInput.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                val minutes = binding.studySessionMinutesInput.text.toString().toIntOrNull()
                    ?: Constants.DEFAULT_STUDY_SESSION_MINUTES
                keyStore.studySessionMinutes = minutes
                binding.studySessionMinutesInput.setText(keyStore.studySessionMinutes.toString())
            }
        }

        refreshDriveStatus()
        binding.driveSignInButton.setOnClickListener {
            if (keyStore.isDriveSignedIn()) {
                com.personalguardian.accountability.drive.DriveAuthManager(this).signOut {
                    keyStore.clearDriveAccount()
                    keyStore.driveSyncEnabled = false
                    refreshDriveStatus()
                }
            } else {
                driveSignInLauncher.launch(
                    com.personalguardian.accountability.drive.DriveAuthManager(this).signInIntent()
                )
            }
        }
    }

    private val driveSignInLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        com.personalguardian.accountability.drive.DriveAuthManager(this).handleSignInResult(result.data) { email ->
            val keyStore = GuardianApplication.from(this).secureKeyStore
            if (email != null) {
                keyStore.driveAccountEmail = email
                keyStore.driveSyncEnabled = true
                com.personalguardian.accountability.work.DriveSyncScheduler.schedule(this)
            }
            refreshDriveStatus()
        }
    }

    private fun refreshDriveStatus() {
        val keyStore = GuardianApplication.from(this).secureKeyStore
        binding.driveStatusText.text = keyStore.driveAccountEmail?.let { "Connected as $it" }
            ?: "Not connected — reports stay on-device only"
        binding.driveSignInButton.text = if (keyStore.isDriveSignedIn()) "Disconnect Drive" else "Connect Google Drive"
    }
}
