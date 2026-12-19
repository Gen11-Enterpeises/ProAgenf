package com.personalguardian.accountability.service

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.personalguardian.accountability.GuardianApplication
import com.personalguardian.accountability.R
import com.personalguardian.accountability.ui.AiTutorActivity
import com.personalguardian.accountability.util.Constants
import com.personalguardian.accountability.util.ScheduleContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Calendar

/**
 * Guardian's OWN "good morning" alarm — separate from whatever alarm you set
 * in the phone's stock Clock app (AlarmsActivity's wake-up time only opens
 * that app; there's no public Android API that tells a third-party app when a
 * Clock-app alarm actually rings). This is a normal AlarmManager alarm Guardian
 * schedules and owns itself, at a time you set, specifically so an automatic
 * morning greeting is possible at all. It speaks and shows today's plan
 * (calendar events + study target), then reschedules itself ~24h later.
 *
 * The same greeting is also available on demand — say or type "good morning"
 * to Guardian any time (see AiTutorActivity) — since this is a fixed daily
 * alarm, not a passive "always listening for the phrase" wake-word (that would
 * need a persistent background microphone listener, which Guardian does not
 * run, by design).
 */
class MorningBriefingReceiver : BroadcastReceiver() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val pendingResult = goAsync()
        scope.launch {
            try {
                val plan = ScheduleContext.summarizeFullDay(appContext)
                val message = "Good morning! $plan"
                showNotification(appContext, message)

                val app = GuardianApplication.from(appContext)
                if (app.secureKeyStore.voiceReplyEnabled) {
                    app.voiceController.speak(message)
                }
            } finally {
                val minutesOfDay = GuardianApplication.from(appContext).secureKeyStore.morningBriefingMinutesOfDay
                if (minutesOfDay >= 0) schedule(appContext, minutesOfDay)
                pendingResult.finish()
            }
        }
    }

    private fun showNotification(context: Context, message: String) {
        val pendingIntent = PendingIntent.getActivity(
            context, 0,
            Intent(context, AiTutorActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = NotificationCompat.Builder(context, Constants.NOTIFICATION_CHANNEL_REMINDERS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Good morning")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()
        val manager = context.getSystemService(NotificationManager::class.java)
        manager?.notify(Constants.MORNING_BRIEFING_NOTIFICATION_ID, notification)
    }

    companion object {
        /** Schedules (or re-schedules) the daily morning-briefing alarm at the
         * given minutes-since-midnight. Pass -1 to leave it unset (see [cancel]
         * to actually turn an existing one off). */
        fun schedule(context: Context, minutesOfDay: Int) {
            if (minutesOfDay < 0) return
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

            val cal = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, minutesOfDay / 60)
                set(Calendar.MINUTE, minutesOfDay % 60)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
            }

            val pendingIntent = pendingIntent(context)
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pendingIntent)
        }

        fun cancel(context: Context) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            alarmManager.cancel(pendingIntent(context))
        }

        private fun pendingIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context, 0, Intent(context, MorningBriefingReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }
}
