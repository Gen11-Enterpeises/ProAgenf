package com.personalguardian.accountability.repository

import com.personalguardian.accountability.data.*
import com.personalguardian.accountability.security.SecureKeyStore
import com.personalguardian.accountability.util.Constants
import com.personalguardian.accountability.util.TimeUtils
import kotlinx.coroutines.flow.Flow

/**
 * Single entry point for all session / monitoring / reporting logic, so the
 * Accessibility Service, the gate screen and the UI all agree on one source of truth.
 */
class GuardianRepository(
    private val db: AppDatabase,
    private val keyStore: SecureKeyStore
) {
    private val monitoredAppDao = db.monitoredAppDao()
    private val sessionDao = db.sessionDao()
    private val usageLogDao = db.usageLogDao()
    private val studyTargetDao = db.studyTargetDao()
    private val appLockoutDao = db.appLockoutDao()

    // ---- Monitored apps -----------------------------------------------------

    fun observeMonitoredApps(): Flow<List<MonitoredApp>> = monitoredAppDao.observeAll()

    suspend fun setMonitored(packageName: String, label: String, enabled: Boolean) {
        val existing = monitoredAppDao.getByPackage(packageName)
        monitoredAppDao.upsert(
            MonitoredApp(
                packageName = packageName,
                label = label,
                isEnabled = enabled,
                defaultSessionMinutes = keyStore.defaultSessionMinutes,
                // Classification now defaults ON for any app you choose to monitor
                // (not just YouTube) — EXCEPT messaging/browser apps, which can
                // never be turned on, here or in the UI. See NEVER_CLASSIFY_PACKAGES.
                classifyContent = existing?.classifyContent
                    ?: (packageName !in Constants.NEVER_CLASSIFY_PACKAGES)
            )
        )
    }

    suspend fun setClassifyContent(packageName: String, enabled: Boolean) {
        if (packageName in Constants.NEVER_CLASSIFY_PACKAGES) return // hard line, not a preference
        val existing = monitoredAppDao.getByPackage(packageName) ?: return
        monitoredAppDao.upsert(existing.copy(classifyContent = enabled))
    }

    suspend fun isMonitored(packageName: String): Boolean {
        if (packageName in Constants.ALWAYS_ALLOWED_PACKAGES) return false
        // Default mode: every app counts except the always-allowed list above
        // (GPay, launchers, dialer, Guardian itself) — no hand-picking needed.
        // Switching this off in Settings falls back to the per-app list the
        // user builds in AppSelectionActivity, same as before.
        if (keyStore.monitorAllApps) return true
        val app = monitoredAppDao.getByPackage(packageName) ?: return false
        return app.isEnabled
    }

    /** False if the app isn't monitored, doesn't have content-classification
     * turned on, or is a messaging/browser app Guardian never reads regardless
     * of any stored setting. */
    suspend fun isClassifyEnabled(packageName: String): Boolean {
        if (packageName in Constants.NEVER_CLASSIFY_PACKAGES) return false
        return monitoredAppDao.getByPackage(packageName)?.let { it.isEnabled && it.classifyContent } ?: false
    }

    // ---- Sessions ------------------------------------------------------------

    /** Null if there is no live (unexpired) session for this package right now. */
    suspend fun getActiveSession(packageName: String): Session? =
        sessionDao.getActiveSession(packageName, System.currentTimeMillis())

    suspend fun remainingMillis(packageName: String): Long {
        val session = getActiveSession(packageName) ?: return 0
        return (session.endAtMillis - System.currentTimeMillis()).coerceAtLeast(0)
    }

    /**
     * Grants a new session. Session length is hard-capped at
     * [Constants.MAX_SESSION_MINUTES] (5 minutes) regardless of what's requested,
     * per the app's own design goal — this cap lives in code the user can read and
     * change themselves; Guardian never pretends it's unchangeable.
     */
    suspend fun grantSession(
        packageName: String,
        source: GrantSource,
        reasonText: String?,
        minutes: Int = keyStore.defaultSessionMinutes
    ): Session {
        val cappedMinutes = if (source == GrantSource.STUDY_LECTURE) {
            minutes.coerceIn(1, Constants.MAX_STUDY_SESSION_MINUTES)
        } else {
            minutes.coerceIn(1, Constants.MAX_SESSION_MINUTES)
        }
        val now = System.currentTimeMillis()
        val session = Session(
            packageName = packageName,
            startedAtMillis = now,
            endAtMillis = now + cappedMinutes * 60_000L,
            grantedVia = source,
            reasonText = reasonText,
            wasEmergencyOverride = source == GrantSource.EMERGENCY_OVERRIDE
        )
        val id = sessionDao.insert(session)

        val dateKey = TimeUtils.todayKey(now)
        val existing = usageLogDao.get(dateKey, packageName)
        usageLogDao.upsert(
            (existing ?: UsageLog(dateKey = dateKey, packageName = packageName)).copy(
                minutesUsed = (existing?.minutesUsed ?: 0) + cappedMinutes,
                sessionsGranted = (existing?.sessionsGranted ?: 0) + 1,
                overridesUsed = (existing?.overridesUsed ?: 0) +
                    if (source == GrantSource.EMERGENCY_OVERRIDE) 1 else 0
            )
        )
        return session.copy(id = id)
    }

    suspend fun pruneOldSessions() {
        sessionDao.pruneExpiredBefore(System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000)
        appLockoutDao.pruneExpiredBefore(System.currentTimeMillis() - 24L * 60 * 60 * 1000)
    }

    // ---- Lockouts -------------------------------------------------------

    /** Refuses to lock anything Guardian always lets through regardless of
     * monitoring settings — GPay, the dialer/phone stack, Settings, SystemUI,
     * and Guardian itself. Returns false (and locks nothing) for those. */
    suspend fun lockApp(packageName: String, forMillis: Long): Boolean {
        if (packageName in Constants.ALWAYS_ALLOWED_PACKAGES) return false
        appLockoutDao.upsert(AppLockout(packageName, System.currentTimeMillis() + forMillis))
        return true
    }

    suspend fun unlockApp(packageName: String) {
        appLockoutDao.clear(packageName)
    }

    /** 0 if the app isn't currently locked out (never asked, or the lockout
     * has already expired). */
    suspend fun lockoutRemainingMillis(packageName: String): Long {
        val row = appLockoutDao.get(packageName) ?: return 0L
        val remaining = row.lockedUntilMillis - System.currentTimeMillis()
        return if (remaining > 0) remaining else 0L
    }

    /**
     * Adds elapsed minutes to today's useful/waste/unknown bucket for a package,
     * based on a title classification sampled during an active session (see
     * GuardianAccessibilityService). This is an approximation of real elapsed
     * time in-app, separate from `minutesUsed` (the session budget granted) —
     * the two won't always add up exactly, by design, since one is a budget and
     * the other is a best-effort content read.
     */
    suspend fun addClassifiedUsage(
        packageName: String,
        category: com.personalguardian.accountability.content.ContentCategory,
        deltaMinutes: Int
    ) {
        if (deltaMinutes <= 0) return
        val dateKey = TimeUtils.todayKey()
        val existing = usageLogDao.get(dateKey, packageName)
            ?: UsageLog(dateKey = dateKey, packageName = packageName)
        val updated = when (category) {
            com.personalguardian.accountability.content.ContentCategory.USEFUL ->
                existing.copy(usefulMinutes = existing.usefulMinutes + deltaMinutes)
            com.personalguardian.accountability.content.ContentCategory.WASTE ->
                existing.copy(wasteMinutes = existing.wasteMinutes + deltaMinutes)
            com.personalguardian.accountability.content.ContentCategory.UNKNOWN ->
                existing.copy(unknownMinutes = existing.unknownMinutes + deltaMinutes)
        }
        usageLogDao.upsert(updated)
    }

    // ---- Reports ---------------------------------------------------------

    fun observeUsageForToday(): Flow<List<UsageLog>> =
        usageLogDao.observeForDay(TimeUtils.todayKey())

    suspend fun totalDistractionMinutesToday(): Int =
        usageLogDao.getForDay(TimeUtils.todayKey()).sumOf { it.minutesUsed }

    suspend fun totalOverridesToday(): Int =
        usageLogDao.getForDay(TimeUtils.todayKey()).sumOf { it.overridesUsed }

    data class UsefulWasteTotals(val usefulMinutes: Int, val wasteMinutes: Int, val unknownMinutes: Int)

    suspend fun usefulWasteTotalsToday(): UsefulWasteTotals {
        val logs = usageLogDao.getForDay(TimeUtils.todayKey())
        return UsefulWasteTotals(
            usefulMinutes = logs.sumOf { it.usefulMinutes },
            wasteMinutes = logs.sumOf { it.wasteMinutes },
            unknownMinutes = logs.sumOf { it.unknownMinutes }
        )
    }

    fun observeUsageRange(fromKey: String, toKey: String): Flow<List<UsageLog>> =
        usageLogDao.observeRange(fromKey, toKey)

    /**
     * Builds a small, human-readable JSON report for the given date range — this
     * is exactly what gets uploaded to Drive, and nothing more (no device info,
     * no identifiers beyond the dates and app package names you chose to monitor).
     */
    suspend fun buildReportJson(fromKey: String, toKey: String, label: String): String {
        val logs = usageLogDao.getRange(fromKey, toKey)
        val byPackage = logs.groupBy { it.packageName }

        val root = org.json.JSONObject()
        root.put("report", label)
        root.put("from", fromKey)
        root.put("to", toKey)
        root.put("generatedAtMillis", System.currentTimeMillis())

        var totalMinutes = 0
        var totalUseful = 0
        var totalWaste = 0
        var totalOverrides = 0
        val appsArray = org.json.JSONArray()

        for ((packageName, entries) in byPackage) {
            val minutes = entries.sumOf { it.minutesUsed }
            val useful = entries.sumOf { it.usefulMinutes }
            val waste = entries.sumOf { it.wasteMinutes }
            val overrides = entries.sumOf { it.overridesUsed }
            val sessions = entries.sumOf { it.sessionsGranted }
            totalMinutes += minutes
            totalUseful += useful
            totalWaste += waste
            totalOverrides += overrides

            appsArray.put(
                org.json.JSONObject()
                    .put("packageName", packageName)
                    .put("minutesUsed", minutes)
                    .put("usefulMinutes", useful)
                    .put("wasteMinutes", waste)
                    .put("sessionsGranted", sessions)
                    .put("overridesUsed", overrides)
            )
        }

        root.put("totalMinutesUsed", totalMinutes)
        root.put("totalUsefulMinutes", totalUseful)
        root.put("totalWasteMinutes", totalWaste)
        root.put("totalOverridesUsed", totalOverrides)
        root.put("apps", appsArray)

        val target = studyTargetDao.get(toKey)
        if (target != null) {
            root.put(
                "latestStudyTarget",
                org.json.JSONObject().put("minutes", target.targetMinutes).put("note", target.note)
            )
        }

        return root.toString(2)
    }

    /** Deletes local usage history older than the cutoff — called only after a
     * report covering that period has been confirmed uploaded to Drive. */
    suspend fun purgeUsageLogsBefore(cutoffKey: String) {
        usageLogDao.deleteOlderThan(cutoffKey)
    }

    // ---- Study / work targets ---------------------------------------------

    fun observeTodayTarget(): Flow<StudyTarget?> = studyTargetDao.observe(TimeUtils.todayKey())

    suspend fun setTodayTarget(minutes: Int, note: String?) {
        studyTargetDao.upsert(StudyTarget(TimeUtils.todayKey(), minutes, note))
    }

    // ---- Settings ------------------------------------------------------------

    val keys get() = keyStore
}
