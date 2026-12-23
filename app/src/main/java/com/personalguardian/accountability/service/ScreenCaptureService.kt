package com.personalguardian.accountability.service

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import com.personalguardian.accountability.R
import com.personalguardian.accountability.util.Constants

/** Android 10+ only allows a screen capture while a foreground service of type
 * mediaProjection is running. It lives for one screenshot and then stops. */
class ScreenCaptureService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val notification = NotificationCompat.Builder(this, Constants.NOTIFICATION_CHANNEL_REMINDERS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Taking one screenshot")
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        val ready = onReady
        onReady = null
        Handler(Looper.getMainLooper()).post { ready?.invoke() }
        return START_NOT_STICKY
    }

    companion object {
        private const val NOTIFICATION_ID = 9101
        var onReady: (() -> Unit)? = null
    }
}
