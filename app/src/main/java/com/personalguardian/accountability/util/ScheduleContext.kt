package com.personalguardian.accountability.util

import android.content.Context
import com.personalguardian.accountability.GuardianApplication
import com.personalguardian.accountability.calendar.CalendarClient
import com.personalguardian.accountability.drive.DriveAuthManager
import kotlinx.coroutines.flow.first

/**
 * Best-effort answer to "what should I be doing right now?" — used by the
 * scroll nudge and the post-session redirect so Guardian can remind you of
 * something concrete instead of a generic "get back to studying."
 *
 * Prefers your next not-yet-finished Google Calendar event today (if Calendar
 * is connected) over your daily study/work target's note, since a calendar
 * entry is more specific about *right now* than a once-a-day target. Falls
 * back to the target's note, then its minute goal, then null if neither is set
 * — callers should treat null as "nothing specific to say."
 */
object ScheduleContext {

    suspend fun summarize(context: Context): String? {
        val app = GuardianApplication.from(context)
        val keyStore = app.secureKeyStore

        if (keyStore.calendarEnabled && keyStore.isDriveSignedIn()) {
            val nextEvent = runCatching {
                val token = DriveAuthManager(context).getCalendarAccessToken() ?: return@runCatching null
                val now = System.currentTimeMillis()
                CalendarClient(token).listTodayEvents()
                    .filter { it.endMillis > now }
                    .minByOrNull { it.startMillis }
                    ?.title
            }.getOrNull()
            if (!nextEvent.isNullOrBlank()) return nextEvent
        }

        val target = app.repository.observeTodayTarget().first() ?: return null
        return target.note?.takeIf { it.isNotBlank() }
            ?: "your ${TimeUtils.formatMinutes(target.targetMinutes)} study target"
    }

    /**
     * The fuller "what's my whole day look like" rundown for the morning
     * greeting — unlike [summarize] (which gives just the single next thing,
     * for the scroll-nudge/redirect moments), this lists everything still
     * ahead today so "good morning" actually answers "what are today's plans."
     */
    suspend fun summarizeFullDay(context: Context): String {
        val app = GuardianApplication.from(context)
        val keyStore = app.secureKeyStore
        val parts = mutableListOf<String>()

        if (keyStore.calendarEnabled && keyStore.isDriveSignedIn()) {
            val events = runCatching {
                val token = DriveAuthManager(context).getCalendarAccessToken() ?: return@runCatching emptyList()
                val now = System.currentTimeMillis()
                CalendarClient(token).listTodayEvents().filter { it.endMillis > now }
            }.getOrNull().orEmpty()
            if (events.isNotEmpty()) {
                parts += "On your calendar: " + events.joinToString(", then ") { it.title } + "."
            }
        }

        val target = app.repository.observeTodayTarget().first()
        if (target != null) {
            val targetLine = target.note?.takeIf { it.isNotBlank() }
                ?: "a ${TimeUtils.formatMinutes(target.targetMinutes)} study target"
            parts += "Today's study goal: $targetLine."
        }

        return if (parts.isEmpty()) {
            "Nothing specific set for today yet — want to set a study target?"
        } else {
            parts.joinToString(" ")
        }
    }
}
