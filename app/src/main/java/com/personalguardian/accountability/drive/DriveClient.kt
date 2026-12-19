package com.personalguardian.accountability.drive

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Minimal Google Drive v3 REST client — plain HttpURLConnection + org.json, no
 * google-api-client dependency (that library alone is many MB; this is a few
 * hundred lines). Every call is scoped by the access token's own `drive.file`
 * permission, so Guardian physically cannot see files it didn't create.
 */
class DriveClient(private val accessToken: String) {

    private fun connection(urlString: String, method: String): HttpURLConnection {
        val connection = URL(urlString).openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.setRequestProperty("Authorization", "Bearer $accessToken")
        connection.connectTimeout = TimeUnit.SECONDS.toMillis(15).toInt()
        connection.readTimeout = TimeUnit.SECONDS.toMillis(20).toInt()
        return connection
    }

    private fun readBody(connection: HttpURLConnection): String {
        val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
        return stream?.bufferedReader()?.use { it.readText() } ?: ""
    }

    /** Finds Guardian's own report folder by name, creating it the first time. */
    fun ensureAppFolder(folderName: String): String? {
        val query = URLEncoder.encode(
            "mimeType='application/vnd.google-apps.folder' and name='$folderName' and trashed=false",
            "UTF-8"
        )
        val listUrl = "https://www.googleapis.com/drive/v3/files?q=$query&fields=files(id,name)"
        val listConn = connection(listUrl, "GET")
        val listBody = readBody(listConn)
        listConn.disconnect()
        if (listConn.responseCode in 200..299) {
            val files = JSONObject(listBody).optJSONArray("files")
            if (files != null && files.length() > 0) {
                return files.getJSONObject(0).getString("id")
            }
        }

        val createConn = connection("https://www.googleapis.com/drive/v3/files", "POST")
        createConn.doOutput = true
        createConn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        val metadata = JSONObject().apply {
            put("name", folderName)
            put("mimeType", "application/vnd.google-apps.folder")
        }
        createConn.outputStream.use { it.write(metadata.toString().toByteArray(Charsets.UTF_8)) }
        val createBody = readBody(createConn)
        val code = createConn.responseCode
        createConn.disconnect()
        if (code !in 200..299) return null
        return JSONObject(createBody).optString("id", null)
    }

    /** Returns the existing file's id within a folder, or null if not present yet. */
    fun findFile(folderId: String, fileName: String): String? {
        val query = URLEncoder.encode(
            "'$folderId' in parents and name='$fileName' and trashed=false",
            "UTF-8"
        )
        val url = "https://www.googleapis.com/drive/v3/files?q=$query&fields=files(id,name)"
        val conn = connection(url, "GET")
        val body = readBody(conn)
        val code = conn.responseCode
        conn.disconnect()
        if (code !in 200..299) return null
        val files = JSONObject(body).optJSONArray("files") ?: return null
        return if (files.length() > 0) files.getJSONObject(0).getString("id") else null
    }

    /** Creates a new file with the given content, returning its file id. */
    fun createFile(folderId: String, fileName: String, mimeType: String, content: ByteArray): String? {
        val boundary = "guardian_boundary_${System.currentTimeMillis()}"
        val conn = connection("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart", "POST")
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "multipart/related; boundary=$boundary")

        val metadata = JSONObject().apply {
            put("name", fileName)
            put("parents", org.json.JSONArray().put(folderId))
        }

        val body = ByteArrayOutputStream()
        body.write("--$boundary\r\n".toByteArray())
        body.write("Content-Type: application/json; charset=UTF-8\r\n\r\n".toByteArray())
        body.write(metadata.toString().toByteArray())
        body.write("\r\n--$boundary\r\n".toByteArray())
        body.write("Content-Type: $mimeType\r\n\r\n".toByteArray())
        body.write(content)
        body.write("\r\n--$boundary--".toByteArray())

        conn.outputStream.use { it.write(body.toByteArray()) }
        val responseBody = readBody(conn)
        val code = conn.responseCode
        conn.disconnect()
        if (code !in 200..299) return null
        return JSONObject(responseBody).optString("id", null)
    }

    /** Replaces the content of an existing file. */
    fun updateFileContent(fileId: String, mimeType: String, content: ByteArray): Boolean {
        val conn = connection(
            "https://www.googleapis.com/upload/drive/v3/files/$fileId?uploadType=media",
            "PATCH"
        )
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", mimeType)
        conn.outputStream.use { it.write(content) }
        readBody(conn)
        val code = conn.responseCode
        conn.disconnect()
        return code in 200..299
    }

    /** Creates the file if it doesn't exist yet, otherwise updates its content. */
    fun upsertFile(folderId: String, fileName: String, mimeType: String, content: ByteArray): String? {
        val existingId = findFile(folderId, fileName)
        return if (existingId != null) {
            if (updateFileContent(existingId, mimeType, content)) existingId else null
        } else {
            createFile(folderId, fileName, mimeType, content)
        }
    }

    fun downloadFileContent(fileId: String): String? {
        val conn = connection("https://www.googleapis.com/drive/v3/files/$fileId?alt=media", "GET")
        val body = readBody(conn)
        val code = conn.responseCode
        conn.disconnect()
        return if (code in 200..299) body else null
    }
}
