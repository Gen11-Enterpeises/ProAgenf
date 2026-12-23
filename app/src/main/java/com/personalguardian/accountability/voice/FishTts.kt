package com.personalguardian.accountability.voice

import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Fish Audio text to speech on the free model. Blocking: call off the main thread. */
object FishTts {

    fun fetch(apiKey: String, voiceId: String?, text: String, target: File): File {
        val connection = (URL("https://api.fish.audio/v1/tts").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "application/json")
            // Without this header the request runs on a paid model.
            setRequestProperty("model", "s3-pro-free")
            doOutput = true
            connectTimeout = 8_000
            readTimeout = 20_000
        }
        try {
            val body = JSONObject().put("text", text).put("format", "mp3")
            if (!voiceId.isNullOrBlank()) body.put("reference_id", voiceId)
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            if (connection.responseCode !in 200..299) {
                val detail = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty().take(160)
                error("Fish ${connection.responseCode}: $detail")
            }
            connection.inputStream.use { input -> target.outputStream().use { input.copyTo(it) } }
            return target
        } finally {
            connection.disconnect()
        }
    }

    /** Removes Fish emotion tags such as (excited) before text goes to the phone voice or the chat log. */
    fun stripTags(text: String): String = text.replace(Regex(EMOTION_TAG), "").trim()

    private const val EMOTION_TAG = "[\\(\\[][a-zA-Z ,\\-]{1,24}[\\)\\]]\\s*"
}
