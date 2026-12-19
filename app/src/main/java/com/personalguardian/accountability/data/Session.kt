package com.personalguardian.accountability.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A granted entertainment-app session. Stored as absolute epoch-millis timestamps
 * (not a countdown held in memory), so a session's remaining time is always
 * recomputed as `endAtMillis - now()` — meaning it survives the app being killed,
 * the phone being rebooted, or Guardian's own process restarting.
 */
@Entity(tableName = "sessions")
data class Session(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val packageName: String,
    val startedAtMillis: Long,
    val endAtMillis: Long,
    val grantedVia: GrantSource,
    val reasonText: String? = null,
    val wasEmergencyOverride: Boolean = false
)

enum class GrantSource {
    MANUAL,
    AI_ASSISTED,
    EMERGENCY_OVERRIDE,
    /** Opened via the "find me a lecture" voice/text command — a deliberately
     * chosen educational video, capped at MAX_STUDY_SESSION_MINUTES rather than
     * the 5-minute entertainment cap. */
    STUDY_LECTURE
}
