package com.personalguardian.accountability.data

import androidx.room.Entity

/**
 * One row per (day, package): running total of minutes actually spent in that
 * monitored app, aggregated as sessions are used up. This is what the daily
 * report and the productivity comparison are built from.
 */
@Entity(tableName = "usage_logs", primaryKeys = ["dateKey", "packageName"])
data class UsageLog(
    val dateKey: String, // yyyy-MM-dd, device-local
    val packageName: String,
    val minutesUsed: Int = 0,
    val sessionsGranted: Int = 0,
    val overridesUsed: Int = 0,
    // Title-based classification breakdown (opt-in, see MonitoredApp.classifyContent).
    // usefulMinutes + wasteMinutes + unknownMinutes should track minutesUsed for
    // classify-enabled apps; apps without classification leave all three at 0.
    val usefulMinutes: Int = 0,
    val wasteMinutes: Int = 0,
    val unknownMinutes: Int = 0
)
