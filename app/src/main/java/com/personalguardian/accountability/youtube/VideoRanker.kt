package com.personalguardian.accountability.youtube

import com.personalguardian.accountability.ai.AiChatClient
import com.personalguardian.accountability.ai.ChatMessage
import com.personalguardian.accountability.util.Constants
import org.json.JSONArray
import org.json.JSONObject

data class RankedPick(
    val candidate: YouTubeCandidate,
    val reasoning: String,
    /** False when neither YouTube's own language metadata nor the AI could
     * confirm this is genuinely English-language content — e.g. a Hinglish
     * title. Surfaced to the user rather than silently guessing. */
    val languageConfident: Boolean
)

/**
 * Combines three signals to pick one video for "find me a good English
 * lecture": YouTube's own relevance ranking (the order search already returned
 * them in), a language filter (strict where possible, heuristic otherwise),
 * and an AI re-rank of what's left for actual teaching quality/fit.
 *
 * Honest limitation (documented here and in the README): YouTube's metadata
 * often doesn't expose a reliable audio-language field, and many Hindi
 * lectures have English-script titles ("Physics Class 12 Chapter 5") that no
 * text-based check can tell apart from a genuinely English lecture without
 * actually listening to it. This does the best available job with text alone.
 */
class VideoRanker(
    private val apiKey: String?,
    private val baseUrl: String = Constants.DEFAULT_AI_BASE_URL,
    private val model: String = Constants.DEFAULT_AI_MODEL
) {

    fun pickBest(query: String, candidatesInYouTubeOrder: List<YouTubeCandidate>): RankedPick? {
        // Hard filter: a non-Latin-script title/description is never picked for
        // an "English only" request, full stop — no AI second-guessing this one.
        val scriptFiltered = candidatesInYouTubeOrder.filterNot {
            LanguageHeuristic.looksNonLatinScript(it.title) || LanguageHeuristic.looksNonLatinScript(it.description)
        }
        if (scriptFiltered.isEmpty()) return null

        // Prefer candidates with a confirmed English audioLanguage, but don't
        // throw away the rest — YouTube only fills this field sometimes.
        val confirmedEnglish = scriptFiltered.filter { LanguageHeuristic.matchesEnglish(it.audioLanguage) == true }
        val pool = (confirmedEnglish.ifEmpty { scriptFiltered }).take(8)

        if (apiKey.isNullOrBlank()) {
            // No AI key — fall back to YouTube's own top-ranked remaining candidate.
            val top = pool.first()
            return RankedPick(top, "Top YouTube match for \u201C$query\u201D (add an OpenAI key in Settings for smarter ranking).", confirmedEnglish.isNotEmpty())
        }

        return runCatching { aiRank(query, pool, confirmedEnglish.isNotEmpty()) }
            .getOrElse {
                val top = pool.first()
                RankedPick(top, "Top YouTube match for \u201C$query\u201D.", confirmedEnglish.isNotEmpty())
            }
    }

    private fun aiRank(query: String, pool: List<YouTubeCandidate>, languageConfident: Boolean): RankedPick {
        val listJson = JSONArray()
        pool.forEachIndexed { index, c ->
            listJson.put(
                JSONObject()
                    .put("index", index)
                    .put("title", c.title)
                    .put("channel", c.channelTitle)
                    .put("descriptionSnippet", c.description.take(200))
            )
        }

        val systemPrompt = "You help pick the single best English-language educational video for a " +
            "learner who is only comfortable with English (NOT Hindi or other languages, even if " +
            "script looks Latin — watch for Hindi lecture titles written in English letters, e.g. " +
            "'Bhautik Vigyan', 'Class 12 Physics in Hindi'). Given a search query and a JSON list of " +
            "candidate videos (title, channel, description snippet), reply with ONLY a JSON object: " +
            "{\"index\": <number>, \"reasoning\": \"<one short sentence>\"}. Pick the clearest, most " +
            "likely-English, most relevant teaching video. If every candidate looks suspiciously like " +
            "it might not be in English, still pick the most likely one but say so in the reasoning."

        val userContent = "Query: $query\nCandidates: $listJson"
        val reply = AiChatClient().send(
            apiKey!!, systemPrompt, listOf(ChatMessage("user", userContent)),
            baseUrl = baseUrl, model = model
        )

        val jsonStart = reply.indexOf('{')
        val jsonEnd = reply.lastIndexOf('}')
        val parsed = if (jsonStart >= 0 && jsonEnd > jsonStart) {
            runCatching { JSONObject(reply.substring(jsonStart, jsonEnd + 1)) }.getOrNull()
        } else null

        val index = parsed?.optInt("index", 0) ?: 0
        val reasoning = parsed?.optString("reasoning")?.takeIf { it.isNotBlank() }
            ?: "Best match for \u201C$query\u201D among likely-English results."
        val chosen = pool.getOrElse(index.coerceIn(0, pool.size - 1)) { pool.first() }

        val stillUncertain = reasoning.lowercase().let {
            it.contains("might not be") || it.contains("unsure") || it.contains("uncertain") || it.contains("hindi")
        }
        return RankedPick(chosen, reasoning, languageConfident && !stillUncertain)
    }
}
