package com.personalguardian.accountability.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.personalguardian.accountability.GuardianApplication
import com.personalguardian.accountability.util.PermissionUtils

/**
 * Restarts the foreground service after a reboot or an app update, so an existing
 * session's remaining time (recomputed from its stored endAtMillis, requirement 4)
 * keeps being tracked and the status notification reappears without the user
 * having to reopen the app.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return

        if (!PermissionUtils.isAccessibilityServiceEnabled(context)) return // user hasn't set up Guardian

        GuardianForegroundService.start(context)
        DailyResetReceiver.scheduleNext(context)

        // AlarmManager alarms don't survive a reboot — re-arm any reminders the
        // user set in Alarms.
        val keyStore = GuardianApplication.from(context).secureKeyStore
        if (keyStore.studyStartMinutesOfDay >= 0) {
            StudyReminderReceiver.schedule(context, keyStore.studyStartMinutesOfDay, "Time to start studying")
        }
        if (keyStore.studyEndMinutesOfDay >= 0) {
            StudyReminderReceiver.schedule(context, keyStore.studyEndMinutesOfDay, "Study session ending")
        }
        if (keyStore.morningBriefingMinutesOfDay >= 0) {
            MorningBriefingReceiver.schedule(context, keyStore.morningBriefingMinutesOfDay)
        }
    }
}
