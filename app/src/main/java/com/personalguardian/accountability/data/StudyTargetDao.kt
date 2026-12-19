package com.personalguardian.accountability.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface StudyTargetDao {
    @Query("SELECT * FROM study_targets WHERE dateKey = :dateKey LIMIT 1")
    fun observe(dateKey: String): Flow<StudyTarget?>

    @Query("SELECT * FROM study_targets WHERE dateKey = :dateKey LIMIT 1")
    suspend fun get(dateKey: String): StudyTarget?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(target: StudyTarget)
}
