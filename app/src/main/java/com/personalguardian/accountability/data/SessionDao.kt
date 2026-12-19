package com.personalguardian.accountability.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface SessionDao {

    @Insert
    suspend fun insert(session: Session): Long

    /** The currently-active session for a package, if its end time hasn't passed yet. */
    @Query(
        "SELECT * FROM sessions WHERE packageName = :packageName AND endAtMillis > :nowMillis " +
            "ORDER BY endAtMillis DESC LIMIT 1"
    )
    suspend fun getActiveSession(packageName: String, nowMillis: Long): Session?

    @Query("SELECT * FROM sessions WHERE endAtMillis > :nowMillis ORDER BY endAtMillis ASC")
    suspend fun getAllActiveSessions(nowMillis: Long): List<Session>

    @Query(
        "SELECT * FROM sessions WHERE startedAtMillis >= :dayStartMillis " +
            "AND startedAtMillis < :dayEndMillis ORDER BY startedAtMillis DESC"
    )
    fun observeSessionsForDay(dayStartMillis: Long, dayEndMillis: Long): Flow<List<Session>>

    @Query(
        "SELECT * FROM sessions WHERE startedAtMillis >= :dayStartMillis " +
            "AND startedAtMillis < :dayEndMillis"
    )
    suspend fun getSessionsForDay(dayStartMillis: Long, dayEndMillis: Long): List<Session>

    @Query("DELETE FROM sessions WHERE endAtMillis < :olderThanMillis")
    suspend fun pruneExpiredBefore(olderThanMillis: Long)
}
