package com.personalguardian.accountability.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface UsageLogDao {

    @Query("SELECT * FROM usage_logs WHERE dateKey = :dateKey")
    fun observeForDay(dateKey: String): Flow<List<UsageLog>>

    @Query("SELECT * FROM usage_logs WHERE dateKey = :dateKey")
    suspend fun getForDay(dateKey: String): List<UsageLog>

    @Query("SELECT * FROM usage_logs WHERE dateKey = :dateKey AND packageName = :packageName LIMIT 1")
    suspend fun get(dateKey: String, packageName: String): UsageLog?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(log: UsageLog)

    @Query(
        "SELECT * FROM usage_logs WHERE dateKey >= :fromKey AND dateKey <= :toKey ORDER BY dateKey ASC"
    )
    fun observeRange(fromKey: String, toKey: String): Flow<List<UsageLog>>

    @Query(
        "SELECT * FROM usage_logs WHERE dateKey >= :fromKey AND dateKey <= :toKey ORDER BY dateKey ASC"
    )
    suspend fun getRange(fromKey: String, toKey: String): List<UsageLog>

    /** Used after a confirmed Drive upload to keep only the current week locally. */
    @Query("DELETE FROM usage_logs WHERE dateKey < :cutoffKey")
    suspend fun deleteOlderThan(cutoffKey: String)
}
