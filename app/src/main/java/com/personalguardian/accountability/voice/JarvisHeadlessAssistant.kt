package com.personalguardian.accountability.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.widget.Toast
import android.net.Uri
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.personalguardian.accountability.GuardianApplication
import com.personalguardian.accountability.ai.AiChatClient
import com.personalguardian.accountability.ai.AiMemoryStore
import com.personalguardian.accountability.ai.ChatMessage
import com.personalguardian.accountability.service.AutoCloseScheduler
import com.personalguardian.accountability.service.GuardianAccessibilityService
import com.personalguardian.accountability.ui.ScreenCaptureActivity
import com.personalguardian.accountability.util.AppLookup
import com.personalguardian.accountability.util.Constants
import com.personalguardian.accountability.util.ContactsHelper
import com.personalguardian.accountability.util.ScheduleContext
import com.personalguardian.accountability.youtube.LectureLauncher
import com.personalguardian.accountability.youtube.VideoRanker
import com.personalguardian.accountability.youtube.YouTubeSearchClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Anything Guardian is about to DO on your behalf rather than just say —
 * opening an app, placing a call, sending a message — waits here for an
 * explicit yes/no before it actually happens. Mirrors the sealed class that
 * used to live only in AiTutorActivity.
 */
private sealed class PendingAction {
    data class OpenApp(val found: AppLookup.Found) : PendingAction()
    data class Call(val displayName: String, val number: String) : PendingAction()
    data class SendSms(val displayName: String, val number: String, val text: String) : PendingAction()
    data class OpenWhatsApp(val displayName: String, val number: String, val text: String) : PendingAction()
    data class OpenUrl(val label: String, val url: String) : PendingAction()
    data class ScriptedCall(
        val displayName: String, val number: String, val purpose: String, val opening: String
    ) : PendingAction()
}

/** A speakerphone call Guardian is helping with, one orb tap per turn. */
private class CallSession(val name: String, val purpose: String, val opening: String) {
    var openingSpoken = false
    var busy = false
    val turns = mutableListOf<ChatMessage>()
}

/**
 * The actual "Jarvis" behind the floating companion: runs entirely headless,
 * with no screen of its own — tapping the floater calls [startConversation]
 * directly from the overlay window's touch handler, so whatever app you were
 * in (Instagram, WhatsApp, anything) is never paused or switched away from.
 * Only an action you explicitly confirm (open an app, place a call, etc.)
 * ever causes something else to come to the foreground, and only because
 * that's inherently what that action is.
 *
 * This duplicates AiTutorActivity's command routing rather than sharing it,
 * because that screen's version is wired to its own chat-bubble views and
 * ActivityResultLaunchers for runtime permissions, neither of which a
 * headless assistant has. The two are kept behaviorally in sync by hand when
 * one changes — see AiTutorActivity's matching routeTo* functions.
 *
 * One permission-flow difference from the typed-chat screen: if CALL_PHONE or
 * SEND_SMS isn't granted yet, there is no Activity here to request it from, so
 * this says so out loud and asks you to open Guardian once instead of
 * launching a permission dialog over whatever app you're in.
 */
class JarvisHeadlessAssistant(private val context: Context) {

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val voiceController = VoiceController(context)
    private val memoryStore by lazy { AiMemoryStore(context, GuardianApplication.from(context).secureKeyStore) }
    private val messages = mutableListOf<ChatMessage>()

    init {
        instance = this
    }

    private var latestReportJson: String? = null
    private var todaysEventsSummary: String? = null
    private var contextLoaded = false

    private var pendingAction: PendingAction? = null
    private var conversationActive = false
    private var consecutiveListenErrors = 0

    // ---- Block/study-block "why do you need this" challenge --------------
    // Set by [challengeBlockedApp], called from GuardianAccessibilityService
    // the instant a locked/study-blocked app gets kicked home. Guardian asks
    // the question out loud right away (no mic needed for that). The *next*
    // orb tap answers it — startConversation() below routes there instead of
    // a fresh "what do you need" greeting, since tap-to-talk is deliberate
    // (see class doc) and this is one question, one pushback, not a new
    // open-ended conversation.
    private var awaitingChallengeReason = false
    private var challengeAppLabel: String? = null

    private val stopPhrases = listOf(
        "stop", "stop listening", "that's all", "thats all", "goodbye", "bye", "go to sleep", "quiet", "never mind that"
    )

    private fun isStopPhrase(lower: String): Boolean = stopPhrases.any { lower == it || lower == "$it." }

    private var call: CallSession? = null
    private val callAudio = CallAudio()

    /** Called once per orb tap. During a call Guardian placed, the tap takes the
     * next turn on the call; otherwise it greets you and starts listening. */
    fun startConversation() {
        val current = call
        if (current != null) {
            if (inCall()) {
                takeCallTurn(current)
                return
            }
            call = null
        }
        if (awaitingChallengeReason) {
            listenForChallengeAnswer()
            return
        }
        // A second tap starts over with a fresh greeting.
        if (conversationActive) stopConversation()
        val keyStore = GuardianApplication.from(context).secureKeyStore

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            speakOnce("I need microphone permission first — open Guardian once and grant it, then tap me again.")
            return
        }
        if (keyStore.openAiApiKey.isNullOrBlank()) {
            speakOnce("Add an AI key in Settings first — OpenAI or a custom provider — and I can start chatting.")
            return
        }

        conversationActive = true
        consecutiveListenErrors = 0
        JarvisVoiceState.update(JarvisVoiceState.State.THINKING)

        scope.launch {
            if (!contextLoaded) loadContext()
            if (!conversationActive) return@launch // stopped while loading
            speak(pickGreeting()) { if (conversationActive) listen() }
        }
    }

    /** Called from GuardianAccessibilityService the moment a locked or
     * study-blocked app gets sent home. Speaks the challenge immediately —
     * answering it is what the next orb tap is for. */
    fun challengeBlockedApp(appLabel: String) {
        val keyStore = GuardianApplication.from(context).secureKeyStore
        if (!keyStore.voiceReplyEnabled) return
        if (keyStore.openAiApiKey.isNullOrBlank()) {
            // No AI key means there's no one to hear the justification and
            // push back — still say something rather than going silent.
            speakOnce("That's blocked right now — back to studying.")
            return
        }
        awaitingChallengeReason = true
        challengeAppLabel = appLabel
        conversationActive = false
        JarvisVoiceState.update(JarvisVoiceState.State.SPEAKING)
        voiceController.speak("(stern) Why do you need $appLabel right now? Tap me and tell me.") {
            JarvisVoiceState.update(JarvisVoiceState.State.IDLE)
        }
    }

    private fun listenForChallengeAnswer() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            speakOnce("I need microphone permission first — open Guardian once and grant it, then tap me again.")
            return
        }
        conversationActive = true
        consecutiveListenErrors = 0
        JarvisVoiceState.update(JarvisVoiceState.State.LISTENING)
        voiceController.startListening(
            onResult = { text ->
                consecutiveListenErrors = 0
                handleChallengeAnswer(text)
            },
            onError = {
                consecutiveListenErrors++
                if (consecutiveListenErrors < 4) {
                    android.os.Handler(android.os.Looper.getMainLooper())
                        .postDelayed({ listenForChallengeAnswer() }, 500)
                } else {
                    consecutiveListenErrors = 0
                    awaitingChallengeReason = false
                    conversationActive = false
                    reply("Tap me when you're ready to tell me.", endsConversation = true)
                }
            }
        )
    }

    /** One question, one pushback, done — not an open-ended argument. */
    private fun handleChallengeAnswer(text: String) {
        val appLabel = challengeAppLabel ?: "that app"
        awaitingChallengeReason = false
        challengeAppLabel = null
        val keyStore = GuardianApplication.from(context).secureKeyStore
        val apiKey = keyStore.openAiApiKey
        if (apiKey.isNullOrBlank()) {
            reply("Back to studying — that's what this block is for.", endsConversation = true)
            return
        }
        JarvisVoiceState.update(JarvisVoiceState.State.THINKING)
        scope.launch {
            val systemPrompt = "You are Guardian, a strict but caring accountability coach speaking " +
                "out loud. The user just tried to open \"$appLabel\" during a block they set for " +
                "themselves, and said this when asked why: \"$text\". Reply in one or two short " +
                "sentences: briefly acknowledge the reason without shaming them, then firmly redirect " +
                "them back to studying or work right now. No lecture, no moralizing, vary your " +
                "phrasing each time. No emotion tag needed."
            val replyText = withContext(Dispatchers.IO) {
                runCatching {
                    AiChatClient().send(
                        apiKey, systemPrompt, listOf(ChatMessage("user", text)),
                        baseUrl = keyStore.aiBaseUrl, model = keyStore.aiModel
                    )
                }.getOrElse { "Noted — but that stays closed right now. Back to studying." }
            }
            reply(replyText, endsConversation = true)
        }
    }

    fun stopConversation() {
        if (!conversationActive) return
        conversationActive = false
        voiceController.stopListening()
        voiceController.stopSpeaking()
        JarvisVoiceState.update(JarvisVoiceState.State.IDLE)
    }

    /** One short TTS line with no conversation loop attached — used for the
     * "can't start yet" messages above, where listening wouldn't make sense. */
    private fun speakOnce(text: String) {
        JarvisVoiceState.update(JarvisVoiceState.State.SPEAKING)
        voiceController.speak(text) { JarvisVoiceState.update(JarvisVoiceState.State.IDLE) }
    }

    private suspend fun loadContext() {
        withContext(Dispatchers.IO) {
            val loaded = runCatching { memoryStore.syncFromDrive() }.getOrNull()
            if (loaded != null) messages.addAll(loaded)
            latestReportJson = runCatching { memoryStore.fetchLatestWeeklyReport() }.getOrNull()

            val keyStore = GuardianApplication.from(context).secureKeyStore
            if (keyStore.calendarEnabled && keyStore.isDriveSignedIn()) {
                todaysEventsSummary = runCatching {
                    val token = com.personalguardian.accountability.drive.DriveAuthManager(context)
                        .getCalendarAccessToken() ?: return@runCatching null
                    val events = com.personalguardian.accountability.calendar.CalendarClient(token).listTodayEvents()
                    if (events.isEmpty()) "No events on your calendar today." else events.joinToString("; ") { it.title }
                }.getOrNull()
            }
        }
        contextLoaded = true
    }

    /** Varied on purpose — "it should be thinking of this itself", not reciting
     * one fixed line every time. Picked locally (no network round-trip) so the
     * floater starts listening immediately instead of waiting on an AI call
     * just to say hello. */
    private var lastGreeting: String? = null

    private fun pickGreeting(): String {
        val hour = java.time.LocalTime.now().hour
        val timeOfDay = when {
            hour < 12 -> "morning"
            hour < 17 -> "afternoon"
            else -> "evening"
        }
        val lines = listOf(
            "What's up, Vaibhav? What do you need?",
            "Good $timeOfDay, Vaibhav. What can I do for you?",
            "I'm here — what's on your mind?",
            "Go ahead, I'm listening.",
            "Yes? What do you need?",
            "At your service — what's the task?"
        )
        val line = lines.filter { it != lastGreeting }.random()
        lastGreeting = line
        return "(cheerful) $line"
    }

    private fun listen() {
        if (!conversationActive) return
        JarvisVoiceState.update(JarvisVoiceState.State.LISTENING)
        voiceController.startListening(
            onResult = { text ->
                consecutiveListenErrors = 0
                handle(text)
            },
            onError = {
                if (!conversationActive) return@startListening
                consecutiveListenErrors++
                if (consecutiveListenErrors < 4) {
                    JarvisVoiceState.update(JarvisVoiceState.State.LISTENING)
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ listen() }, 500)
                } else {
                    consecutiveListenErrors = 0
                    reply("I'll stop listening for now — tap me again whenever you need me.", endsConversation = true)
                }
            }
        )
    }

    /** The single sink every route function below ends at: speaks the text,
     * then (unless the conversation just ended) resumes listening — the
     * actual hands-free loop. */
    private fun reply(text: String, endsConversation: Boolean = false) {
        if (endsConversation) conversationActive = false
        messages.add(ChatMessage("assistant", FishTts.stripTags(text)))
        JarvisVoiceState.update(JarvisVoiceState.State.SPEAKING)
        voiceController.speak(text) {
            if (conversationActive) listen() else JarvisVoiceState.update(JarvisVoiceState.State.IDLE)
        }
    }

    private fun speak(text: String, onDone: () -> Unit) {
        JarvisVoiceState.update(JarvisVoiceState.State.SPEAKING)
        voiceController.speak(text) { onDone() }
    }

    // ---- Dispatch ------------------------------------------------------

    private fun handle(rawText: String) {
        val text = rawText.trim()
        if (text.isBlank()) { if (conversationActive) listen(); return }
        messages.add(ChatMessage("user", text))
        val lower = text.lowercase()
        val keyStore = GuardianApplication.from(context).secureKeyStore
        val apiKey = keyStore.openAiApiKey
        if (apiKey.isNullOrBlank()) { reply("I've lost my AI key — check Settings.", endsConversation = true); return }

        if (pendingAction == null && isStopPhrase(lower)) {
            reply("Okay, I'll stop listening. Tap me again whenever you need me.", endsConversation = true)
            return
        }

        val pending = pendingAction
        if (pending != null) {
            // Whole words only, and any "no" wins: "don't send it" must never send.
            val declines = Regex("\\b(no|nope|not|don'?t|cancel|stop|never ?mind)\\b").containsMatchIn(lower)
            val confirms = Regex("\\b(yes|yeah|yep|sure|confirm|ok|okay)\\b").containsMatchIn(lower)
            when {
                declines -> { pendingAction = null; reply("Okay, cancelled.") }
                confirms -> executePendingAction(pending)
                else -> reply("Just to confirm — ${describe(pending)}? (yes/no)")
            }
            return
        }

        when {
            isBlockRequest(lower) -> routeToBlockApp(text, lower)
            isTimedExitRequest(lower) -> routeToTimedExit(text, lower)
            isCloseRequest(lower) -> routeToCloseApp(text, lower)
            isReadScreenRequest(lower) -> routeToReadScreen(text)
            isScriptedCallRequest(lower) -> routeToScriptedCall(text, apiKey)
            isProfessorRequest(lower) -> routeToProfessor(text, lower, apiKey)
            isGoodMorningRequest(lower) -> routeToGoodMorning()
            lower.contains("chatgpt") -> routeToChatGpt(text)
            isLectureRequest(lower) -> routeToLecture(text, keyStore.youtubeApiKey, apiKey)
            isCallRequest(lower) -> routeToCall(text)
            isMessageRequest(lower) -> routeToMessage(text, lower)
            isWebLookupRequest(lower) -> routeToWebLookup(text)
            isGenericOpenRequest(lower) -> routeToGenericOpen(text)
            else -> routeToTutor(apiKey, keyStore)
        }
    }

    private fun isLectureRequest(lower: String): Boolean {
        val mentionsMedia = lower.contains("lecture") || lower.contains("video") || lower.contains("youtube")
        val mentionsIntent = lower.contains("open") || lower.contains("find") || lower.contains("recommend") ||
            lower.contains("watch") || lower.contains("play")
        return mentionsMedia && mentionsIntent
    }

    private fun isGenericOpenRequest(lower: String): Boolean =
        lower.startsWith("open ") || lower.startsWith("launch ")

    private fun isCallRequest(lower: String): Boolean =
        lower.startsWith("call ") || lower.startsWith("phone ") || lower.startsWith("dial ")

    private fun isMessageRequest(lower: String): Boolean =
        lower.startsWith("message ") || lower.startsWith("text ") || lower.startsWith("whatsapp ") ||
            lower.startsWith("sms ")

    private fun isWebLookupRequest(lower: String): Boolean =
        lower.startsWith("search for ") || lower.startsWith("search ") ||
            lower.startsWith("look up ") || lower.startsWith("google ")

    private fun isGoodMorningRequest(lower: String): Boolean =
        lower.contains("good morning") || lower == "morning"

    /** "block instagram for an hour", "block me from opening this for 30 minutes" —
     * a real lockout, checked before the "close/exit now" check below since both
     * can contain "exit"/"close"-shaped words ("block me from opening it again"). */
    private fun isBlockRequest(lower: String): Boolean =
        (lower.startsWith("block ") || lower.contains("don't let me open") || lower.contains("dont let me open")) &&
            parseDurationMillis(lower) != null

    /** "exit instagram after 5 minutes", "close this in ten minutes" — a timed,
     * one-off exit, distinct from an ongoing lockout: it fires once and doesn't
     * stop you reopening the app right after. */
    private fun isTimedExitRequest(lower: String): Boolean =
        (lower.startsWith("exit ") || lower.startsWith("close ")) &&
            (lower.contains(" after ") || lower.contains(" in ")) &&
            parseDurationMillis(lower) != null

    /** "close instagram", "exit this" — immediate, no timer, no lockout. */
    private fun isCloseRequest(lower: String): Boolean =
        lower.startsWith("close ") || lower.startsWith("exit ") || lower == "close" || lower == "exit"

    private fun isReadScreenRequest(lower: String): Boolean =
        (lower.contains("read") && (lower.contains("screen") || lower.contains("this app"))) ||
            lower.contains("screenshot") || lower.contains("screen shot") ||
            lower.contains("on my screen") || lower.contains("this screen") ||
            lower.contains("my doubt") && lower.contains("this")

    private fun isProfessorRequest(lower: String): Boolean =
        Regex("^(ask|message|text|whatsapp|sms|tell)\\b").containsMatchIn(lower) &&
            Regex("\\b(professor|prof|sir|ma'?am|madam|teacher|faculty)\\b").containsMatchIn(lower)

    /** "Call Kumar sir and ask ..." — a plain "call Mom" stays an ordinary call. */
    private fun isScriptedCallRequest(lower: String): Boolean =
        isCallRequest(lower) && Regex("\\b(ask|tell|say|saying)\\b").containsMatchIn(lower)

    private fun describe(action: PendingAction): String = when (action) {
        is PendingAction.OpenApp -> "open ${action.found.label}"
        is PendingAction.Call -> "call ${action.displayName}"
        is PendingAction.SendSms -> "text ${action.displayName}: \u201C${action.text}\u201D"
        is PendingAction.OpenWhatsApp -> "open WhatsApp to ${action.displayName} with that message typed in"
        is PendingAction.ScriptedCall -> "call ${action.displayName}"
        is PendingAction.OpenUrl -> "search for \u201C${action.label}\u201D"
    }

    // ---- Routes ---------------------------------------------------------

    private fun routeToGenericOpen(text: String) {
        val appName = text.replace(Regex("(?i)^open |^launch "), "").trim()
        val found = AppLookup.find(context, appName)
        if (found == null) {
            reply("I couldn't find an app called \u201C$appName\u201D on your phone.")
            return
        }
        pendingAction = PendingAction.OpenApp(found)
        reply("Open ${found.label}? (yes/no)")
    }

    private fun routeToCall(text: String) {
        val target = text.replace(Regex("(?i)^call |^phone |^dial "), "").trim()
        if (target.isBlank()) { reply("Who should I call?"); return }
        val rawDigits = target.filter { it.isDigit() || it == '+' }
        val looksLikeNumber = rawDigits.length >= 6 &&
            rawDigits.length.toDouble() / target.length.coerceAtLeast(1) > 0.6
        if (looksLikeNumber) {
            pendingAction = PendingAction.Call(target, rawDigits)
            reply("Call $rawDigits? (yes/no)")
            return
        }
        val found = ContactsHelper.findNumber(context, target)
        when {
            found != null -> {
                pendingAction = PendingAction.Call(found.displayName, found.number)
                reply("Call ${found.displayName}? (yes/no)")
            }
            !ContactsHelper.hasPermission(context) -> reply(
                "I don't have Contacts permission, so I can't look up \u201C$target\u201D by name. " +
                    "Tell me the phone number directly and I'll confirm before calling."
            )
            else -> reply("I couldn't find \u201C$target\u201D in your contacts — try the phone number instead?")
        }
    }

    private fun routeToMessage(text: String, lower: String) {
        val viaWhatsApp = lower.startsWith("whatsapp ")
        val stripped = text.replace(Regex("(?i)^message |^text |^whatsapp |^sms "), "").trim()

        val separatorMatch = Regex("^(.+?)\\s*[:,]\\s*(.+)$").find(stripped)
        val (namePart, bodyPart) = if (separatorMatch != null) {
            separatorMatch.groupValues[1] to separatorMatch.groupValues[2]
        } else {
            val firstSpace = stripped.indexOf(' ')
            if (firstSpace < 0) { reply("Who should I message, and what should it say?"); return }
            stripped.substring(0, firstSpace) to stripped.substring(firstSpace + 1)
        }

        val body = bodyPart.trim()
        if (body.isBlank()) { reply("What should the message to $namePart say?"); return }

        val found = ContactsHelper.findNumber(context, namePart)
        if (found == null) {
            if (!ContactsHelper.hasPermission(context)) {
                reply(
                    "I don't have Contacts permission, so I can't look up \u201C$namePart\u201D by name. " +
                        "Give me the phone number directly and I'll confirm before sending."
                )
            } else {
                reply("I couldn't find \u201C$namePart\u201D in your contacts.")
            }
            return
        }

        if (viaWhatsApp) {
            pendingAction = PendingAction.OpenWhatsApp(found.displayName, found.number, body)
            reply("Open WhatsApp to ${found.displayName} with \u201C$body\u201D typed in — you'll tap send yourself. (yes/no)")
        } else {
            pendingAction = PendingAction.SendSms(found.displayName, found.number, body)
            reply("Text ${found.displayName}: \u201C$body\u201D? (yes/no)")
        }
    }

    private fun routeToWebLookup(text: String) {
        val query = text.replace(Regex("(?i)^search for |^search |^look up |^google "), "").trim()
        if (query.isBlank()) { reply("What should I look up?"); return }
        val url = "https://www.google.com/search?q=" + Uri.encode(query)
        pendingAction = PendingAction.OpenUrl(query, url)
        reply("Search for \u201C$query\u201D in a new browser tab? (yes/no)")
    }

    private fun routeToGoodMorning() {
        JarvisVoiceState.update(JarvisVoiceState.State.THINKING)
        scope.launch {
            val plan = withContext(Dispatchers.IO) { ScheduleContext.summarizeFullDay(context) }
            reply("Good morning! $plan")
        }
    }

    private fun routeToChatGpt(text: String) {
        val cleaned = text.replace(Regex("(?i)ask chatgpt|chatgpt"), "").trim().ifBlank { text }
        GuardianAccessibilityService.pendingChatGptPrompt = cleaned
        val launchIntent = context.packageManager.getLaunchIntentForPackage(Constants.CHATGPT_PACKAGE)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
            reply("Opening ChatGPT with your question…")
        } else {
            GuardianAccessibilityService.pendingChatGptPrompt = null
            reply("The ChatGPT app doesn't seem to be installed. Want me to answer it myself instead?")
        }
    }

    private fun routeToLecture(query: String, youtubeApiKey: String?, openAiKey: String) {
        if (youtubeApiKey.isNullOrBlank()) {
            reply("Add a YouTube API key in Settings so I can search for lectures.")
            return
        }
        JarvisVoiceState.update(JarvisVoiceState.State.THINKING)
        scope.launch {
            val pick = withContext(Dispatchers.IO) {
                runCatching {
                    val keyStore = GuardianApplication.from(context).secureKeyStore
                    val candidates = YouTubeSearchClient(youtubeApiKey).searchEnglishBiased(query)
                    VideoRanker(openAiKey, keyStore.aiBaseUrl, keyStore.aiModel).pickBest(query, candidates)
                }.getOrNull()
            }
            if (pick == null) {
                reply("Couldn't find a confident English-language match for that — try rephrasing?")
            } else {
                val confidenceNote = if (pick.languageConfident) "" else
                    " — heads up, I can't be fully certain this is English until you watch it"
                reply("Opening \u201C${pick.candidate.title}\u201D — ${pick.reasoning}$confidenceNote")
                withContext(Dispatchers.IO) { LectureLauncher.openVideo(context, pick.candidate) }
            }
        }
    }

    private fun routeToTutor(apiKey: String, keyStore: com.personalguardian.accountability.security.SecureKeyStore) {
        JarvisVoiceState.update(JarvisVoiceState.State.THINKING)
        scope.launch {
            val systemPrompt = buildSystemPrompt()
            val replyText = withContext(Dispatchers.IO) {
                runCatching {
                    AiChatClient().send(
                        apiKey, systemPrompt, messages.takeLast(20),
                        baseUrl = keyStore.aiBaseUrl, model = keyStore.aiModel
                    )
                }.getOrElse { "Sorry — I couldn't reach the AI service just now. Please try again in a moment." }
            }
            reply(replyText)
            withContext(Dispatchers.IO) { memoryStore.save(messages) }
        }
    }

    private fun buildSystemPrompt(): String = buildString {
        append(
            "You are Guardian's voice assistant, speaking out loud (hands-free), so keep replies " +
                "short and conversational — a sentence or two, not a lecture, unless asked for detail. " +
                "You may begin a reply with one emotion tag in parentheses, like (excited) or (calm). "
        )
        if (latestReportJson != null) {
            append(
                "When asked to assess performance/progress/habits, use this JSON summary of the " +
                    "most recent weekly usage report as ground truth: $latestReportJson"
            )
        } else {
            append("No usage report is available yet, so say so plainly if asked to assess performance.")
        }
        if (todaysEventsSummary != null) append(" Today's calendar: $todaysEventsSummary")
    }

    // ---- Blocking, timed exits, closing, reading the screen -------------

    /** Best-effort natural-language duration parser: "an hour", "half an hour",
     * "a minute", "30 minutes", "2 hours", "10 mins". Null if nothing recognizable
     * is found — callers treat that as "this wasn't actually this kind of request." */
    private fun parseDurationMillis(lower: String): Long? {
        if (lower.contains("half an hour") || lower.contains("half hour")) return 30 * 60_000L
        // "an hour", "another hour", "one hour", "a hour" (STT typo-tolerant) —
        // every natural phrasing for a single hour, checked before the digit
        // fallback below, which wouldn't catch any of these.
        if (Regex("\\b(an|another|one|a)\\s+hour\\b").containsMatchIn(lower)) return 60 * 60_000L
        if (Regex("\\b(a|one)\\s+minute\\b").containsMatchIn(lower)) return 60_000L

        var totalMillis = 0L
        var matchedAnything = false
        Regex("(\\d+)\\s*(hour|hr)s?").findAll(lower).forEach {
            totalMillis += it.groupValues[1].toLong() * 60 * 60_000L
            matchedAnything = true
        }
        Regex("(\\d+)\\s*(minute|min)s?").findAll(lower).forEach {
            totalMillis += it.groupValues[1].toLong() * 60_000L
            matchedAnything = true
        }
        return if (matchedAnything) totalMillis else null
    }

    private fun describeDuration(millis: Long): String {
        val totalMinutes = (millis / 60_000L).coerceAtLeast(1)
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        return buildString {
            if (hours > 0) append(if (hours == 1L) "1 hour" else "$hours hours")
            if (hours > 0 && minutes > 0) append(" ")
            if (minutes > 0 || hours == 0L) append(if (minutes == 1L) "1 minute" else "$minutes minutes")
        }
    }

    /** Resolves "instagram" to a real package, or "this"/"it"/no name at all to
     * whatever app is currently in the foreground — the natural reading of
     * "block me from opening this for an hour" while you're sitting in it. */
    private fun resolveTarget(strippedText: String): AppLookup.Found? {
        val cleaned = strippedText
            .replace(Regex("(?i)\\bme from opening\\b"), "")
            .replace(Regex("(?i)\\bdon'?t let me open\\b"), "")
            .replace(Regex("(?i)\\b(this app|this|it|the app|again|myself)\\b"), "")
            .trim()

        if (cleaned.isBlank()) {
            val fgPackage = GuardianAccessibilityService.currentForegroundPackage ?: return null
            val label = runCatching {
                val pm = context.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(fgPackage, 0)).toString()
            }.getOrDefault(fgPackage)
            return AppLookup.Found(fgPackage, label)
        }
        return AppLookup.find(context, cleaned)
    }

    private fun routeToBlockApp(text: String, lower: String) {
        val durationMillis = parseDurationMillis(lower)
        if (durationMillis == null) { reply("For how long should I block it?"); return }

        val afterTrigger = text.replace(Regex("(?i)^block "), "")
        val withoutDuration = afterTrigger
            .replace(Regex("(?i)\\bfor\\s+.*$"), "")
            .trim()
        val target = resolveTarget(withoutDuration)

        if (target == null) {
            reply("Which app should I block — and is it open right now?")
            return
        }
        if (target.packageName in Constants.ALWAYS_ALLOWED_PACKAGES) {
            reply(
                if (target.packageName == Constants.GPAY_PACKAGE) {
                    "I'll never block GPay — that one's off-limits, by design."
                } else {
                    "I can't block ${target.label} — it's a core system app Guardian always leaves alone."
                }
            )
            return
        }

        scope.launch {
            withContext(Dispatchers.IO) {
                GuardianApplication.from(context).repository.lockApp(target.packageName, durationMillis)
            }
            reply("${target.label} is blocked for ${describeDuration(durationMillis)}.")
            if (target.packageName == GuardianAccessibilityService.currentForegroundPackage) {
                GuardianAccessibilityService.exitCurrentApp()
            }
        }
    }

    private fun routeToTimedExit(text: String, lower: String) {
        val durationMillis = parseDurationMillis(lower) ?: run {
            reply("After how long should I pull you out?"); return
        }
        val afterTrigger = text.replace(Regex("(?i)^(exit|close) "), "")
        val withoutDuration = afterTrigger
            .replace(Regex("(?i)\\b(after|in)\\s+.*$"), "")
            .trim()
        val target = resolveTarget(withoutDuration)

        if (target == null) {
            reply("Which app, and is it open right now?")
            return
        }
        AutoCloseScheduler.schedule(context, System.currentTimeMillis() + durationMillis, target.packageName, null)
        reply("Got it — I'll pull you out of ${target.label} in ${describeDuration(durationMillis)}.")
    }

    private fun routeToCloseApp(text: String, lower: String) {
        val afterTrigger = text.replace(Regex("(?i)^(close|exit)\\s*"), "").trim()
        val foreground = GuardianAccessibilityService.currentForegroundPackage
        if (foreground == null) {
            reply("I can't tell what's open right now.")
            return
        }
        if (afterTrigger.isNotBlank()) {
            val target = AppLookup.find(context, afterTrigger)
            if (target != null && target.packageName != foreground) {
                reply("${target.label} isn't the app you're in right now — I can only exit what's open in front of you.")
                return
            }
        }
        GuardianAccessibilityService.exitCurrentApp()
        reply("Done.")
    }

    /** One user-approved screenshot, explained out loud. Android shows its own
     * permission dialog first. ScreenCaptureActivity refuses GPay, messaging,
     * email and browser screens. */
    private fun routeToReadScreen(question: String) {
        if (GuardianAccessibilityService.currentForegroundPackage in Constants.NEVER_CLASSIFY_PACKAGES) {
            reply("I don't read GPay, messages, email or browser screens.")
            return
        }
        JarvisVoiceState.update(JarvisVoiceState.State.THINKING)
        ScreenCaptureActivity.onResult = { answer -> reply(answer) }
        val intent = Intent(context, ScreenCaptureActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(ScreenCaptureActivity.EXTRA_QUESTION, question)
        context.startActivity(intent)
    }

    /** Drafts a note to a teacher. The line saying it is an AI assistant is
     * added here in code, so no draft can leave it out. Nothing is sent without
     * a spoken yes. */
    private fun routeToProfessor(text: String, lower: String, apiKey: String) {
        val keyStore = GuardianApplication.from(context).secureKeyStore
        JarvisVoiceState.update(JarvisVoiceState.State.THINKING)
        scope.launch {
            val draft = withContext(Dispatchers.IO) {
                runCatching {
                    val raw = AiChatClient().send(
                        apiKey,
                        "Turn the student's spoken request into JSON only: {\"contact\": string, \"message\": string}. " +
                            "contact is the teacher's name as it would be saved in the phone, for example Kumar Sir. " +
                            "Leave it empty if no name was said. message is a short polite request written by " +
                            "an assistant about the student, calling him Vaibhav and the reader Sir or Ma'am. " +
                            "Do not greet, sign or invent details such as dates or unit numbers.",
                        listOf(ChatMessage("user", text)),
                        baseUrl = keyStore.aiBaseUrl, model = keyStore.aiModel
                    )
                    val json = org.json.JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1))
                    json.getString("contact").trim() to json.getString("message").trim()
                }.getOrNull()
            }
            if (!conversationActive) return@launch
            if (draft == null || draft.second.isBlank()) {
                reply("I couldn't draft that. Please say it again.")
                return@launch
            }
            val (name, body) = draft
            if (name.isBlank()) {
                reply("Which teacher? Say the whole request again with the name.")
                return@launch
            }
            val shortName = name.replace(Regex("(?i)\\b(professor|prof|sir|ma'?am|madam)\\b\\.?"), "").trim()
            val found = ContactsHelper.findNumber(context, name)
                ?: shortName.takeIf { it.isNotBlank() }?.let { ContactsHelper.findNumber(context, it) }
            if (found == null) {
                reply("I couldn't find $name in your contacts.")
                return@launch
            }
            val message = "Hello, I am the AI assistant of Vaibhav S, writing on his behalf. $body"
            val bySms = lower.startsWith("sms ") || lower.startsWith("text ")
            val note = if (lower.startsWith("call ")) "I can't talk on a phone call, so I drafted a message. " else ""
            pendingAction = if (bySms) {
                PendingAction.SendSms(found.displayName, found.number, message)
            } else {
                PendingAction.OpenWhatsApp(found.displayName, found.number, message)
            }
            val how = if (bySms) "Send this text" else "Open WhatsApp with this"
            reply("$note$how to ${found.displayName}? $message Yes or no?")
        }
    }

    // ---- Calls Guardian speaks on ---------------------------------------

    private fun routeToScriptedCall(text: String, apiKey: String) {
        val keyStore = GuardianApplication.from(context).secureKeyStore
        JarvisVoiceState.update(JarvisVoiceState.State.THINKING)
        scope.launch {
            val draft = withContext(Dispatchers.IO) {
                runCatching {
                    val raw = AiChatClient().send(
                        apiKey,
                        "Turn the spoken request into JSON only: {\"contact\": string, \"message\": string}. " +
                            "contact is who to call, as saved in the phone. message is what an assistant " +
                            "should say to them on behalf of Vaibhav, short and polite, referring to him " +
                            "as Vaibhav. Do not greet or invent details.",
                        listOf(ChatMessage("user", text)),
                        baseUrl = keyStore.aiBaseUrl, model = keyStore.aiModel
                    )
                    val json = org.json.JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1))
                    json.getString("contact").trim() to json.getString("message").trim()
                }.getOrNull()
            }
            if (!conversationActive) return@launch
            if (draft == null || draft.first.isBlank() || draft.second.isBlank()) {
                reply("I couldn't draft that call. Please say who to call and what to say.")
                return@launch
            }
            val (name, message) = draft
            val digits = name.filter { it.isDigit() || it == '+' }
            val shortName = name.replace(Regex("(?i)\\b(professor|prof|sir|ma'?am|madam)\\b\\.?"), "").trim()
            val found = ContactsHelper.findNumber(context, name)
                ?: shortName.takeIf { it.isNotBlank() }?.let { ContactsHelper.findNumber(context, it) }
            val number = found?.number ?: digits.takeIf { it.length >= 6 }
            if (number == null) {
                reply("I couldn't find $name in your contacts.")
                return@launch
            }
            val label = found?.displayName ?: name
            // The AI and listening notice is fixed here so no draft can drop it.
            val opening = "(friendly) Hello, I am the AI assistant of Vaibhav S. You are on speaker, " +
                "and I am listening so that I can reply. $message"
            pendingAction = PendingAction.ScriptedCall(label, number, message, opening)
            reply("Call $label and say: ${FishTts.stripTags(opening)} Yes or no?")
        }
    }

    private fun placeScriptedCall(action: PendingAction.ScriptedCall) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            reply("I don't have Phone permission yet. Open Guardian once to grant it.")
            return
        }
        // Stop the normal conversation so the microphone is free for the call.
        conversationActive = false
        voiceController.stopListening()
        speak("Dialling. Turn on Speaker and your volume, then tap me when they answer.") {
            call = CallSession(action.displayName, action.purpose, action.opening)
            JarvisVoiceState.update(JarvisVoiceState.State.IDLE)
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_CALL, Uri.parse("tel:${Uri.encode(action.number)}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.onFailure {
                call = null
                speakOnce("I couldn't place that call.")
            }
        }
    }

    private fun inCall(): Boolean {
        val mode = (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager).mode
        return mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
    }

    /** First tap reads the opening. Each later tap listens until the other
     * person goes quiet (or you tap again), then answers aloud. */
    private fun takeCallTurn(session: CallSession) {
        if (session.busy) {
            callAudio.stop()
            return
        }
        session.busy = true
        if (!session.openingSpoken) {
            session.openingSpoken = true
            session.turns.add(ChatMessage("assistant", FishTts.stripTags(session.opening)))
            sayOnCall(session, session.opening)
            return
        }
        val keyStore = GuardianApplication.from(context).secureKeyStore
        JarvisVoiceState.update(JarvisVoiceState.State.LISTENING)
        scope.launch {
            val heard = withContext(Dispatchers.IO) {
                runCatching {
                    callAudio.record()?.let {
                        callAudio.transcribe(it, keyStore.openAiApiKey, keyStore.aiBaseUrl, keyStore.fishApiKey)
                    }
                }.getOrNull()
            }
            if (heard == null) {
                // Shown, not spoken, so the other person doesn't hear it.
                Toast.makeText(context, "I couldn't hear or transcribe that. Is Speaker on?", Toast.LENGTH_LONG).show()
                session.busy = false
                JarvisVoiceState.update(JarvisVoiceState.State.IDLE)
                return@launch
            }
            JarvisVoiceState.update(JarvisVoiceState.State.THINKING)
            session.turns.add(ChatMessage("user", heard))
            val answer = withContext(Dispatchers.IO) {
                runCatching {
                    AiChatClient().send(
                        keyStore.openAiApiKey.orEmpty(),
                        "You are the AI assistant of Vaibhav S, speaking aloud on a phone call with " +
                            "${session.name}. Why you called: ${session.purpose}. Answer in one or two " +
                            "short polite sentences. Never agree to a time, payment or promise for him; " +
                            "say you will pass it on to him. Never claim to be human. No markdown.",
                        session.turns.takeLast(12),
                        baseUrl = keyStore.aiBaseUrl, model = keyStore.aiModel
                    )
                }.getOrElse { "Sorry, I am having trouble. Vaibhav will get back to you." }
            }
            session.turns.add(ChatMessage("assistant", answer))
            sayOnCall(session, answer)
        }
    }

    private fun sayOnCall(session: CallSession, text: String) {
        if (!inCall()) {
            session.busy = false
            call = null
            JarvisVoiceState.update(JarvisVoiceState.State.IDLE)
            return
        }
        speak(text) {
            session.busy = false
            JarvisVoiceState.update(JarvisVoiceState.State.IDLE)
        }
    }

    // ---- Executing a confirmed action -----------------------------------

    private fun executePendingAction(action: PendingAction) {
        when (action) {
            is PendingAction.OpenApp -> { openApp(action.found); pendingAction = null }
            is PendingAction.Call -> {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) ==
                    PackageManager.PERMISSION_GRANTED
                ) {
                    placeCall(action)
                } else {
                    reply("I don't have Phone permission yet — open Guardian once to grant it, then try again.")
                }
                pendingAction = null
            }
            is PendingAction.SendSms -> {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) ==
                    PackageManager.PERMISSION_GRANTED
                ) {
                    sendSms(action)
                } else {
                    reply("I don't have SMS permission yet — open Guardian once to grant it, then try again.")
                }
                pendingAction = null
            }
            is PendingAction.OpenWhatsApp -> { openWhatsApp(action); pendingAction = null }
            is PendingAction.OpenUrl -> { openUrlInNewTab(action); pendingAction = null }
            is PendingAction.ScriptedCall -> { pendingAction = null; placeScriptedCall(action) }
        }
    }

    private fun openApp(found: AppLookup.Found) {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(found.packageName)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            reply("Opening ${found.label}…")
            context.startActivity(launchIntent)
        } else {
            reply("Couldn't launch ${found.label} — it may not have a regular app screen.")
        }
    }

    private fun placeCall(action: PendingAction.Call) {
        try {
            val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:${action.number}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            reply("Calling ${action.displayName}…")
        } catch (t: Throwable) {
            reply("Couldn't place that call — you can dial ${action.number} manually.")
        }
    }

    private fun sendSms(action: PendingAction.SendSms) {
        try {
            @Suppress("DEPRECATION")
            val smsManager = SmsManager.getDefault()
            smsManager.sendTextMessage(action.number, null, action.text, null, null)
            reply("Sent to ${action.displayName}.")
        } catch (t: Throwable) {
            reply("Couldn't send that text — your carrier or SIM setup may be blocking it.")
        }
    }

    private fun openWhatsApp(action: PendingAction.OpenWhatsApp) {
        val raw = action.number.filter { it.isDigit() || it == '+' }
        // wa.me needs a country code; a bare 10-digit number is taken as Indian.
        val digitsOnly = if (raw.length == 10 && !raw.startsWith("+")) "91$raw" else raw.removePrefix("+")
        val url = "https://wa.me/$digitsOnly?text=" + Uri.encode(action.text)
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            reply("Opened WhatsApp with your message to ${action.displayName} — tap send there to finish.")
        } catch (t: Throwable) {
            reply("Couldn't open WhatsApp — is it installed?")
        }
    }

    private fun openUrlInNewTab(action: PendingAction.OpenUrl) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(action.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
            reply("Opened a new tab for \u201C${action.label}\u201D.")
        } catch (t: Throwable) {
            reply("Couldn't open a browser for that search.")
        }
    }

    companion object {
        @Volatile
        private var instance: JarvisHeadlessAssistant? = null

        /** The assistant instance behind the floating orb, if the foreground
         * service (and so the floater) is alive this process — used by
         * GuardianAccessibilityService to speak a block/study-block
         * challenge through the same voice path the orb already uses,
         * instead of a second separate one. Null only if the floater has
         * never been shown yet (overlay permission missing, feature off). */
        fun instanceOrNull(): JarvisHeadlessAssistant? = instance
    }
}
