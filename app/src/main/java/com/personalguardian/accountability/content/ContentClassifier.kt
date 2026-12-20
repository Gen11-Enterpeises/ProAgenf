package com.personalguardian.accountability.content

import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import com.personalguardian.accountability.util.Constants
import java.util.concurrent.TimeUnit

/**
 * Classifies a single piece of on-screen TEXT (a video title, not a screenshot)
 * as useful (study/learning) or wasted (pure entertainment) time. Reading just
 * the title via the Accessibility API is far cheaper and far less invasive than
 * recording or analysing the screen — this is the deliberate trade-off Guardian
 * makes instead of full screen capture.
 */
class ContentClassifier {

    private val studyKeywords = listOf(
        "tutorial", "lecture", "course", "how to", "how-to", "explained", "exam",
        "revision", "study", "physics", "chemistry", "math", "maths", "biology",
        "programming", "coding", "interview prep", "documentary", "lesson",
        "crash course", "class 1", "class 2", "upsc", "neet", "jee", "gate exam",
        "certification", "workshop", "seminar", "research", "thesis", "essay",
        "algorithm", "data structure", "science", "history of", "khan academy"
    )

    private val wasteKeywords = listOf(
        "prank", "funny", "comedy", "meme", "shorts", "reel", "dance", "trailer",
        "highlights", "reaction", "vs", "gameplay", "unboxing", "asmr", "gossip",
        "drama", "roast", "fail compilation", "try not to laugh"
    )

    fun classifyLocally(title: String): ContentCategory {
        val lower = title.lowercase()
        val studyHit = studyKeywords.any { lower.contains(it) }
        val wasteHit = wasteKeywords.any { lower.contains(it) }
        return when {
            studyHit && !wasteHit -> ContentCategory.USEFUL
            wasteHit && !studyHit -> ContentCategory.WASTE
            else -> ContentCategory.UNKNOWN
        }
    }

    /**
     * Only called when the local keyword pass is UNKNOWN and AI is enabled —
     * keeps the vast majority of classifications fully offline and instant.
     */
    fun classifyWithAi(
        apiKey: String,
        title: String,
        appLabel: String,
        baseUrl: String = Constants.DEFAULT_AI_BASE_URL,
        model: String = Constants.DEFAULT_AI_MODEL
    ): ContentCategory {
        val url = URL(baseUrl)
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer $apiKey")
            doOutput = true
            connectTimeout = TimeUnit.SECONDS.toMillis(6).toInt()
            readTimeout = TimeUnit.SECONDS.toMillis(6).toInt()
        }

        val body = JSONObject().apply {
            put("model", model)
            put("temperature", 0.0)
            put("max_tokens", 3)
            put(
                "messages",
                JSONArray().apply {
                    put(
                        JSONObject().put("role", "system").put(
                            "content",
                            "Reply with exactly one word: USEFUL if the content title sounds " +
                                "like learning/study/educational material, or WASTE if it sounds " +
                                "like pure entertainment. No punctuation, no explanation."
                        )
                    )
                    put(JSONObject().put("role", "user").put("content", "App: $appLabel. Title: $title"))
                }
            )
        }

        connection.outputStream.use { stream ->
            OutputStreamWriter(stream, Charsets.UTF_8).use { it.write(body.toString()) }
        }

        val responseCode = connection.responseCode
        val stream = if (responseCode in 200..299) connection.inputStream else connection.errorStream
        val responseText = stream.bufferedReader().use { it.readText() }
        connection.disconnect()

        if (responseCode !in 200..299) return ContentCategory.UNKNOWN

        val content = JSONObject(responseText)
            .getJSONArray("choices")
            .getJSONObject(0)
            .getJSONObject("message")
            .getString("content")
            .trim()
            .uppercase()

        return when {
            content.startsWith("USEFUL") -> ContentCategory.USEFUL
            content.startsWith("WASTE") -> ContentCategory.WASTE
            else -> ContentCategory.UNKNOWN
        }
    }
}
