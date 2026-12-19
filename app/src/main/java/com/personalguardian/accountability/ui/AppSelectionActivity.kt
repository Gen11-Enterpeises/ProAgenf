package com.personalguardian.accountability.ui

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.personalguardian.accountability.GuardianApplication
import com.personalguardian.accountability.databinding.ActivityAppSelectionBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Lists apps that have a launcher entry (i.e. things the user can actually open),
 * so the picker isn't cluttered with system services. Toggling a switch writes
 * straight to MonitoredApp — nothing here is ever used to monitor an app the user
 * didn't explicitly turn on.
 */
class AppSelectionActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAppSelectionBinding
    private lateinit var adapter: InstalledAppAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAppSelectionBinding.inflate(layoutInflater)
        setContentView(binding.root)

        adapter = InstalledAppAdapter(
            onToggleMonitored = { row, checked ->
                lifecycleScope.launch {
                    GuardianApplication.from(this@AppSelectionActivity)
                        .repository.setMonitored(row.packageName, row.label, checked)
                }
            },
            onToggleClassify = { row, checked ->
                lifecycleScope.launch {
                    GuardianApplication.from(this@AppSelectionActivity)
                        .repository.setClassifyContent(row.packageName, checked)
                }
            }
        )
        binding.appList.layoutManager = LinearLayoutManager(this)
        binding.appList.adapter = adapter

        binding.searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                adapter.filter(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        loadApps()
    }

    private fun loadApps() {
        lifecycleScope.launch {
            val monitored = GuardianApplication.from(this@AppSelectionActivity)
                .repository.observeMonitoredApps()
            val monitoredMap = monitored.first().associateBy { it.packageName }

            val rows = withContext(Dispatchers.Default) {
                val pm = packageManager
                val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val resolveInfos = pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
                resolveInfos
                    .map { it.activityInfo.applicationInfo }
                    .distinctBy { it.packageName }
                    .filter { it.packageName != packageName } // never list Guardian itself
                    .map { appInfo: ApplicationInfo ->
                        InstalledAppRow(
                            packageName = appInfo.packageName,
                            label = pm.getApplicationLabel(appInfo).toString(),
                            icon = try { pm.getApplicationIcon(appInfo) } catch (e: Exception) { null },
                            isMonitored = monitoredMap[appInfo.packageName]?.isEnabled ?: false,
                            classifyContent = monitoredMap[appInfo.packageName]?.classifyContent ?: false
                        )
                    }
            }
            adapter.submit(rows)
        }
    }
}
