package com.personalguardian.accountability.data

import androidx.room.Entity

/** The user's own stated study/work goal for a given day. */
@Entity(tableName = "study_targets", primaryKeys = ["dateKey"])
data class StudyTarget(
    val dateKey: String, // yyyy-MM-dd
    val targetMinutes: Int,
    val note: String? = null
)
