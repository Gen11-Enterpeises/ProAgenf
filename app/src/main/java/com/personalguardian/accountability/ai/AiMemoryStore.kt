package com.personalguardian.accountability.ai

import android.content.Context
import com.personalguardian.accountability.drive.DriveAuthManager
import com.personalguardian.accountability.drive.DriveClient
import com.personalguardian.accountability.security.SecureKeyStore
import com.personalguardian.accountability.util.Constants
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Keeps the AI tutor's conversation memory. Per the user's request, the
 * durable copy lives in their own Google Drive (not just on the phone) — this
 * class always writes a local cache too (so the tutor still works offline /
 * before the first successful Drive sync), but Drive is the source of truth
 * whenever it's reachable.
 */
class AiMemoryStore(private val context: Context, private val keyStore: SecureKeyStore) {

    private val localCacheFile = File(context.filesDir, "ai_memory_cache.json")

    fun loadLocal(): List<ChatMessage> {
        if (!localCacheFile.exists()) return emptyList()
        return try {
            val array = JSONArray(localCacheFile.readText())
            (0 until array.length()).map {
                val obj = array.getJSONObject(it)
                ChatMessage(obj.getString("role"), obj.getString("content"))
            }
        } catch (t: Throwable) {
            emptyList()
        }
    }

    private fun saveLocal(messages: List<ChatMessage>) {
        val array = JSONArray()
        for (m in messages) {
            array.put(JSONObject().put("role", m.role).put("content", m.content))
        }
        runCatching { localCacheFile.writeText(array.toString()) }
    }

    /** Pulls the Drive copy (if any, and if signed in) into the local cache, returning the merged list. */
    suspend fun syncFromDrive(): List<ChatMessage> {
        if (!keyStore.isDriveSignedIn()) return loadLocal()
        val token = DriveAuthManager(context).getAccessToken() ?: return loadLocal()
        val drive = DriveClient(token)
        val folderId = keyStore.driveReportsFolderId
            ?: drive.ensureAppFolder(Constants.DRIVE_FOLDER_NAME)?.also { keyStore.driveReportsFolderId = it }
            ?: return loadLocal()

        val fileId = keyStore.driveAiMemoryFileId
            ?: drive.findFile(folderId, Constants.DRIVE_AI_MEMORY_FILE_NAME)?.also { keyStore.driveAiMemoryFileId = it }
            ?: return loadLocal()

        val remoteJson = drive.downloadFileContent(fileId) ?: return loadLocal()
        return try {
            val array = JSONArray(remoteJson)
            val messages = (0 until array.length()).map {
                val obj = array.getJSONObject(it)
                ChatMessage(obj.getString("role"), obj.getString("content"))
            }
            saveLocal(messages)
            messages
        } catch (t: Throwable) {
            loadLocal()
        }
    }

    /** Always saves locally; also pushes to Drive when signed in. */
    suspend fun save(messages: List<ChatMessage>) {
        // Cap how much we keep, both for the phone and for the Drive file — this
        // is a running tutor memory, not an unbounded transcript archive.
        val trimmed = messages.takeLast(200)
        saveLocal(trimmed)

        if (!keyStore.isDriveSignedIn()) return
        val token = DriveAuthManager(context).getAccessToken() ?: return
        val drive = DriveClient(token)
        val folderId = keyStore.driveReportsFolderId
            ?: drive.ensureAppFolder(Constants.DRIVE_FOLDER_NAME)?.also { keyStore.driveReportsFolderId = it }
            ?: return

        val array = JSONArray()
        for (m in trimmed) {
            array.put(JSONObject().put("role", m.role).put("content", m.content))
        }
        val fileId = drive.upsertFile(
            folderId,
            Constants.DRIVE_AI_MEMORY_FILE_NAME,
            "application/json",
            array.toString().toByteArray()
        )
        if (fileId != null) keyStore.driveAiMemoryFileId = fileId
    }

    /** Best-effort fetch of the most recent weekly report, for performance-assessment questions. */
    suspend fun fetchLatestWeeklyReport(): String? {
        if (!keyStore.isDriveSignedIn()) return null
        val token = DriveAuthManager(context).getAccessToken() ?: return null
        val drive = DriveClient(token)
        val folderId = keyStore.driveReportsFolderId ?: return null
        // Drive.file scope doesn't give us a clean "list all + sort by date" query
        // without extra fields, so this relies on the well-known current-week
        // filename produced by DriveSyncWorker for "today".
        val toKey = com.personalguardian.accountability.util.TimeUtils.todayKey()
        val cal = java.util.Calendar.getInstance()
        cal.add(java.util.Calendar.DAY_OF_YEAR, -6)
        val fromKey = com.personalguardian.accountability.util.TimeUtils.todayKey(cal.timeInMillis)
        val fileName = "weekly_report_${fromKey}_to_${toKey}.json"
        val fileId = drive.findFile(folderId, fileName) ?: return null
        return drive.downloadFileContent(fileId)
    }
}
