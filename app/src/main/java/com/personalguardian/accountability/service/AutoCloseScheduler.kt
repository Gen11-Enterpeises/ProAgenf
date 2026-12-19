package com.personalguardian.accountability.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.personalguardian.accountability.util.Constants

/**
 * Schedules the one-off "time's up" moment for a scroll-nudge-granted 5-minute
 * session (see ScrollNudgeActivity): an inexact alarm (no special permission
 * needed, same as DailyResetReceiver/StudyReminderReceiver) that fires
 * SessionExpiryReceiver at the session's own endAtMillis.
 */
object AutoCloseScheduler {

    fun schedule(context: Context, atMillis: Long, packageName: String, taskSummary: String?) {
        val intent = Intent(context, SessionExpiryReceiver::class.java).apply {
            putExtra(Constants.EXTRA_PACKAGE_NAME, packageName)
            putExtra(Constants.EXTRA_TASK_SUMMARY, taskSummary)
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            packageName.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pendingIntent)
    }
}
