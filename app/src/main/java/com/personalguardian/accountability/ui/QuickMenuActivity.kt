package com.personalguardian.accountability.ui

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.personalguardian.accountability.databinding.ActivityQuickMenuBinding

/**
 * Opened by long-pressing the floating companion. Two actions, both requiring
 * your explicit tap — nothing here runs on its own:
 *  - "Ask Guardian" — voice or text to the AI tutor (also handles "find me a
 *    lecture" and "ask ChatGPT" commands — see AiTutorActivity).
 *  - "Explain what's on screen" — a single screenshot, explained simply (see
 *    ScreenCaptureActivity for exactly what this does and does not capture).
 */
class QuickMenuActivity : AppCompatActivity() {

    private lateinit var binding: ActivityQuickMenuBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityQuickMenuBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.askGuardianButton.setOnClickListener {
            startActivity(Intent(this, AiTutorActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
        }
        binding.explainScreenButton.setOnClickListener {
            startActivity(Intent(this, ScreenCaptureActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
        }
        binding.openDashboardButton.setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
        }
        binding.dismissButton.setOnClickListener { finish() }
    }
}
