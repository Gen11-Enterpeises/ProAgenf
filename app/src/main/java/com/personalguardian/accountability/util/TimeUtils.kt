package com.personalguardian.accountability.util

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object TimeUtils {
    private val dayFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    fun todayKey(nowMillis: Long = System.currentTimeMillis()): String =
        dayFormat.format(Date(nowMillis))

    fun startOfDay(nowMillis: Long = System.currentTimeMillis()): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = nowMillis
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    fun endOfDay(nowMillis: Long = System.currentTimeMillis()): Long =
        startOfDay(nowMillis) + 24L * 60 * 60 * 1000

    fun millisUntilNextMidnight(nowMillis: Long = System.currentTimeMillis()): Long =
        endOfDay(nowMillis) - nowMillis

    /** "4m 12s" style label for a remaining-duration countdown. */
    fun formatRemaining(millis: Long): String {
        val totalSeconds = (millis / 1000).coerceAtLeast(0)
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return if (minutes > 0) "${minutes}m ${seconds}s" else "${seconds}s"
    }

    /** "1h 20m" style label for an accumulated-duration total. */
    fun formatMinutes(totalMinutes: Int): String {
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        return when {
            hours > 0 && minutes > 0 -> "${hours}h ${minutes}m"
            hours > 0 -> "${hours}h"
            else -> "${minutes}m"
        }
    }
}
