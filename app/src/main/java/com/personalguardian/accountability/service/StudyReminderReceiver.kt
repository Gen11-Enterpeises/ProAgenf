package com.personalguardian.accountability.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.personalguardian.accountability.R
import com.personalguardian.accountability.ui.MainActivity
import com.personalguardian.accountability.util.Constants
import java.util.Calendar

/**
 * Fires a local notification for a study-session reminder (start or end time)
 * the user set in Alarms, then reschedules itself ~24h later. Purely local —
 * no network, no server, just AlarmManager + a notification.
 */
class StudyReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val message = intent.getStringExtra(EXTRA_MESSAGE) ?: "Study time"
        val minutesOfDay = intent.getIntExtra(EXTRA_MINUTES_OF_DAY, -1)

        val notification = NotificationCompat.Builder(context, Constants.NOTIFICATION_CHANNEL_REMINDERS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Guardian")
            .setContentText(message)
            .setAutoCancel(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    context, 0, Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
            .build()

        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        manager?.notify(Constants.STUDY_REMINDER_NOTIFICATION_ID + minutesOfDay, notification)

        if (minutesOfDay >= 0) scheduleNext(context, minutesOfDay, message)
    }

    companion object {
        private const val EXTRA_MESSAGE = "extra_message"
        private const val EXTRA_MINUTES_OF_DAY = "extra_minutes_of_day"

        /** Schedules (or re-schedules) a daily reminder at the given minutes-since-midnight. */
        fun schedule(context: Context, minutesOfDay: Int, message: String) {
            if (minutesOfDay < 0) return
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

            val cal = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, minutesOfDay / 60)
                set(Calendar.MINUTE, minutesOfDay % 60)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
            }

            val intent = Intent(context, StudyReminderReceiver::class.java).apply {
                putExtra(EXTRA_MESSAGE, message)
                putExtra(EXTRA_MINUTES_OF_DAY, minutesOfDay)
            }
            val pendingIntent = PendingIntent.getBroadcast(
                context, minutesOfDay, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pendingIntent)
        }

        fun cancel(context: Context, minutesOfDay: Int) {
            if (minutesOfDay < 0) return
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pendingIntent = PendingIntent.getBroadcast(
                context, minutesOfDay, Intent(context, StudyReminderReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            alarmManager.cancel(pendingIntent)
        }
    }
}
