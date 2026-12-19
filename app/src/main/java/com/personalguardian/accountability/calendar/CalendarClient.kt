package com.personalguardian.accountability.calendar

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

data class CalendarEvent(val title: String, val startMillis: Long, val endMillis: Long)

/**
 * Minimal Google Calendar v3 REST client — same plain HttpURLConnection +
 * org.json approach as Drive, scoped to `calendar.events` only (create/read
 * events; never calendar settings or sharing), and only ever called when you
 * turn Calendar on in Settings.
 */
class CalendarClient(private val accessToken: String) {

    private val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)

    private fun connection(urlString: String, method: String): HttpURLConnection {
        val conn = URL(urlString).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.setRequestProperty("Authorization", "Bearer $accessToken")
        conn.connectTimeout = TimeUnit.SECONDS.toMillis(15).toInt()
        conn.readTimeout = TimeUnit.SECONDS.toMillis(20).toInt()
        return conn
    }

    private fun readBody(conn: HttpURLConnection): String {
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        return stream?.bufferedReader()?.use { it.readText() } ?: ""
    }

    fun createEvent(title: String, startMillis: Long, endMillis: Long): Boolean {
        val conn = connection(
            "https://www.googleapis.com/calendar/v3/calendars/primary/events", "POST"
        )
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        val body = JSONObject().apply {
            put("summary", title)
            put("start", JSONObject().put("dateTime", isoFormat.format(Date(startMillis))))
            put("end", JSONObject().put("dateTime", isoFormat.format(Date(endMillis))))
        }
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        readBody(conn)
        val code = conn.responseCode
        conn.disconnect()
        return code in 200..299
    }

    /** Today's events on the primary calendar, earliest first — used so the AI
     * tutor can answer "what do I have today?" from real data instead of guessing. */
    fun listTodayEvents(): List<CalendarEvent> {
        val now = System.currentTimeMillis()
        val dayStart = now - (now % (24 * 60 * 60 * 1000L))
        val dayEnd = dayStart + 24 * 60 * 60 * 1000L

        val timeMin = isoFormat.format(Date(dayStart))
        val timeMax = isoFormat.format(Date(dayEnd))
        val url = "https://www.googleapis.com/calendar/v3/calendars/primary/events" +
            "?timeMin=${java.net.URLEncoder.encode(timeMin, "UTF-8")}" +
            "&timeMax=${java.net.URLEncoder.encode(timeMax, "UTF-8")}" +
            "&singleEvents=true&orderBy=startTime"

        val conn = connection(url, "GET")
        val body = readBody(conn)
        val code = conn.responseCode
        conn.disconnect()
        if (code !in 200..299) return emptyList()

        val items = JSONObject(body).optJSONArray("items") ?: return emptyList()
        val results = mutableListOf<CalendarEvent>()
        for (i in 0 until items.length()) {
            val item = items.getJSONObject(i)
            val title = item.optString("summary", "(untitled)")
            val start = item.optJSONObject("start")?.optString("dateTime")
            val end = item.optJSONObject("end")?.optString("dateTime")
            if (start != null && end != null) {
                runCatching {
                    results += CalendarEvent(title, isoFormat.parse(start)!!.time, isoFormat.parse(end)!!.time)
                }
            }
        }
        return results
    }
}
