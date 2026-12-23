package com.personalguardian.accountability.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Records one turn of a speakerphone call and turns it into text. Android lets
 * an app with an accessibility service record during a call; the built-in
 * recogniser runs in another app, so Guardian records the audio itself.
 */
class CallAudio {

    @Volatile
    private var stopRequested = false

    fun stop() {
        stopRequested = true
    }

    /** Blocks until the other person goes quiet. Null if nothing was heard. */
    @SuppressLint("MissingPermission") // checked by the caller
    fun record(): ByteArray? {
        stopRequested = false
        val rate = 16_000
        val chunk = ShortArray(rate / 10)
        val minBuffer = AudioRecord.getMinBufferSize(
            rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, rate,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuffer, chunk.size * 4)
        )
        val pcm = ByteArrayOutputStream()
        var floor = 1_000.0
        var heard = false
        var quietChunks = 0
        try {
            recorder.startRecording()
            for (index in 0 until 300) { // 30 seconds at most
                val count = recorder.read(chunk, 0, chunk.size)
                if (count <= 0) break
                var sum = 0.0
                val bytes = ByteBuffer.allocate(count * 2).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until count) {
                    sum += chunk[i].toDouble() * chunk[i]
                    bytes.putShort(chunk[i])
                }
                pcm.write(bytes.array())
                val level = sqrt(sum / count)
                floor = minOf(floor, maxOf(level, 50.0))
                if (level > maxOf(350.0, floor * 2.5)) {
                    heard = true
                    quietChunks = 0
                } else {
                    quietChunks++
                }
                if (stopRequested || (heard && quietChunks >= 18) || (!heard && index >= 100)) break
            }
        } finally {
            recorder.release()
        }
        return if (heard) wav(pcm.toByteArray(), rate) else null
    }

    private fun wav(data: ByteArray, rate: Int): ByteArray =
        ByteBuffer.allocate(44 + data.size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()).putInt(36 + data.size).put("WAVEfmt ".toByteArray())
            putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
            put("data".toByteArray()).putInt(data.size).put(data)
        }.array()

    /** Tries the AI provider's transcription endpoint, then Fish Audio's. */
    fun transcribe(wav: ByteArray, aiKey: String?, aiBaseUrl: String, fishKey: String?): String? {
        if (!aiKey.isNullOrBlank() && aiBaseUrl.contains("chat/completions")) {
            val url = aiBaseUrl.replace("chat/completions", "audio/transcriptions")
            val model = if (url.contains("groq")) "whisper-large-v3" else "whisper-1"
            val text = runCatching { upload(url, aiKey, "file", mapOf("model" to model), wav) }.getOrNull()
            if (!text.isNullOrBlank()) return text
        }
        if (fishKey.isNullOrBlank()) return null
        return runCatching { upload("https://api.fish.audio/v1/asr", fishKey, "audio", emptyMap(), wav) }
            .getOrNull()?.takeIf { it.isNotBlank() }
    }

    private fun upload(url: String, key: String, field: String, extra: Map<String, String>, wav: ByteArray): String {
        val boundary = "guardian" + System.nanoTime()
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Authorization", "Bearer $key")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            doOutput = true
            connectTimeout = 10_000
            readTimeout = 30_000
        }
        try {
            connection.outputStream.use { out ->
                fun write(text: String) = out.write(text.toByteArray(Charsets.UTF_8))
                extra.forEach { (name, value) ->
                    write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n")
                }
                write("--$boundary\r\nContent-Disposition: form-data; name=\"$field\"; filename=\"turn.wav\"\r\n")
                write("Content-Type: audio/wav\r\n\r\n")
                out.write(wav)
                write("\r\n--$boundary--\r\n")
            }
            check(connection.responseCode in 200..299) { "error ${connection.responseCode}" }
            return JSONObject(connection.inputStream.bufferedReader().use { it.readText() }).getString("text").trim()
        } finally {
            connection.disconnect()
        }
    }
}
