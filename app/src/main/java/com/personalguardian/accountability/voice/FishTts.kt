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
            setRequestProperty("model", "s2.1-pro-free")
            doOutput = true
            connectTimeout = 8_000
            readTimeout = 20_000
        }
        try {
            val body = JSONObject().put("text", text).put("format", "mp3")
            if (!voiceId.isNullOrBlank()) body.put("reference_id", voiceId)
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            check(connection.responseCode in 200..299) { "error ${connection.responseCode}" }
            connection.inputStream.use { input -> target.outputStream().use { input.copyTo(it) } }
            return target
        } finally {
            connection.disconnect()
        }
    }

    /** Removes [excited]-style tags for the phone's own voice and saved text. */
    fun stripTags(text: String): String = text.replace(Regex("\\[[^\\]]*\\]\\s*"), "").trim()
}
