package com.personalguardian.accountability.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface AppLockoutDao {
    @Query("SELECT * FROM app_lockouts WHERE packageName = :packageName LIMIT 1")
    suspend fun get(packageName: String): AppLockout?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(lockout: AppLockout)

    @Query("DELETE FROM app_lockouts WHERE packageName = :packageName")
    suspend fun clear(packageName: String)

    @Query("DELETE FROM app_lockouts WHERE lockedUntilMillis < :olderThanMillis")
    suspend fun pruneExpiredBefore(olderThanMillis: Long)
}
