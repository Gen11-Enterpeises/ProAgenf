package com.personalguardian.accountability.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.telephony.SmsManager
import android.view.Gravity
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.personalguardian.accountability.GuardianApplication
import com.personalguardian.accountability.R
import com.personalguardian.accountability.ai.AiChatClient
import com.personalguardian.accountability.ai.AiMemoryStore
import com.personalguardian.accountability.ai.ChatMessage
import com.personalguardian.accountability.databinding.ActivityAiTutorBinding
import com.personalguardian.accountability.service.GuardianAccessibilityService
import com.personalguardian.accountability.util.AppLookup
import com.personalguardian.accountability.util.Constants
import com.personalguardian.accountability.util.ContactsHelper
import com.personalguardian.accountability.util.ScheduleContext
import com.personalguardian.accountability.voice.JarvisVoiceState
import com.personalguardian.accountability.voice.VoiceController
import com.personalguardian.accountability.youtube.LectureLauncher
import com.personalguardian.accountability.youtube.VideoRanker
import com.personalguardian.accountability.youtube.YouTubeSearchClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Anything Guardian is about to DO on your behalf rather than just say —
 * opening an app, placing a call, sending a message — waits here for an
 * explicit yes/no before it actually happens. Nothing in this list ever
 * fires from a guess; see the pendingAction handling in onSendClicked.
 */
private sealed class PendingAction {
    data class OpenApp(val found: AppLookup.Found) : PendingAction()
    data class Call(val displayName: String, val number: String) : PendingAction()
    data class SendSms(val displayName: String, val number: String, val text: String) : PendingAction()
    data class OpenWhatsApp(val displayName: String, val number: String, val text: String) : PendingAction()
    data class OpenUrl(val label: String, val url: String) : PendingAction()
}

/**
 * Guardian's single "Ask Guardian" front door — the "mini Jarvis for studies"
 * — a text/voice AI tutor that also understands:
 *  - "find/open/recommend ... lecture/video" → searches YouTube, picks an
 *    English-language result, and opens it directly (see youtube/ package).
 *  - "ask chatgpt ..." → best-effort hands the question to the real ChatGPT
 *    app instead (see automation/ChatGptAutomator — explicitly best-effort).
 *  - "open X" → launches another installed app, always after an explicit
 *    yes/no (see PendingAction above).
 *  - "call X" → places a phone call via the system dialer, always after an
 *    explicit yes/no and the Phone permission.
 *  - "message X: ..." / "text X: ..." / "sms X: ..." → sends a plain SMS via Android's own
 *    SmsManager, always after an explicit yes/no and the SMS permission.
 *  - "whatsapp X: ..." → opens WhatsApp with your message already typed into
 *    the chat with that contact; Guardian stops there and never taps WhatsApp's
 *    own Send button itself (see routeToMessage's doc comment for why).
 *  - "search/look up X" → opens a Google search for X in a brand-new Chrome
 *    tab; Guardian never reads or touches any tab you already had open.
 *  - "good morning" → greets you and reads back today's plan (calendar +
 *    study target) on demand — the same briefing a Guardian-owned alarm you
 *    set in Alarms can also speak automatically. There's no passive
 *    "always-listening for the phrase" mode: that would mean a persistent
 *    background microphone, which Guardian does not run.
 *  - anything else → answered here directly, with your latest Drive-stored
 *    weekly report as context when you ask about your own performance.
 *
 * Voice in (on-device speech recognition) and voice out (on-device
 * text-to-speech, toggle in Settings) are both optional — typing always works.
 */
class AiTutorActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAiTutorBinding
    private lateinit var memoryStore: AiMemoryStore
    private lateinit var voiceController: VoiceController
    private val messages = mutableListOf<ChatMessage>()
    private var latestReportJson: String? = null
    private var todaysEventsSummary: String? = null
    private var sending = false
    private var pendingAction: PendingAction? = null

    /** True when this screen was opened by tapping the floating companion —
     * puts the whole conversation into a hands-free listen/speak/listen loop
     * instead of waiting on typing or a manual mic tap. */
    private var voiceConversationMode = false
    /** Flips to false once the loop should stop (user said a stop phrase, hit
     * "End voice chat", or left the screen) — checked before each re-listen
     * so a reply that arrives after that point doesn't restart the mic. */
    private var conversationActive = true
    private var orbPulseAnimator: android.animation.ObjectAnimator? = null
    private val orbStateListener: (JarvisVoiceState.State) -> Unit = { state -> updateOrbState(state) }

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startListening() else Toast.makeText(this, "Microphone permission is needed for voice input.", Toast.LENGTH_SHORT).show()
    }

    private val callPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val pending = pendingAction
        if (granted && pending is PendingAction.Call) {
            placeCall(pending)
        } else {
            appendBubble("Phone permission is needed to place a call — you can still dial manually.", isUser = false)
        }
        pendingAction = null
    }

    private val smsPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val pending = pendingAction
        if (granted && pending is PendingAction.SendSms) {
            sendSms(pending)
        } else {
            appendBubble("SMS permission is needed to send that text.", isUser = false)
        }
        pendingAction = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAiTutorBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val keyStore = GuardianApplication.from(this).secureKeyStore
        memoryStore = AiMemoryStore(this, keyStore)
        voiceController = VoiceController(this)

        if (keyStore.openAiApiKey.isNullOrBlank()) {
            binding.tutorSubtitle.text = "Add your OpenAI key in Settings to start chatting with your tutor."
            binding.sendButton.isEnabled = false
        }

        JarvisVoiceState.addListener(orbStateListener)

        binding.sendButton.setOnClickListener { onSendClicked(binding.messageInput.text?.toString()) }
        binding.micButton.setOnClickListener { onMicClicked() }
        binding.voiceReplyToggle.isChecked = keyStore.voiceReplyEnabled
        binding.voiceReplyToggle.setOnCheckedChangeListener { _, checked -> keyStore.voiceReplyEnabled = checked }

        intent.getStringExtra(Constants.EXTRA_TASK_SUMMARY)?.let { taskSummary ->
            val greeting = "Time's up on that — let's get back to $taskSummary. " +
                "Want me to open anything, or have a question about it?"
            appendBubble(greeting, isUser = false, speakNow = false)
            messages.add(ChatMessage("assistant", greeting))
            if (keyStore.voiceReplyEnabled) voiceController.speak(greeting)
        }

        voiceConversationMode = intent.getBooleanExtra(Constants.EXTRA_AUTO_LISTEN, false)
        if (voiceConversationMode) {
            // The manual toggle is moot here — a hands-free conversation always
            // speaks its replies, regardless of that per-typed-chat setting.
            binding.voiceReplyToggle.visibility = android.view.View.GONE
            binding.endVoiceChatButton.visibility = android.view.View.VISIBLE
            binding.endVoiceChatButton.setOnClickListener {
                endConversation("Okay, I'll stop listening. Tap me again whenever you need me.")
            }
            if (apiKeyMissing(keyStore)) {
                appendBubble(
                    "Add an AI key in Settings first (OpenAI or a custom provider), and I can start chatting.",
                    isUser = false
                )
                conversationActive = false
            } else {
                onMicClicked() // reuses the existing permission-check → startListening() flow
            }
        }

        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) { memoryStore.syncFromDrive() }
            messages.addAll(loaded)
            renderAll()

            latestReportJson = withContext(Dispatchers.IO) {
                runCatching { memoryStore.fetchLatestWeeklyReport() }.getOrNull()
            }

            if (keyStore.calendarEnabled && keyStore.isDriveSignedIn()) {
                todaysEventsSummary = withContext(Dispatchers.IO) {
                    runCatching {
                        val token = com.personalguardian.accountability.drive.DriveAuthManager(this@AiTutorActivity)
                            .getCalendarAccessToken() ?: return@runCatching null
                        val events = com.personalguardian.accountability.calendar.CalendarClient(token).listTodayEvents()
                        if (events.isEmpty()) "No events on your calendar today." else
                            events.joinToString("; ") { it.title }
                    }.getOrNull()
                }
            }
        }
    }

    private fun onMicClicked() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            startListening()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private var consecutiveListenErrors = 0

    private fun startListening() {
        if (voiceConversationMode && !conversationActive) return
        binding.micButton.text = "🎙 Listening…"
        JarvisVoiceState.update(JarvisVoiceState.State.LISTENING)
        voiceController.startListening(
            onResult = { text ->
                consecutiveListenErrors = 0
                binding.micButton.text = "🎤"
                binding.messageInput.setText(text)
                onSendClicked(text)
            },
            onError = { message ->
                binding.micButton.text = "🎤"
                if (voiceConversationMode && conversationActive) {
                    consecutiveListenErrors++
                    if (consecutiveListenErrors < 4) {
                        // Don't let one misheard/silent attempt silently end the
                        // whole conversation — try again shortly. The short delay
                        // (rather than an immediate retry) keeps this from
                        // spinning tightly if the mic is erroring instantly.
                        JarvisVoiceState.update(JarvisVoiceState.State.LISTENING)
                        binding.root.postDelayed({ startListening() }, 500)
                    } else {
                        // Several misses in a row — likely nobody's actually
                        // talking to it right now. Go quiet instead of listening
                        // forever; tapping the mic or the floater starts it again.
                        consecutiveListenErrors = 0
                        endConversation("I'll stop listening for now — tap me again whenever you need me.")
                    }
                } else {
                    JarvisVoiceState.update(JarvisVoiceState.State.IDLE)
                    Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
                }
            }
        )
    }

    private fun apiKeyMissing(keyStore: com.personalguardian.accountability.security.SecureKeyStore): Boolean =
        keyStore.openAiApiKey.isNullOrBlank()

    private val stopPhrases = listOf(
        "stop", "stop listening", "that's all", "thats all", "goodbye", "bye", "go to sleep", "quiet", "never mind that"
    )

    private fun isStopPhrase(lower: String): Boolean = stopPhrases.any { lower == it || lower == "$it." }

    /** Ends the hands-free loop (but not the screen itself) — says one last
     * thing, then goes idle and leaves the mic off until you tap it or the
     * floater again. */
    private fun endConversation(farewell: String) {
        conversationActive = false
        voiceController.stopListening()
        appendBubble(farewell, isUser = false, speakNow = false)
        JarvisVoiceState.update(JarvisVoiceState.State.SPEAKING)
        voiceController.speak(farewell) { JarvisVoiceState.update(JarvisVoiceState.State.IDLE) }
    }

    private fun onSendClicked(rawText: String?) {
        val text = rawText?.trim()
        if (text.isNullOrEmpty() || sending) return
        val keyStore = GuardianApplication.from(this).secureKeyStore
        val apiKey = keyStore.openAiApiKey
        if (apiKey.isNullOrBlank()) return

        binding.messageInput.setText("")
        messages.add(ChatMessage("user", text))
        appendBubble(text, isUser = true)

        val lower = text.lowercase()

        if (voiceConversationMode && conversationActive && pendingAction == null && isStopPhrase(lower)) {
            endConversation("Okay, I'll stop listening. Tap me again whenever you need me.")
            return
        }

        // A pending confirmation (open app / call / message / web lookup)
        // always takes priority over anything else you type/say next — "with
        // my permission" means a clear yes/no each time, never Guardian
        // guessing from an unrelated follow-up message.
        val pending = pendingAction
        if (pending != null) {
            val confirms = listOf("yes", "yeah", "yep", "sure", "confirm", "ok", "okay").any { lower.contains(it) }
            val declines = listOf("no", "nope", "cancel", "never mind", "nevermind").any { lower.contains(it) }
            when {
                confirms -> { executePendingAction(pending); return }
                declines -> { pendingAction = null; appendBubble("Okay, cancelled.", isUser = false); return }
                else -> {
                    // Unclear — don't guess silently; re-ask rather than
                    // silently falling through to some other interpretation.
                    appendBubble("Just to confirm — ${describe(pending)}? (yes/no)", isUser = false)
                    return
                }
            }
        }

        when {
            isGoodMorningRequest(lower) -> routeToGoodMorning()
            lower.contains("chatgpt") -> routeToChatGpt(text, apiKey)
            isLectureRequest(lower) -> routeToLecture(text, keyStore.youtubeApiKey, apiKey)
            isCallRequest(lower) -> routeToCall(text)
            isMessageRequest(lower) -> routeToMessage(text, lower)
            isWebLookupRequest(lower) -> routeToWebLookup(text, lower)
            isGenericOpenRequest(lower) -> routeToGenericOpen(text)
            else -> routeToTutor(apiKey)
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

    // Deliberately does NOT trigger on "tell X ..." — that phrasing collides
    // with ordinary tutor questions ("tell me about photosynthesis"), so a
    // message command needs one of these less ambiguous verbs instead.
    private fun isMessageRequest(lower: String): Boolean =
        lower.startsWith("message ") || lower.startsWith("text ") || lower.startsWith("whatsapp ") ||
            lower.startsWith("sms ")

    private fun isWebLookupRequest(lower: String): Boolean =
        lower.startsWith("search for ") || lower.startsWith("search ") ||
            lower.startsWith("look up ") || lower.startsWith("google ")

    private fun isGoodMorningRequest(lower: String): Boolean =
        lower.contains("good morning") || lower == "morning"

    /** Readable, present-tense description of a pending action, for the
     * "just to confirm — X? (yes/no)" re-ask when your answer was unclear. */
    private fun describe(action: PendingAction): String = when (action) {
        is PendingAction.OpenApp -> "open ${action.found.label}"
        is PendingAction.Call -> "call ${action.displayName}"
        is PendingAction.SendSms -> "text ${action.displayName}: \u201C${action.text}\u201D"
        is PendingAction.OpenWhatsApp -> "open WhatsApp to ${action.displayName} with that message typed in"
        is PendingAction.OpenUrl -> "search for \u201C${action.label}\u201D"
    }

    /** "open Calendar", "open Clock", "launch Maps" — anything with a
     * home-screen icon. Always confirmed before actually launching (see the
     * pendingAction handling above) — "open any other app WITH MY PERMISSION." */
    private fun routeToGenericOpen(text: String) {
        val appName = text.replace(Regex("(?i)^open |^launch "), "").trim()
        val found = AppLookup.find(this, appName)
        if (found == null) {
            appendBubble("I couldn't find an app called \u201C$appName\u201D on your phone.", isUser = false)
            return
        }
        pendingAction = PendingAction.OpenApp(found)
        appendBubble("Open ${found.label}? (yes/no)", isUser = false)
    }

    /** "call Mom", "call 9876543210" — resolves a contact's name to a number
     * when Contacts permission is granted, otherwise treats the text itself as
     * the number. Either way, always confirms before the call is actually
     * placed (see executePendingAction/placeCall) — this is a real phone call,
     * so there's no auto-dial path at all, only "confirm then dial." */
    private fun routeToCall(text: String) {
        val target = text.replace(Regex("(?i)^call |^phone |^dial "), "").trim()
        if (target.isBlank()) {
            appendBubble("Who should I call?", isUser = false)
            return
        }
        val rawDigits = target.filter { it.isDigit() || it == '+' }
        val looksLikeNumber = rawDigits.length >= 6 &&
            rawDigits.length.toDouble() / target.length.coerceAtLeast(1) > 0.6
        if (looksLikeNumber) {
            pendingAction = PendingAction.Call(target, rawDigits)
            appendBubble("Call $rawDigits? (yes/no)", isUser = false)
            return
        }
        val found = ContactsHelper.findNumber(this, target)
        if (found != null) {
            pendingAction = PendingAction.Call(found.displayName, found.number)
            appendBubble("Call ${found.displayName} (${found.number})? (yes/no)", isUser = false)
        } else if (!ContactsHelper.hasPermission(this)) {
            appendBubble(
                "I don't have Contacts permission, so I can't look up \u201C$target\u201D by name. " +
                    "Tell me the phone number directly and I'll confirm before calling.",
                isUser = false
            )
        } else {
            appendBubble("I couldn't find \u201C$target\u201D in your contacts — try the phone number instead?", isUser = false)
        }
    }

    /** "message Mom: running late", "text Priya: I'm on my way", "whatsapp
     * Rahul: let's meet at 5" — sends a real SMS via Android's own SmsManager
     * once confirmed (no app automation needed, so it's fully reliable), or
     * for the "whatsapp ..." phrasing, opens WhatsApp with the chat and your
     * message already typed into the box via its own wa.me deep link.
     *
     * Guardian deliberately stops there for WhatsApp and never taps its Send
     * button itself: WhatsApp is one of the apps Guardian permanently never
     * reads the screen content of (see NEVER_CLASSIFY_PACKAGES and the "one
     * hard line" in the README), and driving its UI by searching for a "send"
     * control would mean interacting with that exact screen. Prefilling the
     * message via the official deep link needs no such interaction — the last
     * tap to actually send is yours. */
    private fun routeToMessage(text: String, lower: String) {
        val viaWhatsApp = lower.startsWith("whatsapp ")
        val stripped = text.replace(Regex("(?i)^message |^text |^whatsapp |^sms "), "").trim()

        // Accept "Name: message" or "Name, message" or "Name message" (first word = name).
        val separatorMatch = Regex("^(.+?)\\s*[:,]\\s*(.+)$").find(stripped)
        val (namePart, bodyPart) = if (separatorMatch != null) {
            separatorMatch.groupValues[1] to separatorMatch.groupValues[2]
        } else {
            val firstSpace = stripped.indexOf(' ')
            if (firstSpace < 0) {
                appendBubble("Who should I message, and what should it say?", isUser = false)
                return
            }
            stripped.substring(0, firstSpace) to stripped.substring(firstSpace + 1)
        }

        val body = bodyPart.trim()
        if (body.isBlank()) {
            appendBubble("What should the message to $namePart say?", isUser = false)
            return
        }

        val found = ContactsHelper.findNumber(this, namePart)
        if (found == null) {
            if (!ContactsHelper.hasPermission(this)) {
                appendBubble(
                    "I don't have Contacts permission, so I can't look up \u201C$namePart\u201D by name. " +
                        "Give me the phone number directly and I'll confirm before sending.",
                    isUser = false
                )
            } else {
                appendBubble("I couldn't find \u201C$namePart\u201D in your contacts.", isUser = false)
            }
            return
        }

        if (viaWhatsApp) {
            pendingAction = PendingAction.OpenWhatsApp(found.displayName, found.number, body)
            appendBubble(
                "Open WhatsApp to ${found.displayName} with \u201C$body\u201D typed in — you'll tap send yourself. (yes/no)",
                isUser = false
            )
        } else {
            pendingAction = PendingAction.SendSms(found.displayName, found.number, body)
            appendBubble("Text ${found.displayName}: \u201C$body\u201D? (yes/no)", isUser = false)
        }
    }

    /** "search for the boiling point of ethanol" — opens a Google search in a
     * BRAND-NEW Chrome tab via a plain ACTION_VIEW intent, the same as tapping
     * a link from any other app. Guardian never reads, lists, or switches to
     * any tab you already had open — it has no API for that and doesn't try;
     * this only ever creates a new one. */
    private fun routeToWebLookup(text: String, lower: String) {
        val query = text.replace(Regex("(?i)^search for |^search |^look up |^google "), "").trim()
        if (query.isBlank()) {
            appendBubble("What should I look up?", isUser = false)
            return
        }
        val url = "https://www.google.com/search?q=" + Uri.encode(query)
        pendingAction = PendingAction.OpenUrl(query, url)
        appendBubble("Search for \u201C$query\u201D in a new browser tab? (yes/no)", isUser = false)
    }

    private fun routeToGoodMorning() {
        sending = true
        val thinking = appendBubble("Good morning!", isUser = false, speakNow = false)
        if (voiceConversationMode) JarvisVoiceState.update(JarvisVoiceState.State.THINKING)
        lifecycleScope.launch {
            val plan = ScheduleContext.summarizeFullDay(this@AiTutorActivity)
            val greeting = "Good morning! $plan"
            messages.add(ChatMessage("assistant", greeting))
            finalizeAssistantReply(thinking, greeting)
            sending = false
        }
    }

    private fun executePendingAction(action: PendingAction) {
        when (action) {
            is PendingAction.OpenApp -> { openApp(action.found); pendingAction = null }
            is PendingAction.Call -> {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.CALL_PHONE) ==
                    PackageManager.PERMISSION_GRANTED
                ) {
                    placeCall(action)
                    pendingAction = null
                } else {
                    // Keep pendingAction set — callPermissionLauncher's callback reads it
                    // once the user answers the system permission prompt.
                    callPermissionLauncher.launch(Manifest.permission.CALL_PHONE)
                }
            }
            is PendingAction.SendSms -> {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS) ==
                    PackageManager.PERMISSION_GRANTED
                ) {
                    sendSms(action)
                    pendingAction = null
                } else {
                    smsPermissionLauncher.launch(Manifest.permission.SEND_SMS)
                }
            }
            is PendingAction.OpenWhatsApp -> { openWhatsApp(action); pendingAction = null }
            is PendingAction.OpenUrl -> { openUrlInNewTab(action); pendingAction = null }
        }
    }

    private fun openApp(found: AppLookup.Found) {
        val launchIntent = packageManager.getLaunchIntentForPackage(found.packageName)
        if (launchIntent != null) {
            appendBubble("Opening ${found.label}…", isUser = false)
            startActivity(launchIntent)
        } else {
            appendBubble("Couldn't launch ${found.label} — it may not have a regular app screen.", isUser = false)
        }
    }

    private fun placeCall(action: PendingAction.Call) {
        try {
            val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:${action.number}"))
            startActivity(intent)
            appendBubble("Calling ${action.displayName}…", isUser = false)
        } catch (t: Throwable) {
            appendBubble("Couldn't place that call — you can dial ${action.number} manually.", isUser = false)
        }
    }

    private fun sendSms(action: PendingAction.SendSms) {
        try {
            @Suppress("DEPRECATION")
            val smsManager = SmsManager.getDefault()
            smsManager.sendTextMessage(action.number, null, action.text, null, null)
            appendBubble("Sent to ${action.displayName}.", isUser = false)
        } catch (t: Throwable) {
            appendBubble("Couldn't send that text — your carrier or SIM setup may be blocking it.", isUser = false)
        }
    }

    private fun openWhatsApp(action: PendingAction.OpenWhatsApp) {
        val digitsOnly = action.number.filter { it.isDigit() || it == '+' }
        val url = "https://wa.me/$digitsOnly?text=" + Uri.encode(action.text)
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            appendBubble("Opened WhatsApp with your message to ${action.displayName} — tap send there to finish.", isUser = false)
        } catch (t: Throwable) {
            appendBubble("Couldn't open WhatsApp — is it installed?", isUser = false)
        }
    }

    private fun openUrlInNewTab(action: PendingAction.OpenUrl) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(action.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(intent)
            appendBubble("Opened a new tab for \u201C${action.label}\u201D.", isUser = false)
        } catch (t: Throwable) {
            appendBubble("Couldn't open a browser for that search.", isUser = false)
        }
    }

    private fun routeToChatGpt(text: String, apiKey: String) {
        val cleaned = text.replace(Regex("(?i)ask chatgpt|chatgpt"), "").trim().ifBlank { text }
        val bubble = appendBubble("Opening ChatGPT with your question…", isUser = false, speakNow = false)

        GuardianAccessibilityService.pendingChatGptPrompt = cleaned
        val launchIntent = packageManager.getLaunchIntentForPackage(Constants.CHATGPT_PACKAGE)
        val finalText = if (launchIntent != null) {
            startActivity(launchIntent)
            bubble.text.toString()
        } else {
            GuardianAccessibilityService.pendingChatGptPrompt = null
            "The ChatGPT app doesn't seem to be installed — I've kept your question here instead. " +
                "Want me to answer it myself?"
        }
        messages.add(ChatMessage("assistant", finalText))
        finalizeAssistantReply(bubble, finalText)
    }

    private fun routeToLecture(query: String, youtubeApiKey: String?, openAiKey: String) {
        if (youtubeApiKey.isNullOrBlank()) {
            appendBubble(
                "Add a YouTube API key in Settings so I can search for lectures " +
                    "(it's free from Google Cloud Console — see the README).",
                isUser = false
            )
            return
        }

        sending = true
        val thinking = appendBubble("Searching for an English-language lecture…", isUser = false, speakNow = false)
        if (voiceConversationMode) JarvisVoiceState.update(JarvisVoiceState.State.THINKING)

        lifecycleScope.launch {
            val pick = withContext(Dispatchers.IO) {
                runCatching {
                    val keyStore = GuardianApplication.from(this@AiTutorActivity).secureKeyStore
                    val candidates = YouTubeSearchClient(youtubeApiKey).searchEnglishBiased(query)
                    VideoRanker(openAiKey, keyStore.aiBaseUrl, keyStore.aiModel).pickBest(query, candidates)
                }.getOrNull()
            }

            if (pick == null) {
                finalizeAssistantReply(thinking, "Couldn't find a confident English-language match for that — try rephrasing?")
            } else {
                val confidenceNote = if (pick.languageConfident) "" else
                    " (heads up — I can't be fully certain this is English until you watch it; " +
                        "YouTube's language metadata was inconclusive)"
                val summary = "Opening \u201C${pick.candidate.title}\u201D — ${pick.reasoning}$confidenceNote"
                messages.add(ChatMessage("assistant", summary))
                finalizeAssistantReply(thinking, summary)
                withContext(Dispatchers.IO) { LectureLauncher.openVideo(this@AiTutorActivity, pick.candidate) }
            }
            sending = false
        }
    }

    private fun routeToTutor(apiKey: String) {
        sending = true
        binding.sendButton.isEnabled = false
        val thinkingView = appendBubble("Thinking…", isUser = false, speakNow = false)
        if (voiceConversationMode) JarvisVoiceState.update(JarvisVoiceState.State.THINKING)
        val keyStore = GuardianApplication.from(this).secureKeyStore

        lifecycleScope.launch {
            val systemPrompt = buildSystemPrompt()
            val reply = withContext(Dispatchers.IO) {
                runCatching {
                    AiChatClient().send(
                        apiKey, systemPrompt, messages.takeLast(20),
                        baseUrl = keyStore.aiBaseUrl, model = keyStore.aiModel
                    )
                }.getOrElse { "Sorry — I couldn't reach the AI service just now. Please try again in a moment." }
            }

            messages.add(ChatMessage("assistant", reply))
            finalizeAssistantReply(thinkingView, reply)

            withContext(Dispatchers.IO) { memoryStore.save(messages) }

            sending = false
            binding.sendButton.isEnabled = true
        }
    }

    private fun buildSystemPrompt(): String = buildString {
        append(
            "You are Guardian's in-app AI tutor. Answer the user's study questions at " +
                "whatever level they ask — from basic explanations to advanced detail. Be clear, " +
                "patient, and concrete; use short examples where helpful. "
        )
        if (latestReportJson != null) {
            append(
                "When the user asks you to assess their performance, progress, or habits, use " +
                    "this JSON summary of their most recent weekly usage report as ground truth " +
                    "(minutes are useful vs. wasted time on monitored apps; do not invent numbers " +
                    "beyond what's here): $latestReportJson"
            )
        } else {
            append(
                "No usage report is available yet (Drive isn't connected, or no report has " +
                    "been generated), so if asked to assess performance, say so plainly rather " +
                    "than guessing."
            )
        }
        if (todaysEventsSummary != null) {
            append(" Today's calendar: $todaysEventsSummary")
        }
    }

    private fun renderAll() {
        binding.messagesContainer.removeAllViews()
        for (m in messages) {
            appendBubble(m.content, isUser = m.role == "user")
        }
    }

    /** [speakNow] is false only for a placeholder bubble ("Thinking…", "Good
     * morning!", "Searching for a lecture…") that a route function immediately
     * overwrites with the real reply via [finalizeAssistantReply] — speaking
     * the placeholder too would mean two utterances for one answer. Every
     * other assistant bubble (including confirmation prompts like "Call Mom?
     * yes/no") is final as soon as it's shown, so it defaults to true. */
    private fun appendBubble(text: String, isUser: Boolean, speakNow: Boolean = true): TextView {
        val bubble = TextView(this).apply {
            this.text = text
            setTextColor(resources.getColor(R.color.dash_text_primary, theme))
            setPadding(28, 20, 28, 20)
            setBackgroundResource(if (isUser) R.drawable.bg_bubble_user else R.drawable.bg_bubble_assistant)
            textSize = 14f
        }
        val params = android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = 10
            gravity = if (isUser) Gravity.END else Gravity.START
            marginStart = if (isUser) 60 else 0
            marginEnd = if (isUser) 0 else 60
        }
        binding.messagesContainer.addView(bubble, params)
        binding.chatScroll.post { binding.chatScroll.fullScroll(android.view.View.FOCUS_DOWN) }
        if (!isUser && speakNow) speakIfNeeded(text)
        return bubble
    }

    /** Replaces a placeholder bubble's text with the real reply, then speaks
     * it — the one path every async route (tutor answer, good-morning
     * briefing, lecture search result, ChatGPT handoff) funnels its final
     * text through, so voice coverage and the hands-free loop stay in one
     * place instead of being wired into each route separately. */
    private fun finalizeAssistantReply(bubble: TextView, text: String) {
        bubble.text = text
        speakIfNeeded(text)
    }

    /** In a hands-free conversation, every assistant line is spoken and, once
     * it finishes, listening resumes automatically — the actual "listen,
     * reply, speak, listen again" loop. Outside that mode, this falls back to
     * the existing per-chat "speak replies aloud" toggle, unchanged. */
    private fun speakIfNeeded(text: String) {
        val keyStore = GuardianApplication.from(this).secureKeyStore
        if (voiceConversationMode && conversationActive) {
            voiceController.stopListening()
            JarvisVoiceState.update(JarvisVoiceState.State.SPEAKING)
            voiceController.speak(text) {
                if (conversationActive) startListening() else JarvisVoiceState.update(JarvisVoiceState.State.IDLE)
            }
        } else if (keyStore.voiceReplyEnabled) {
            voiceController.speak(text)
        }
    }

    override fun onStop() {
        // A truly backgrounded screen (home button, switching apps) shouldn't
        // keep a hands-free loop running unattended — a transient system
        // dialog (e.g. the mic permission prompt) triggers onPause, not
        // onStop, so that case is unaffected.
        if (voiceConversationMode) {
            conversationActive = false
            voiceController.stopListening()
            JarvisVoiceState.update(JarvisVoiceState.State.IDLE)
        }
        super.onStop()
    }

    /** Recolors/repulses the HUD orb to match the live conversation state.
     * Purely cosmetic — never gates any actual behavior, so a drawing glitch
     * here can't break the voice loop itself. */
    private fun updateOrbState(state: JarvisVoiceState.State) {
        val colorRes = when (state) {
            JarvisVoiceState.State.IDLE -> R.color.dash_text_secondary
            JarvisVoiceState.State.LISTENING -> R.color.dash_neon_cyan
            JarvisVoiceState.State.THINKING -> R.color.dash_neon_green
            JarvisVoiceState.State.SPEAKING -> R.color.dash_neon_magenta
        }
        val label = when (state) {
            JarvisVoiceState.State.IDLE -> "IDLE"
            JarvisVoiceState.State.LISTENING -> "LISTENING…"
            JarvisVoiceState.State.THINKING -> "THINKING…"
            JarvisVoiceState.State.SPEAKING -> "SPEAKING…"
        }
        val color = resources.getColor(colorRes, theme)
        binding.jarvisStatusLabel.text = label
        binding.jarvisStatusLabel.setTextColor(color)
        binding.jarvisOrbGlow.background?.mutate()?.setTint(color)

        orbPulseAnimator?.cancel()
        if (state == JarvisVoiceState.State.IDLE) {
            binding.jarvisOrbGlow.scaleX = 1f
            binding.jarvisOrbGlow.scaleY = 1f
        } else {
            val scaleX = android.animation.PropertyValuesHolder.ofFloat(android.view.View.SCALE_X, 1f, 1.25f, 1f)
            val scaleY = android.animation.PropertyValuesHolder.ofFloat(android.view.View.SCALE_Y, 1f, 1.25f, 1f)
            orbPulseAnimator = android.animation.ObjectAnimator.ofPropertyValuesHolder(binding.jarvisOrbGlow, scaleX, scaleY).apply {
                duration = if (state == JarvisVoiceState.State.LISTENING) 900L else 1400L
                repeatCount = android.animation.ValueAnimator.INFINITE
                start()
            }
        }
    }

    override fun onDestroy() {
        orbPulseAnimator?.cancel()
        JarvisVoiceState.removeListener(orbStateListener)
        if (voiceConversationMode) JarvisVoiceState.update(JarvisVoiceState.State.IDLE)
        voiceController.release()
        super.onDestroy()
    }
}
