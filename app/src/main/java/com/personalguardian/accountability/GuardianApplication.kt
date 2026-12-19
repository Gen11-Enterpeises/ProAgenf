package com.personalguardian.accountability

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.personalguardian.accountability.data.AppDatabase
import com.personalguardian.accountability.repository.GuardianRepository
import com.personalguardian.accountability.security.SecureKeyStore

class GuardianApplication : Application() {

    lateinit var database: AppDatabase
        private set
    lateinit var secureKeyStore: SecureKeyStore
        private set
    lateinit var repository: GuardianRepository
        private set

    /** A single app-lifetime instance for ad hoc "speak this" calls that aren't
     * tied to a specific Activity (e.g. ScreenCaptureActivity's "explain this"
     * result, delivered after that activity has already finished) — a
     * throwaway VoiceController per call risks the TextToSpeech engine being
     * garbage-collected mid-utterance since nothing else holds a reference to it. */
    val voiceController: com.personalguardian.accountability.voice.VoiceController by lazy {
        com.personalguardian.accountability.voice.VoiceController(this)
    }

    override fun onCreate() {
        super.onCreate()
        database = AppDatabase.getInstance(this)
        secureKeyStore = SecureKeyStore(this)
        repository = GuardianRepository(database, secureKeyStore)
        createNotificationChannel()
        createReminderChannel()

        if (secureKeyStore.driveSyncEnabled && secureKeyStore.isDriveSignedIn()) {
            com.personalguardian.accountability.work.DriveSyncScheduler.schedule(this)
        }
    }

    private fun createReminderChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                com.personalguardian.accountability.util.Constants.NOTIFICATION_CHANNEL_REMINDERS,
                "Study reminders",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Study session start/end reminders you've set"
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                com.personalguardian.accountability.util.Constants.NOTIFICATION_CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_description)
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    companion object {
        fun from(context: android.content.Context): GuardianApplication =
            context.applicationContext as GuardianApplication
    }
}
