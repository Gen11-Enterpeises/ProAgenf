package com.personalguardian.accountability.ui

import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.personalguardian.accountability.GuardianApplication
import com.personalguardian.accountability.databinding.ActivityReportsBinding
import com.personalguardian.accountability.util.TimeUtils
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Calendar

/**
 * A deliberately simple, dependency-free bar chart (plain views, no charting
 * library) summarising distraction-minutes-per-app over the last 7 days —
 * enough to see patterns without adding weight to a 2GB-RAM device's app.
 */
class ReportsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityReportsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityReportsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        loadReport()
    }

    private fun loadReport() {
        val repo = GuardianApplication.from(this).repository
        val pm = packageManager

        val cal = Calendar.getInstance()
        val toKey = TimeUtils.todayKey()
        cal.add(Calendar.DAY_OF_YEAR, -6)
        val fromKey = TimeUtils.todayKey(cal.timeInMillis)

        lifecycleScope.launch {
            val logs = repo.observeUsageRange(fromKey, toKey).first()
            val overrides = repo.totalOverridesToday()
            val todayTotal = repo.totalDistractionMinutesToday()

            binding.summaryText.text = "Today: ${TimeUtils.formatMinutes(todayTotal)} across monitored apps" +
                if (overrides > 0) " · $overrides emergency override${if (overrides == 1) "" else "s"} used today" else ""

            val totalsByPackage = logs.groupBy { it.packageName }
                .mapValues { (_, entries) -> entries.sumOf { it.minutesUsed } }
                .toList()
                .sortedByDescending { it.second }

            binding.barsContainer.removeAllViews()
            val maxMinutes = (totalsByPackage.maxOfOrNull { it.second } ?: 1).coerceAtLeast(1)

            if (totalsByPackage.isEmpty()) {
                val empty = TextView(this@ReportsActivity).apply {
                    text = "No monitored-app usage in the last 7 days yet."
                    setTextColor(resources.getColor(com.personalguardian.accountability.R.color.guardian_text_secondary, theme))
                }
                binding.barsContainer.addView(empty)
                return@launch
            }

            for ((packageName, minutes) in totalsByPackage) {
                val label = try {
                    pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
                } catch (e: PackageManager.NameNotFoundException) {
                    packageName
                }
                addBarRow(label, minutes, maxMinutes)
            }
        }
    }

    private fun addBarRow(label: String, minutes: Int, maxMinutes: Int) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 14 }
        }

        val labelView = TextView(this).apply {
            text = "$label — ${TimeUtils.formatMinutes(minutes)}"
            setTextColor(resources.getColor(com.personalguardian.accountability.R.color.guardian_text_primary, theme))
            textSize = 13f
        }

        val track = LinearLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 24
            ).apply { topMargin = 4 }
            setBackgroundColor(0xFFE0E0E0.toInt())
        }
        val fillWidthWeight = (minutes.toFloat() / maxMinutes.toFloat()).coerceIn(0.02f, 1f)
        val fill = android.view.View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 24, fillWidthWeight)
            setBackgroundColor(resources.getColor(com.personalguardian.accountability.R.color.guardian_primary, theme))
        }
        val spacer = android.view.View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 24, 1f - fillWidthWeight)
        }
        track.addView(fill)
        if (1f - fillWidthWeight > 0f) track.addView(spacer)

        row.addView(labelView)
        row.addView(track)
        binding.barsContainer.addView(row)
    }
}
