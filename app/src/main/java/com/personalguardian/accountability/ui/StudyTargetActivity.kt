package com.personalguardian.accountability.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.personalguardian.accountability.GuardianApplication
import com.personalguardian.accountability.databinding.ActivityStudyTargetBinding
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class StudyTargetActivity : AppCompatActivity() {

    private lateinit var binding: ActivityStudyTargetBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityStudyTargetBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val repo = GuardianApplication.from(this).repository
        lifecycleScope.launch {
            repo.observeTodayTarget().first()?.let {
                binding.targetMinutesInput.setText(it.targetMinutes.toString())
                binding.noteInput.setText(it.note)
            }
        }

        binding.saveButton.setOnClickListener {
            val minutes = binding.targetMinutesInput.text.toString().toIntOrNull()
            if (minutes == null || minutes <= 0) {
                binding.targetMinutesInput.error = "Enter a positive number of minutes"
                return@setOnClickListener
            }
            lifecycleScope.launch {
                repo.setTodayTarget(minutes, binding.noteInput.text?.toString()?.trim())
                finish()
            }
        }
    }
}
