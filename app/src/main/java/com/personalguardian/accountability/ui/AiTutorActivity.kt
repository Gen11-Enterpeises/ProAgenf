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

        binding.sendButton.setOnClickListener { onSendClicked(binding.messageInput.text?.toString()) }
        binding.micButton.setOnClickListener { onMicClicked() }
        binding.voiceReplyToggle.isChecked = keyStore.voiceReplyEnabled
        binding.voiceReplyToggle.setOnCheckedChangeListener { _, checked -> keyStore.voiceReplyEnabled = checked }

        intent.getStringExtra(Constants.EXTRA_TASK_SUMMARY)?.let { taskSummary ->
            val greeting = "Time's up on that — let's get back to $taskSummary. " +
                "Want me to open anything, or have a question about it?"
            appendBubble(greeting, isUser = false)
            messages.add(ChatMessage("assistant", greeting))
            if (keyStore.voiceReplyEnabled) voiceController.speak(greeting)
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

    private fun startListening() {
        binding.micButton.text = "🎙 Listening…"
        voiceController.startListening(
            onResult = { text ->
                binding.micButton.text = "🎤"
                binding.messageInput.setText(text)
                onSendClicked(text)
            },
            onError = { message ->
                binding.micButton.text = "🎤"
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            }
        )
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
        val thinking = appendBubble("Good morning!", isUser = false)
        lifecycleScope.launch {
            val keyStore = GuardianApplication.from(this@AiTutorActivity).secureKeyStore
            val plan = ScheduleContext.summarizeFullDay(this@AiTutorActivity)
            val greeting = "Good morning! $plan"
            thinking.text = greeting
            messages.add(ChatMessage("assistant", greeting))
            if (keyStore.voiceReplyEnabled) voiceController.speak(greeting)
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
        val bubble = appendBubble("Opening ChatGPT with your question…", isUser = false)
        messages.add(ChatMessage("assistant", bubble.text.toString()))

        GuardianAccessibilityService.pendingChatGptPrompt = cleaned
        val launchIntent = packageManager.getLaunchIntentForPackage(Constants.CHATGPT_PACKAGE)
        if (launchIntent != null) {
            startActivity(launchIntent)
        } else {
            GuardianAccessibilityService.pendingChatGptPrompt = null
            bubble.text = "The ChatGPT app doesn't seem to be installed — I've kept your question here instead. " +
                "Want me to answer it myself?"
        }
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
        val thinking = appendBubble("Searching for an English-language lecture…", isUser = false)

        lifecycleScope.launch {
            val pick = withContext(Dispatchers.IO) {
                runCatching {
                    val keyStore = GuardianApplication.from(this@AiTutorActivity).secureKeyStore
                    val candidates = YouTubeSearchClient(youtubeApiKey).searchEnglishBiased(query)
                    VideoRanker(openAiKey, keyStore.aiBaseUrl, keyStore.aiModel).pickBest(query, candidates)
                }.getOrNull()
            }

            if (pick == null) {
                thinking.text = "Couldn't find a confident English-language match for that — try rephrasing?"
            } else {
                val confidenceNote = if (pick.languageConfident) "" else
                    " (heads up — I can't be fully certain this is English until you watch it; " +
                        "YouTube's language metadata was inconclusive)"
                thinking.text = "Opening \u201C${pick.candidate.title}\u201D — ${pick.reasoning}$confidenceNote"
                messages.add(ChatMessage("assistant", thinking.text.toString()))
                withContext(Dispatchers.IO) { LectureLauncher.openVideo(this@AiTutorActivity, pick.candidate) }
            }
            sending = false
        }
    }

    private fun routeToTutor(apiKey: String) {
        sending = true
        binding.sendButton.isEnabled = false
        val thinkingView = appendBubble("Thinking…", isUser = false)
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

            thinkingView.text = reply
            messages.add(ChatMessage("assistant", reply))
            if (GuardianApplication.from(this@AiTutorActivity).secureKeyStore.voiceReplyEnabled) {
                voiceController.speak(reply)
            }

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

    private fun appendBubble(text: String, isUser: Boolean): TextView {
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
        return bubble
    }

    override fun onDestroy() {
        voiceController.release()
        super.onDestroy()
    }
}
