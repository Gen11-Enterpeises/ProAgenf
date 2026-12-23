package com.personalguardian.accountability.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.personalguardian.accountability.util.Constants

/**
 * Wraps EncryptedSharedPreferences (AES-256-GCM, key held in the Android Keystore).
 * This is the ONLY place the user's own OpenAI key is stored — entered by the user at
 * runtime in Settings, never hardcoded or committed anywhere in source or CI config.
 */
class SecureKeyStore(context: Context) {

    private val prefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        EncryptedSharedPreferences.create(
            context,
            Constants.PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    var openAiApiKey: String?
        get() = prefs.getString(Constants.KEY_OPENAI_API_KEY, null)
        set(value) = prefs.edit().putString(Constants.KEY_OPENAI_API_KEY, value).apply()

    /** Defaults to OpenAI's own endpoint, but any OpenAI-compatible provider
     * (OpenRouter, Groq, a self-hosted server, etc.) works if you point this
     * at its /chat/completions URL and set [aiModel] to a model name it serves. */
    var aiBaseUrl: String
        get() = prefs.getString(Constants.KEY_AI_BASE_URL, null)?.takeIf { it.isNotBlank() }
            ?: Constants.DEFAULT_AI_BASE_URL
        set(value) = prefs.edit().putString(Constants.KEY_AI_BASE_URL, value).apply()

    var aiModel: String
        get() = prefs.getString(Constants.KEY_AI_MODEL, null)?.takeIf { it.isNotBlank() }
            ?: Constants.DEFAULT_AI_MODEL
        set(value) = prefs.edit().putString(Constants.KEY_AI_MODEL, value).apply()

    var aiEnabled: Boolean
        get() = prefs.getBoolean(Constants.KEY_AI_ENABLED, false)
        set(value) = prefs.edit().putBoolean(Constants.KEY_AI_ENABLED, value).apply()

    var defaultSessionMinutes: Int
        get() = prefs.getInt(Constants.KEY_DEFAULT_SESSION_MINUTES, Constants.DEFAULT_SESSION_MINUTES)
        set(value) = prefs.edit()
            .putInt(Constants.KEY_DEFAULT_SESSION_MINUTES, value.coerceAtMost(Constants.MAX_SESSION_MINUTES))
            .apply()

    var onboardingDone: Boolean
        get() = prefs.getBoolean(Constants.KEY_ONBOARDING_DONE, false)
        set(value) = prefs.edit().putBoolean(Constants.KEY_ONBOARDING_DONE, value).apply()

    /** When true, the accessibility service, gate screen and floating bot all go
     * fully inert — the user's own "freeze" switch. */
    var monitoringPaused: Boolean
        get() = prefs.getBoolean(Constants.KEY_MONITORING_PAUSED, false)
        set(value) = prefs.edit().putBoolean(Constants.KEY_MONITORING_PAUSED, value).apply()

    var floatingBotEnabled: Boolean
        get() = prefs.getBoolean(Constants.KEY_FLOATING_BOT_ENABLED, true)
        set(value) = prefs.edit().putBoolean(Constants.KEY_FLOATING_BOT_ENABLED, value).apply()

    /** On by default: every app counts for the distraction check-in, so there's
     * nothing to hand-pick. Constants.ALWAYS_ALLOWED_PACKAGES (GPay, launchers,
     * dialer, Guardian itself, etc.) are still always exempt either way. Turn
     * this off to fall back to the per-app list from AppSelectionActivity. */
    var monitorAllApps: Boolean
        get() = prefs.getBoolean(Constants.KEY_MONITOR_ALL_APPS, true)
        set(value) = prefs.edit().putBoolean(Constants.KEY_MONITOR_ALL_APPS, value).apply()

    var driveSyncEnabled: Boolean
        get() = prefs.getBoolean(Constants.KEY_DRIVE_SYNC_ENABLED, false)
        set(value) = prefs.edit().putBoolean(Constants.KEY_DRIVE_SYNC_ENABLED, value).apply()

    var driveAccountEmail: String?
        get() = prefs.getString(Constants.KEY_DRIVE_ACCOUNT_EMAIL, null)
        set(value) = prefs.edit().putString(Constants.KEY_DRIVE_ACCOUNT_EMAIL, value).apply()

    var driveReportsFolderId: String?
        get() = prefs.getString(Constants.KEY_DRIVE_REPORTS_FOLDER_ID, null)
        set(value) = prefs.edit().putString(Constants.KEY_DRIVE_REPORTS_FOLDER_ID, value).apply()

    var driveAiMemoryFileId: String?
        get() = prefs.getString(Constants.KEY_DRIVE_AI_MEMORY_FILE_ID, null)
        set(value) = prefs.edit().putString(Constants.KEY_DRIVE_AI_MEMORY_FILE_ID, value).apply()

    var lastReportUploadMillis: Long
        get() = prefs.getLong(Constants.KEY_LAST_REPORT_UPLOAD_MILLIS, 0L)
        set(value) = prefs.edit().putLong(Constants.KEY_LAST_REPORT_UPLOAD_MILLIS, value).apply()

    /** Minutes-since-midnight, or -1 if not set. */
    var wakeUpMinutesOfDay: Int
        get() = prefs.getInt(Constants.KEY_WAKE_UP_MINUTES_OF_DAY, -1)
        set(value) = prefs.edit().putInt(Constants.KEY_WAKE_UP_MINUTES_OF_DAY, value).apply()

    var studyStartMinutesOfDay: Int
        get() = prefs.getInt(Constants.KEY_STUDY_START_MINUTES_OF_DAY, -1)
        set(value) = prefs.edit().putInt(Constants.KEY_STUDY_START_MINUTES_OF_DAY, value).apply()

    var studyEndMinutesOfDay: Int
        get() = prefs.getInt(Constants.KEY_STUDY_END_MINUTES_OF_DAY, -1)
        set(value) = prefs.edit().putInt(Constants.KEY_STUDY_END_MINUTES_OF_DAY, value).apply()

    /** Minutes-since-midnight for Guardian's OWN "good morning" briefing alarm —
     * deliberately separate from [wakeUpMinutesOfDay], which only opens the
     * phone's own Clock app. Guardian has no way to know when a Clock-app alarm
     * actually rings (no public API for that), so the morning greeting needs its
     * own, Guardian-owned alarm to be able to fire automatically at all. */
    var morningBriefingMinutesOfDay: Int
        get() = prefs.getInt(Constants.KEY_MORNING_BRIEFING_MINUTES_OF_DAY, -1)
        set(value) = prefs.edit().putInt(Constants.KEY_MORNING_BRIEFING_MINUTES_OF_DAY, value).apply()

    /** Your own free YouTube Data API v3 key, for the "find me a lecture" voice/
     * text command. Entered by you in Settings, never hardcoded, same pattern as
     * the OpenAI key. */
    var youtubeApiKey: String?
        get() = prefs.getString(Constants.KEY_YOUTUBE_API_KEY, null)
        set(value) = prefs.edit().putString(Constants.KEY_YOUTUBE_API_KEY, value).apply()

    fun hasYoutubeKey(): Boolean = !youtubeApiKey.isNullOrBlank()

    fun clearYoutubeKey() {
        prefs.edit().remove(Constants.KEY_YOUTUBE_API_KEY).apply()
    }

    /** Whether Guardian should also request Calendar access the next time you sign
     * in with Google — off (and unrequested) until you turn this on yourself. */
    var calendarEnabled: Boolean
        get() = prefs.getBoolean(Constants.KEY_CALENDAR_ENABLED, false)
        set(value) = prefs.edit().putBoolean(Constants.KEY_CALENDAR_ENABLED, value).apply()

    var studySessionMinutes: Int
        get() = prefs.getInt(Constants.KEY_STUDY_SESSION_MINUTES, Constants.DEFAULT_STUDY_SESSION_MINUTES)
        set(value) = prefs.edit()
            .putInt(Constants.KEY_STUDY_SESSION_MINUTES, value.coerceIn(1, Constants.MAX_STUDY_SESSION_MINUTES))
            .apply()

    /** Whether the AI Tutor/Assistant should speak its replies aloud (on-device
     * text-to-speech) in addition to showing them as text. */
    var voiceReplyEnabled: Boolean
        get() = prefs.getBoolean(Constants.KEY_VOICE_REPLY_ENABLED, false)
        set(value) = prefs.edit().putBoolean(Constants.KEY_VOICE_REPLY_ENABLED, value).apply()

    var fishApiKey: String?
        get() = prefs.getString("fish_api_key", null)
        set(value) = prefs.edit().putString("fish_api_key", value).apply()

    /** Optional Fish Audio voice (reference_id). Blank uses their default voice. */
    var fishVoiceId: String?
        get() = prefs.getString("fish_voice_id", null)
        set(value) = prefs.edit().putString("fish_voice_id", value).apply()

    var studyBlockEnabled: Boolean
        get() = prefs.getBoolean("study_block_enabled", false)
        set(value) = prefs.edit().putBoolean("study_block_enabled", value).apply()

    var studyBlockStart: Int
        get() = prefs.getInt("study_block_start", 18 * 60)
        set(value) = prefs.edit().putInt("study_block_start", value).apply()

    var studyBlockEnd: Int
        get() = prefs.getInt("study_block_end", 21 * 60)
        set(value) = prefs.edit().putInt("study_block_end", value).apply()

    /** YouTube is left out by default because the lecture finder opens it. */
    var studyBlockApps: Set<String>
        get() = prefs.getStringSet("study_block_apps", null)?.toSet() ?: setOf(
            "com.instagram.android", "com.facebook.katana", "com.snapchat.android",
            "com.twitter.android", "com.reddit.frontpage", "com.netflix.mediaclient"
        )
        set(value) = prefs.edit().putStringSet("study_block_apps", value).apply()

    fun hasAiKey(): Boolean = !openAiApiKey.isNullOrBlank()

    fun clearAiKey() {
        prefs.edit().remove(Constants.KEY_OPENAI_API_KEY).apply()
    }

    fun isDriveSignedIn(): Boolean = !driveAccountEmail.isNullOrBlank()

    fun clearDriveAccount() {
        prefs.edit()
            .remove(Constants.KEY_DRIVE_ACCOUNT_EMAIL)
            .remove(Constants.KEY_DRIVE_REPORTS_FOLDER_ID)
            .remove(Constants.KEY_DRIVE_AI_MEMORY_FILE_ID)
            .apply()
    }
}
