package com.personalguardian.accountability.youtube

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class YouTubeCandidate(
    val videoId: String,
    val title: String,
    val description: String,
    val channelTitle: String,
    /** "en", "en-US" etc. when YouTube has it for this video — a genuine audio/
     * caption-language signal, not just a text guess. Null when unavailable,
     * which is common; see LanguageHeuristic for the fallback. */
    val audioLanguage: String? = null
)

/**
 * Minimal YouTube Data API v3 REST client — same plain HttpURLConnection +
 * org.json approach as the rest of Guardian's network calls. Uses your own
 * free Google Cloud API key (Settings → YouTube API key), never hardcoded.
 */
class YouTubeSearchClient(private val apiKey: String) {

    /** Search, biased toward English results, then fetch each candidate's
     * language metadata (a second call) so ranking has more than just the title
     * to go on. */
    fun searchEnglishBiased(query: String, maxResults: Int = 10): List<YouTubeCandidate> {
        val encodedQuery = URLEncoder.encode(query, "UTF-8")
        val searchUrl = "https://www.googleapis.com/youtube/v3/search" +
            "?part=snippet&type=video&maxResults=$maxResults" +
            "&relevanceLanguage=en&safeSearch=moderate" +
            "&q=$encodedQuery&key=$apiKey"

        val searchBody = get(searchUrl) ?: return emptyList()
        val items = JSONObject(searchBody).optJSONArray("items") ?: return emptyList()

        val ids = mutableListOf<String>()
        val basics = mutableMapOf<String, Pair<String, String>>() // id -> (title, channel)
        for (i in 0 until items.length()) {
            val item = items.getJSONObject(i)
            val id = item.optJSONObject("id")?.optString("videoId") ?: continue
            val snippet = item.optJSONObject("snippet") ?: continue
            ids += id
            basics[id] = snippet.optString("title") to snippet.optString("channelTitle")
        }
        if (ids.isEmpty()) return emptyList()

        // A second call for defaultAudioLanguage/defaultLanguage — the search
        // endpoint doesn't return it, videos.list does.
        val detailsUrl = "https://www.googleapis.com/youtube/v3/videos" +
            "?part=snippet&id=${ids.joinToString(",")}&key=$apiKey"
        val detailsBody = get(detailsUrl)
        val languageById = mutableMapOf<String, String?>()
        val descriptionById = mutableMapOf<String, String>()
        if (detailsBody != null) {
            val detailItems = JSONObject(detailsBody).optJSONArray("items")
            if (detailItems != null) {
                for (i in 0 until detailItems.length()) {
                    val item = detailItems.getJSONObject(i)
                    val id = item.optString("id")
                    val snippet = item.optJSONObject("snippet") ?: continue
                    languageById[id] = snippet.optString("defaultAudioLanguage", null)
                        ?: snippet.optString("defaultLanguage", null)
                    descriptionById[id] = snippet.optString("description")
                }
            }
        }

        return ids.map { id ->
            val (title, channel) = basics.getValue(id)
            YouTubeCandidate(
                videoId = id,
                title = title,
                description = descriptionById[id] ?: "",
                channelTitle = channel,
                audioLanguage = languageById[id]
            )
        }
    }

    private fun get(urlString: String): String? {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TimeUnit.SECONDS.toMillis(10).toInt()
            readTimeout = TimeUnit.SECONDS.toMillis(15).toInt()
        }
        val code = conn.responseCode
        val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.use { it.readText() }
        conn.disconnect()
        return if (code in 200..299) body else null
    }
}
