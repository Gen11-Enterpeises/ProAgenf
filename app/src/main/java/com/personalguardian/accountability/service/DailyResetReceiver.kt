package com.personalguardian.accountability.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.personalguardian.accountability.GuardianApplication
import com.personalguardian.accountability.util.Constants
import com.personalguardian.accountability.util.TimeUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Fires once a day at midnight purely to prune week-old session rows
 * (usage_logs are kept per-day forever for the history report; sessions are
 * transient and safe to prune). Not required for correctness — today's totals
 * are always computed by date key — just housekeeping for a 2GB-RAM device.
 */
class DailyResetReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = GuardianApplication.from(context)
        CoroutineScope(Dispatchers.Default).launch {
            app.repository.pruneOldSessions()
        }
        scheduleNext(context)
    }

    companion object {
        fun scheduleNext(context: Context) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pendingIntent = PendingIntent.getBroadcast(
                context, 0,
                Intent(context, DailyResetReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val triggerAt = System.currentTimeMillis() + TimeUtils.millisUntilNextMidnight()
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
        }
    }
}
