package com.personalguardian.accountability.ui

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.personalguardian.accountability.GuardianApplication
import com.personalguardian.accountability.databinding.ActivityMainBinding
import com.personalguardian.accountability.service.GuardianForegroundService
import com.personalguardian.accountability.util.PermissionUtils
import com.personalguardian.accountability.util.TimeUtils
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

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
        binding.pauseButton.setOnClickListener { togglePause() }

        GuardianForegroundService.start(this)
    }

    override fun onResume() {
        super.onResume()
        refresh()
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
        } else {
            binding.pauseButton.text = "Freeze"
            binding.pauseButton.setBackgroundResource(com.personalguardian.accountability.R.drawable.bg_dash_pill_magenta)
            binding.pauseButton.setTextColor(resources.getColor(com.personalguardian.accountability.R.color.dash_neon_magenta, theme))
        }

        lifecycleScope.launch {
            val totals = app.repository.usefulWasteTotalsToday()
            binding.gaugeRing.setValues(totals.usefulMinutes, totals.wasteMinutes, totals.unknownMinutes)
            binding.usefulValue.text = "Useful: ${TimeUtils.formatMinutes(totals.usefulMinutes)}"
            binding.wasteValue.text = "Wasted: ${TimeUtils.formatMinutes(totals.wasteMinutes)}"

            val usedMinutes = app.repository.totalDistractionMinutesToday()
            binding.distractionValue.text = "Total monitored time: ${TimeUtils.formatMinutes(usedMinutes)}"

            val target = app.repository.observeTodayTarget().first()
            binding.targetValue.text = target?.let {
                "${TimeUtils.formatMinutes(it.targetMinutes)}${if (it.note.isNullOrBlank()) "" else " — ${it.note}"}"
            } ?: "Not set yet"
        }
    }
}
