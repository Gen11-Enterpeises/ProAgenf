package com.personalguardian.accountability.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import com.personalguardian.accountability.util.Constants
import java.util.concurrent.TimeUnit

/**
 * Talks directly to the OpenAI Chat Completions API over plain HttpURLConnection +
 * org.json — both already part of Android, so this adds zero extra library weight.
 * The API key is read from SecureKeyStore at call time; it is never embedded in
 * source, Gradle files, or CI secrets, because it belongs to the end user, not to
 * this build.
 */
class AiAccountabilityClient {

    data class Result(val advice: String, val usedAi: Boolean)

    /**
     * Returns a short, human-readable nudge. The final grant/deny decision always
     * stays with the user — this never silently blocks anything; it only informs.
     * Falls back to a local, fully offline heuristic when there's no key, AI is
     * disabled, or the network call fails for any reason (satisfies "work locally
     * when the internet is unavailable").
     */
    fun getAccountabilityAdvice(
        apiKey: String?,
        appLabel: String,
        reasonText: String?,
        distractionMinutesToday: Int,
        studyTargetMinutes: Int?,
        hasNetwork: Boolean,
        baseUrl: String = Constants.DEFAULT_AI_BASE_URL,
        model: String = Constants.DEFAULT_AI_MODEL
    ): Result {
        if (apiKey.isNullOrBlank() || !hasNetwork) {
            return Result(localHeuristicAdvice(appLabel, reasonText, distractionMinutesToday, studyTargetMinutes), false)
        }

        return try {
            val advice = callOpenAi(apiKey, appLabel, reasonText, distractionMinutesToday, studyTargetMinutes, baseUrl, model)
            Result(advice, true)
        } catch (t: Throwable) {
            Result(localHeuristicAdvice(appLabel, reasonText, distractionMinutesToday, studyTargetMinutes), false)
        }
    }

    private fun callOpenAi(
        apiKey: String,
        appLabel: String,
        reasonText: String?,
        distractionMinutesToday: Int,
        studyTargetMinutes: Int?,
        baseUrl: String,
        model: String
    ): String {
        val url = URL(baseUrl)
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer $apiKey")
            doOutput = true
            connectTimeout = TimeUnit.SECONDS.toMillis(8).toInt()
            readTimeout = TimeUnit.SECONDS.toMillis(8).toInt()
        }

        val systemPrompt = "You are a blunt, kind accountability coach inside a phone app called " +
            "Guardian. The user is about to open a distracting app for a short timed session. " +
            "In 1-2 short sentences, help them decide if now is a good time, referencing their " +
            "own stated reason and today's numbers if useful. Never be preachy or long."
        val userPrompt = buildString {
            append("App: $appLabel. ")
            append("Distraction time already used today: $distractionMinutesToday minutes. ")
            if (studyTargetMinutes != null) append("Today's study/work target: $studyTargetMinutes minutes. ")
            append("Reason given: ${if (reasonText.isNullOrBlank()) "(none given)" else reasonText}")
        }

        val body = JSONObject().apply {
            put("model", model)
            put("temperature", 0.4)
            put("max_tokens", 80)
            put(
                "messages",
                JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", systemPrompt))
                    put(JSONObject().put("role", "user").put("content", userPrompt))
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

        if (responseCode !in 200..299) {
            throw IllegalStateException("OpenAI error $responseCode: $responseText")
        }

        val json = JSONObject(responseText)
        return json.getJSONArray("choices")
            .getJSONObject(0)
            .getJSONObject("message")
            .getString("content")
            .trim()
    }

    private fun localHeuristicAdvice(
        appLabel: String,
        reasonText: String?,
        distractionMinutesToday: Int,
        studyTargetMinutes: Int?
    ): String {
        val hasReason = !reasonText.isNullOrBlank()
        return when {
            studyTargetMinutes != null && distractionMinutesToday >= studyTargetMinutes ->
                "You've already matched or passed today's target of $studyTargetMinutes min with " +
                    "$distractionMinutesToday min on $appLabel and friends. Maybe this can wait."
            !hasReason ->
                "No reason given — if you can't name one in a sentence, that's usually a sign to skip $appLabel for now."
            distractionMinutesToday >= 30 ->
                "That's already ${distractionMinutesToday} min on monitored apps today. One more short session, then a real break?"
            else ->
                "Reasonable enough — take your 5 minutes on $appLabel and come back to what you were doing."
        }
    }

    companion object {
        fun hasNetwork(context: Context): Boolean {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
    }
}
