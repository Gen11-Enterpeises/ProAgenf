package com.personalguardian.accountability.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import com.personalguardian.accountability.GuardianApplication
import com.personalguardian.accountability.R
import com.personalguardian.accountability.ui.MainActivity
import com.personalguardian.accountability.util.Constants
import com.personalguardian.accountability.util.TimeUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * A persistent, visible foreground service with one job: keep Guardian's process
 * alive so session countdowns stay accurate, and show the user — transparently,
 * in the notification itself — how much distraction time they've used today.
 * This is never hidden or disguised: the notification always says what it is.
 */
class GuardianForegroundService : Service() {

    private var job: Job? = null
    private val scope = CoroutineScope(Dispatchers.Default)
    private val handler = Handler(Looper.getMainLooper())
    private val floatingBot by lazy { FloatingBotController(applicationContext) }

    override fun onCreate() {
        super.onCreate()
        startForegroundWithTypes(buildNotification("Guardian is active"))
        startRefreshLoop()
        showOrRefreshFloatingBot()
    }

    /**
     * Declaring only "specialUse" here (no "microphone") is what was silently
     * breaking the floater's hearing: from Android 14 on, mic capture from a
     * background process (you tapped the orb while Instagram, not Guardian,
     * was in front) is only allowed when the foreground service that's keeping
     * the app alive declares the microphone type — otherwise SpeechRecognizer's
     * underlying AudioRecord never actually captures anything and every listen
     * attempt ends in onError, which is exactly what "I'll stop listening for
     * now" meant. specialUse is still declared too, since that's what covers
     * the plain "keep session timers accurate" reason this service exists.
     */
    private fun startForegroundWithTypes(notification: Notification) {
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> startForeground(
                Constants.FOREGROUND_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> startForeground(
                Constants.FOREGROUND_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
            else -> startForeground(Constants.FOREGROUND_NOTIFICATION_ID, notification)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_REFRESH_BOT) {
            showOrRefreshFloatingBot()
        }
        return START_STICKY
    }

    private fun showOrRefreshFloatingBot() {
        val keyStore = GuardianApplication.from(applicationContext).secureKeyStore
        handler.post {
            if (keyStore.floatingBotEnabled) {
                floatingBot.show(keyStore)
            } else {
                floatingBot.hide()
            }
        }
    }

    private fun startRefreshLoop() {
        job?.cancel()
        job = scope.launch {
            val app = GuardianApplication.from(applicationContext)
            while (true) {
                val usedMinutes = app.repository.totalDistractionMinutesToday()
                val text = "Distraction time used today: ${TimeUtils.formatMinutes(usedMinutes)}"
                handler.post {
                    val manager = getSystemService(NotificationManager::class.java)
                    manager?.notify(Constants.FOREGROUND_NOTIFICATION_ID, buildNotification(text))
                }
                kotlinx.coroutines.delay(30_000)
            }
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, Constants.NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    override fun onDestroy() {
        job?.cancel()
        floatingBot.hide()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_REFRESH_BOT = "com.personalguardian.accountability.action.REFRESH_BOT"

        fun start(context: Context) {
            val intent = Intent(context, GuardianForegroundService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        /** Call after the pause toggle or the "show floating bot" setting changes. */
        fun refreshFloatingBot(context: Context) {
            val intent = Intent(context, GuardianForegroundService::class.java).setAction(ACTION_REFRESH_BOT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
