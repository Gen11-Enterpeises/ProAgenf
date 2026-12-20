package com.personalguardian.accountability.ai

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import com.personalguardian.accountability.util.Constants
import java.util.concurrent.TimeUnit

data class ChatMessage(val role: String, val content: String) // role: "user" | "assistant" | "system"

/**
 * Multi-turn chat for the in-app AI tutor — same plain HttpURLConnection + org.json
 * approach as the other AI calls here, so no extra networking dependency.
 */
class AiChatClient {

    fun send(
        apiKey: String,
        systemPrompt: String,
        history: List<ChatMessage>,
        baseUrl: String = Constants.DEFAULT_AI_BASE_URL,
        model: String = Constants.DEFAULT_AI_MODEL
    ): String {
        val url = URL(baseUrl)
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer $apiKey")
            doOutput = true
            connectTimeout = TimeUnit.SECONDS.toMillis(15).toInt()
            readTimeout = TimeUnit.SECONDS.toMillis(30).toInt()
        }

        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", systemPrompt))
        for (m in history) {
            messages.put(JSONObject().put("role", m.role).put("content", m.content))
        }

        val body = JSONObject().apply {
            put("model", model)
            put("temperature", 0.5)
            put("max_tokens", 600)
            put("messages", messages)
        }

        connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

        val responseCode = connection.responseCode
        val stream = if (responseCode in 200..299) connection.inputStream else connection.errorStream
        val responseText = stream.bufferedReader().use { it.readText() }
        connection.disconnect()

        if (responseCode !in 200..299) {
            throw IllegalStateException("OpenAI error $responseCode: $responseText")
        }

        return JSONObject(responseText)
            .getJSONArray("choices")
            .getJSONObject(0)
            .getJSONObject("message")
            .getString("content")
            .trim()
    }

    /**
     * Single-turn vision call for "explain what's on screen" — sends one
     * already-captured frame (base64 JPEG, data-URI form) plus a prompt, and
     * nothing else: no conversation history, no other app data.
     */
    fun sendWithImage(
        apiKey: String,
        prompt: String,
        imageBase64Jpeg: String,
        baseUrl: String = Constants.DEFAULT_AI_BASE_URL,
        model: String = Constants.DEFAULT_AI_MODEL
    ): String {
        val url = URL(baseUrl)
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer $apiKey")
            doOutput = true
            connectTimeout = TimeUnit.SECONDS.toMillis(15).toInt()
            readTimeout = TimeUnit.SECONDS.toMillis(45).toInt()
        }

        val contentArray = JSONArray().apply {
            put(JSONObject().put("type", "text").put("text", prompt))
            put(
                JSONObject().put("type", "image_url").put(
                    "image_url",
                    JSONObject().put("url", "data:image/jpeg;base64,$imageBase64Jpeg")
                )
            )
        }

        val body = JSONObject().apply {
            put("model", model)
            put("temperature", 0.4)
            put("max_tokens", 500)
            put(
                "messages",
                JSONArray().put(JSONObject().put("role", "user").put("content", contentArray))
            )
        }

        connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

        val responseCode = connection.responseCode
        val stream = if (responseCode in 200..299) connection.inputStream else connection.errorStream
        val responseText = stream.bufferedReader().use { it.readText() }
        connection.disconnect()

        if (responseCode !in 200..299) {
            throw IllegalStateException("OpenAI error $responseCode: $responseText")
        }

        return JSONObject(responseText)
            .getJSONArray("choices")
            .getJSONObject(0)
            .getJSONObject("message")
            .getString("content")
            .trim()
    }
}
