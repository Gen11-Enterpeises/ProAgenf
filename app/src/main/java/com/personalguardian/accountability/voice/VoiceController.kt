package com.personalguardian.accountability.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * On-device speech in/out: Android's built-in SpeechRecognizer for
 * speech-to-text and TextToSpeech for text-to-speech. No cloud call, no API
 * key, works offline wherever the device's own offline recognition does
 * (varies by device/language pack) — chosen over sending audio to OpenAI to
 * keep voice free and private by default.
 *
 * Must be created and used from the main thread (both underlying Android APIs
 * are main-thread-bound).
 */
class VoiceController(private val context: Context) {

    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    fun startListening(
        onResult: (String) -> Unit,
        onError: (String) -> Unit,
        onListeningStateChanged: (Boolean) -> Unit = {}
    ) {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onError("Speech recognition isn't available on this device.")
            return
        }
        stopListening()
        val r = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = r

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }

        r.setRecognitionListener(object : android.speech.RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { onListeningStateChanged(true) }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { onListeningStateChanged(false) }

            override fun onError(error: Int) {
                onListeningStateChanged(false)
                onError(describeError(error))
            }

            override fun onResults(results: Bundle?) {
                onListeningStateChanged(false)
                val text = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                if (text.isNullOrBlank()) onError("Didn't catch that — try again?") else onResult(text)
            }

            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        r.startListening(intent)
    }

    fun stopListening() {
        recognizer?.apply {
            cancel()
            destroy()
        }
        recognizer = null
    }

    /** Lazily initializes TTS on first use; subsequent calls queue normally.
     * [onDone] fires once this utterance finishes playing (or immediately, on
     * the calling thread's next main-looper pass, if TTS never became ready) —
     * used to chain "speak, then start listening again" for a hands-free
     * back-and-forth instead of a one-shot reply. */
    fun speak(text: String, onDone: () -> Unit = {}) {
        val utteranceId = "guardian_tts_${System.nanoTime()}"
        val existing = tts
        if (existing != null && ttsReady) {
            setDoneListener(existing, utteranceId, onDone)
            existing.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
            return
        }
        tts = TextToSpeech(context) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                tts?.language = Locale.getDefault()
                tts?.let { setDoneListener(it, utteranceId, onDone) }
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
            } else {
                onDone()
            }
        }
    }

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private fun setDoneListener(engine: TextToSpeech, utteranceId: String, onDone: () -> Unit) {
        engine.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { mainHandler.post(onDone) }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { mainHandler.post(onDone) }
            override fun onError(utteranceId: String?, errorCode: Int) { mainHandler.post(onDone) }
        })
    }

    fun stopSpeaking() {
        tts?.stop()
    }

    fun release() {
        stopListening()
        tts?.stop()
        tts?.shutdown()
        tts = null
    }

    private fun describeError(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that — try again?"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Didn't hear anything — try again?"
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
            "Needs a moment of network for speech recognition on this device."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is needed for voice."
        else -> "Voice input had a hiccup — try again?"
    }
}
