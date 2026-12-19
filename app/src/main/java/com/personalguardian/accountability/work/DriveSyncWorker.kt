package com.personalguardian.accountability.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.personalguardian.accountability.GuardianApplication
import com.personalguardian.accountability.drive.DriveAuthManager
import com.personalguardian.accountability.drive.DriveClient
import com.personalguardian.accountability.util.Constants
import com.personalguardian.accountability.util.TimeUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar

/**
 * Runs roughly weekly (see DriveSyncScheduler). Uploads a weekly report, and —
 * only in the first few days of a new calendar month — also uploads a monthly
 * report for the month that just ended. On confirmed success, purges local
 * usage history older than the current week, per the user's own choice to keep
 * nothing raw on-device longer than necessary.
 */
class DriveSyncWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val app = GuardianApplication.from(applicationContext)
        val keyStore = app.secureKeyStore
        if (!keyStore.driveSyncEnabled || !keyStore.isDriveSignedIn()) return@withContext Result.success()

        val token = DriveAuthManager(applicationContext).getAccessToken()
            ?: return@withContext Result.retry()

        val drive = DriveClient(token)
        val folderId = keyStore.driveReportsFolderId
            ?: drive.ensureAppFolder(Constants.DRIVE_FOLDER_NAME)?.also { keyStore.driveReportsFolderId = it }
            ?: return@withContext Result.retry()

        val now = System.currentTimeMillis()
        val cal = Calendar.getInstance()

        // --- Weekly report: the last 7 days ---
        val toKey = TimeUtils.todayKey(now)
        cal.timeInMillis = now
        cal.add(Calendar.DAY_OF_YEAR, -6)
        val weekFromKey = TimeUtils.todayKey(cal.timeInMillis)

        val weeklyJson = app.repository.buildReportJson(weekFromKey, toKey, "weekly")
        val weeklyFileName = "weekly_report_${weekFromKey}_to_${toKey}.json"
        val weeklyOk = drive.upsertFile(folderId, weeklyFileName, "application/json", weeklyJson.toByteArray()) != null
        if (!weeklyOk) return@withContext Result.retry()

        // --- Monthly report: only near the start of a new month, for the month that just ended ---
        cal.timeInMillis = now
        val dayOfMonth = cal.get(Calendar.DAY_OF_MONTH)
        if (dayOfMonth <= 3) {
            cal.add(Calendar.MONTH, -1)
            cal.set(Calendar.DAY_OF_MONTH, 1)
            val monthFromKey = TimeUtils.todayKey(cal.timeInMillis)
            cal.set(Calendar.DAY_OF_MONTH, cal.getActualMaximum(Calendar.DAY_OF_MONTH))
            val monthToKey = TimeUtils.todayKey(cal.timeInMillis)

            val monthlyJson = app.repository.buildReportJson(monthFromKey, monthToKey, "monthly")
            val monthlyFileName = "monthly_report_${monthFromKey}_to_${monthToKey}.json"
            drive.upsertFile(folderId, monthlyFileName, "application/json", monthlyJson.toByteArray())
            // Not fatal if this one fails — the weekly report already succeeded and will catch it next week.
        }

        keyStore.lastReportUploadMillis = now

        // Keep only the current week of raw local usage logs now that it's safely in Drive.
        app.repository.purgeUsageLogsBefore(weekFromKey)

        Result.success()
    }
}
