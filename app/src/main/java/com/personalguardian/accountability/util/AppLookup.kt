package com.personalguardian.accountability.util

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

/**
 * Best-effort "open an app by name" lookup for the AI tutor's generic "open
 * X" command (Calendar, Clock, YouTube, or anything else installed) — always
 * followed by an explicit yes/no confirmation in chat before anything is
 * actually launched (see AiTutorActivity), per "open any other app WITH MY
 * PERMISSION." Only sees apps with a home-screen icon — the same visibility
 * Guardian already has via its existing <queries> launcher-intent declaration
 * in the manifest, nothing broader.
 */
object AppLookup {

    data class Found(val packageName: String, val label: String)

    fun find(context: Context, query: String): Found? {
        val needle = query.trim().lowercase()
        if (needle.isBlank()) return null

        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveInfos = pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)

        val candidates = resolveInfos
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != context.packageName } // never offer to "open" Guardian itself this way
            .map { Found(it.packageName, pm.getApplicationLabel(it).toString()) }

        return candidates.firstOrNull { it.label.equals(needle, ignoreCase = true) }
            ?: candidates.firstOrNull { it.label.lowercase().contains(needle) }
            ?: candidates.firstOrNull { needle.contains(it.label.lowercase()) }
    }
}
