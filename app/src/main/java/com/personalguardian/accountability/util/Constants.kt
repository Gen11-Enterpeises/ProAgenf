package com.personalguardian.accountability.util

object Constants {
    const val PREFS_NAME = "guardian_secure_prefs"
    const val KEY_OPENAI_API_KEY = "openai_api_key"
    // Lets the AI features point at any OpenAI-compatible endpoint (OpenRouter,
    // Groq, a local server, etc.), not just api.openai.com — many free-tier
    // providers only work once you can set both of these.
    const val KEY_AI_BASE_URL = "ai_base_url"
    const val KEY_AI_MODEL = "ai_model"
    const val DEFAULT_AI_BASE_URL = "https://api.openai.com/v1/chat/completions"
    const val DEFAULT_AI_MODEL = "gpt-4o-mini"
    const val KEY_AI_ENABLED = "ai_enabled"
    const val KEY_DEFAULT_SESSION_MINUTES = "default_session_minutes"
    const val KEY_ONBOARDING_DONE = "onboarding_done"
    const val KEY_MONITORING_PAUSED = "monitoring_paused"
    const val KEY_FLOATING_BOT_ENABLED = "floating_bot_enabled"
    const val KEY_MONITOR_ALL_APPS = "monitor_all_apps"
    const val KEY_DRIVE_SYNC_ENABLED = "drive_sync_enabled"
    const val KEY_DRIVE_ACCOUNT_EMAIL = "drive_account_email"
    const val KEY_DRIVE_REPORTS_FOLDER_ID = "drive_reports_folder_id"
    const val KEY_DRIVE_AI_MEMORY_FILE_ID = "drive_ai_memory_file_id"
    const val KEY_LAST_REPORT_UPLOAD_MILLIS = "last_report_upload_millis"
    const val KEY_WAKE_UP_MINUTES_OF_DAY = "wake_up_minutes_of_day"
    const val KEY_STUDY_START_MINUTES_OF_DAY = "study_start_minutes_of_day"
    const val KEY_STUDY_END_MINUTES_OF_DAY = "study_end_minutes_of_day"
    const val KEY_MORNING_BRIEFING_MINUTES_OF_DAY = "morning_briefing_minutes_of_day"
    const val KEY_YOUTUBE_API_KEY = "youtube_api_key"
    const val KEY_CALENDAR_ENABLED = "calendar_enabled"
    const val KEY_STUDY_SESSION_MINUTES = "study_session_minutes"
    const val KEY_VOICE_REPLY_ENABLED = "voice_reply_enabled"

    const val DEFAULT_SESSION_MINUTES = 5
    const val MAX_SESSION_MINUTES = 5 // hard cap per the app's own design goal

    // A longer, separate cap for sessions opened through the "find me a lecture"
    // flow (GrantSource.STUDY_LECTURE) — these are deliberately chosen educational
    // videos, not the thing the 5-minute entertainment cap exists to limit. Still
    // capped (nothing in Guardian grants unlimited time), and still shown in full
    // in the daily report like any other session.
    const val DEFAULT_STUDY_SESSION_MINUTES = 45
    const val MAX_STUDY_SESSION_MINUTES = 180

    const val ACTION_SESSION_EXPIRED = "com.personalguardian.accountability.action.SESSION_EXPIRED"
    const val ACTION_DAILY_RESET = "com.personalguardian.accountability.action.DAILY_RESET"
    const val ACTION_STUDY_REMINDER = "com.personalguardian.accountability.action.STUDY_REMINDER"
    const val EXTRA_PACKAGE_NAME = "extra_package_name"
    const val EXTRA_TITLE = "extra_title"
    const val EXTRA_TASK_SUMMARY = "extra_task_summary"
    // Set when AiTutorActivity is opened by tapping the floating companion —
    // puts it straight into a hands-free, continuous voice back-and-forth
    // (listen -> reply -> speak -> listen again) instead of waiting for a typed
    // message or a manual mic tap.
    const val EXTRA_AUTO_LISTEN = "extra_auto_listen"
    const val ACTION_EXPLAIN_RESULT = "com.personalguardian.accountability.action.EXPLAIN_RESULT"
    const val ACTION_MORNING_BRIEFING = "com.personalguardian.accountability.action.MORNING_BRIEFING"
    const val MORNING_BRIEFING_NOTIFICATION_ID = 1003

    const val NOTIFICATION_CHANNEL_ID = "guardian_status_channel"
    const val NOTIFICATION_CHANNEL_REMINDERS = "guardian_reminders_channel"
    const val FOREGROUND_NOTIFICATION_ID = 1001
    const val STUDY_REMINDER_NOTIFICATION_ID = 1002

    // Drive REST scope: restricted to files/folders this app itself creates —
    // Guardian never requests access to the rest of your Drive.
    const val DRIVE_SCOPE = "https://www.googleapis.com/auth/drive.file"
    const val DRIVE_FOLDER_NAME = "Personal Accountability Guardian"
    const val DRIVE_AI_MEMORY_FILE_NAME = "guardian_ai_memory.json"

    // Narrowest Calendar scope that can create/read events Guardian itself makes —
    // not full calendar management, and requested only if you turn Calendar on.
    const val CALENDAR_SCOPE = "https://www.googleapis.com/auth/calendar.events"

    // The ChatGPT app's own package name, for the best-effort "send this to
    // ChatGPT" automation (see automation/ChatGptAutomator.kt).
    const val CHATGPT_PACKAGE = "com.openai.chatgpt"

    const val YOUTUBE_PACKAGE = "com.google.android.youtube"

    // Content classification (useful vs. wasted, via on-screen TITLE text only —
    // see ContentClassifier) now defaults ON for every newly-monitored app, not
    // just YouTube, per the user's own choice to broaden it. The one line that
    // does NOT move: messaging and browser apps are excluded in code, not just by
    // default — see NEVER_CLASSIFY_PACKAGES below. There, Guardian never reads
    // on-screen text at all, the toggle doesn't exist in the UI, and no setting
    // can turn it on, because that text could be a private message or a password
    // field rather than a video title.
    /** GPay's package name, named once so every place that needs to special-case
     * it (ALWAYS_ALLOWED_PACKAGES, NEVER_CLASSIFY_PACKAGES, the voice "read my
     * screen" guard) stays in sync. Declared above every set that references it —
     * Kotlin requires a property to be defined before use within the same
     * object's initializers, const or not. */
    const val GPAY_PACKAGE = "com.google.android.apps.nbu.paisa.user"

    val NEVER_CLASSIFY_PACKAGES = setOf(
        "com.whatsapp", "com.whatsapp.w4b",
        "com.facebook.orca", "com.facebook.mlite",
        "org.telegram.messenger", "org.thoughtcrime.securesms", // Telegram, Signal
        "com.google.android.apps.messaging", "com.android.mms",
        "com.google.android.gm", "com.microsoft.office.outlook", // email
        "com.android.chrome", "com.chrome.beta", "com.chrome.dev",
        "org.mozilla.firefox", "com.opera.browser", "com.UCMobile.intl",
        "com.android.browser", "com.sec.android.app.sbrowser",
        "com.openai.chatgpt", // its own conversation content stays unread too
        // GPay too — same hard line, and the same "explain/read what's on
        // screen" command must refuse it rather than screenshot it, even when
        // asked directly in the moment.
        GPAY_PACKAGE
    )

    // Packages that must never be blocked, whatever the user selects, so essential
    // phone functions (calls, emergency dialer, SMS) are always reachable.
    val ALWAYS_ALLOWED_PACKAGES = setOf(
        "com.android.phone",
        "com.android.server.telecom",
        "com.android.dialer",
        "com.google.android.dialer",
        "com.android.emergency",
        "com.android.mms",
        "com.google.android.apps.messaging",
        "com.personalguardian.accountability",
        "com.personalguardian.accountability.debug",
        "com.android.settings",
        "com.android.systemui",
        // GPay runs its own security check against any accessibility service
        // being enabled at all — gating it on top of that would only add
        // friction to a check that's already happening on GPay's side, so
        // it's always left alone, in both monitor-all and pick-your-own mode.
        // It can never carry a lockout either (see GuardianRepository.lockApp).
        GPAY_PACKAGE,
        // Home screens/launchers — gating "opening your home screen" makes no
        // sense, and would otherwise trip "monitor every app" mode constantly.
        "com.google.android.apps.nexuslauncher",
        "com.android.launcher3",
        "com.sec.android.app.launcher",
        "com.miui.home",
        "com.oneplus.launcher"
    )
}
