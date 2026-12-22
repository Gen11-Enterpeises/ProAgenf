package com.personalguardian.accountability.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A self-imposed, voice-or-UI-triggered block on one app: "block Instagram for
 * an hour" plants one of these, and until [lockedUntilMillis] passes, the
 * accessibility service kicks you straight back to the home screen the moment
 * that package comes to the foreground — no check-in override, no gate to
 * click past (see GuardianAccessibilityService.handleWindowStateChanged).
 *
 * Separate from [MonitoredApp]/[Session] on purpose: a lockout is a harder,
 * time-boxed commitment the user asks for in the moment, not the everyday
 * "5 minutes, then a check-in" budget those two model. An app can be locked
 * out whether or not it's in the monitored-apps table at all.
 */
@Entity(tableName = "app_lockouts")
data class AppLockout(
    @PrimaryKey val packageName: String,
    val lockedUntilMillis: Long
)
