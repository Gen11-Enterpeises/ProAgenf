package com.personalguardian.accountability.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * An app the user has explicitly chosen to limit (e.g. Instagram, YouTube).
 * Apps NOT in this table are never touched, timed or blocked by Guardian.
 */
@Entity(tableName = "monitored_apps")
data class MonitoredApp(
    @PrimaryKey val packageName: String,
    val label: String,
    val isEnabled: Boolean = true,
    val defaultSessionMinutes: Int = 5,
    /** When true, Guardian reads the on-screen TITLE text (never a screenshot)
     * while a session is active in this app, to split time into useful vs.
     * wasted — opt-in per app, off by default. */
    val classifyContent: Boolean = false
)
