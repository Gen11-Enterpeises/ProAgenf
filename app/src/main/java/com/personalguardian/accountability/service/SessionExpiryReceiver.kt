package com.personalguardian.accountability.service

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

/**
 * Fires when a scroll-nudge-granted 5-minute session (see ScrollNudgeActivity
 * and AutoCloseScheduler) runs out: the "waste 5 minutes, then get pulled back
 * to what you should be doing" loop the user asked for. Session state itself
 * still lives in Room as absolute timestamps (see Session.kt) — this receiver
 * only drives the one-off "time's up" UI/voice moment, nothing enforcement-
 * related depends on it firing.
 */
class SessionExpiryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val taskSummary = intent.getStringExtra(Constants.EXTRA_TASK_SUMMARY)

        // Best path: the live accessibility service leaves the app and opens
        // the tutor directly (see its own doc comment for why this routing,
        // not a direct startActivity here, is used).
        GuardianAccessibilityService.redirectToStudy(taskSummary)

        // Always shown too, regardless of whether the above worked — a visible,
        // tappable guarantee rather than a silent best-effort redirect.
        val message = if (taskSummary.isNullOrBlank()) {
            "Time's up — back to studying."
        } else {
            "Time's up — back to: $taskSummary"
        }
        showNotification(context, message)

        val app = GuardianApplication.from(context)
        if (app.secureKeyStore.voiceReplyEnabled) {
            app.voiceController.speak(message)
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
            .setContentTitle("Study time")
            .setContentText(message)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()
        val manager = context.getSystemService(NotificationManager::class.java)
        manager?.notify(Constants.STUDY_REMINDER_NOTIFICATION_ID + 2, notification)
    }
}
