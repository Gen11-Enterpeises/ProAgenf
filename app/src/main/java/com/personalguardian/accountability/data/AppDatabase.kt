package com.personalguardian.accountability.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [MonitoredApp::class, Session::class, UsageLog::class, StudyTarget::class, AppLockout::class],
    version = 3,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun monitoredAppDao(): MonitoredAppDao
    abstract fun sessionDao(): SessionDao
    abstract fun usageLogDao(): UsageLogDao
    abstract fun studyTargetDao(): StudyTargetDao
    abstract fun appLockoutDao(): AppLockoutDao

    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "guardian.db"
                )
                    // Pre-release schema change (added content-classification columns).
                    // Nothing irreplaceable lives in usage history, so a destructive
                    // migration is acceptable rather than hand-writing a migration path.
                    .fallbackToDestructiveMigration()
                    .build().also { INSTANCE = it }
            }
    }
}
