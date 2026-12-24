package com.personalguardian.accountability.service

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import com.personalguardian.accountability.GuardianApplication
import com.personalguardian.accountability.automation.ChatGptAutomator
import com.personalguardian.accountability.content.ContentCategory
import com.personalguardian.accountability.content.ContentClassifier
import com.personalguardian.accountability.ui.PermissionGateActivity
import com.personalguardian.accountability.ui.ScrollNudgeActivity
import com.personalguardian.accountability.util.Constants
import com.personalguardian.accountability.util.StudyBlock
import com.personalguardian.accountability.voice.JarvisHeadlessAssistant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Three jobs, all kept as cheap as possible and all limited to apps you
 * explicitly opted into:
 *
 * 1. Notice *which package* just came to the foreground (TYPE_WINDOW_STATE_CHANGED)
 *    and gate it if it's monitored with no live session.
 * 2. For apps opted into "content classification" (see MonitoredApp.classifyContent
 *    — now on by default for any app you monitor, EXCEPT messaging/browser apps,
 *    which can never be turned on; see Constants.NEVER_CLASSIFY_PACKAGES) AND only
 *    while a session is active, read short on-screen TEXT (a probable title —
 *    never a screenshot, never a full node dump) to split elapsed time into
 *    useful vs. wasted, and nudge once per new piece of likely-wasted content if
 *    you were just actively scrolling.
 * 3. When you've asked Guardian to "ask ChatGPT" something, best-effort fill the
 *    prompt into the ChatGPT app once it's in the foreground (see
 *    ChatGptAutomator — explicitly fragile, with a clipboard fallback).
 *
 * Every other app, and every app without an active session, is left completely
 * untouched.
 */
class GuardianAccessibilityService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val classifier = ContentClassifier()
    private val chatGptAutomator = ChatGptAutomator()

    private var lastHandledPackage: String? = null
    private var lastHandledAt: Long = 0
    private var lastExternalPackage: String? = null
    private var lastLockoutSpokenPackage: String? = null
    private var lastLockoutSpokenAt: Long = 0

    private data class Tracker(
        var currentCategory: ContentCategory = ContentCategory.UNKNOWN,
        var lastTitle: String? = null,
        var windowStartMillis: Long = System.currentTimeMillis(),
        var lastNudgedTitle: String? = null,
        var lastNudgedAt: Long = 0
    )

    private val trackers = mutableMapOf<String, Tracker>()
    private val lastScrollAt = mutableMapOf<String, Long>()
    private var lastContentSampleAt: Long = 0

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val packageName = event?.packageName?.toString() ?: return

        // Seed from whatever event arrives first after the service (re)connects,
        // not only TYPE_WINDOW_STATE_CHANGED: if you were already sitting in an
        // app when you flipped Accessibility on, Android doesn't always replay a
        // window-state event for a window that didn't just change, so
        // lastExternalPackage could otherwise stay null — "off" as far as
        // "Explain this screen" could tell — even though Accessibility is
        // genuinely on. Any event at all tells us who's really in front.
        if (lastExternalPackage == null &&
            packageName != applicationContext.packageName &&
            packageName != "com.android.systemui"
        ) {
            lastExternalPackage = packageName
        }

        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> handleWindowStateChanged(packageName)
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                if (!enforceStudyBlockOnOpenApp(packageName)) handleContentChanged(packageName)
            }
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                if (!enforceStudyBlockOnOpenApp(packageName)) handleScroll(packageName)
            }
            else -> return
        }
    }

    private var lastStudyCheckAt: Long = 0

    /** Catches an app that was already open when study time began. */
    private fun enforceStudyBlockOnOpenApp(packageName: String): Boolean {
        if (packageName != lastExternalPackage) return false
        val now = System.currentTimeMillis()
        if (now - lastStudyCheckAt < 2_000) return false
        lastStudyCheckAt = now
        return enforceStudyBlock(packageName, GuardianApplication.from(applicationContext))
    }

    private fun enforceStudyBlock(packageName: String, app: GuardianApplication): Boolean {
        if (!StudyBlock.blocks(app.secureKeyStore, packageName)) return false
        performGlobalAction(GLOBAL_ACTION_HOME)
        val now = System.currentTimeMillis()
        if (packageName != lastLockoutSpokenPackage || now - lastLockoutSpokenAt >= 15_000) {
            lastLockoutSpokenPackage = packageName
            lastLockoutSpokenAt = now
            if (!app.secureKeyStore.voiceReplyEnabled) return true
            val assistant = JarvisHeadlessAssistant.instanceOrNull()
            if (assistant != null) {
                assistant.challengeBlockedApp(appLabel(packageName))
            } else {
                val until = StudyBlock.format(app.secureKeyStore.studyBlockEnd)
                app.voiceController.speak("It's study time. That stays closed until $until.")
            }
        }
        return true
    }

    /** Human-readable app name for the spoken challenge/reminder ("Instagram"
     * rather than "com.instagram.android"); falls back to the raw package
     * name if the app can't be looked up for some reason. */
    private fun appLabel(packageName: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
    } catch (e: Exception) {
        packageName
    }

    private fun handleWindowStateChanged(packageName: String) {
        // Debounce: some launchers/apps fire several window-state events for the
        // same package in quick succession.
        val now = System.currentTimeMillis()
        if (packageName != lastHandledPackage) {
            // Foreground app changed — close out any open content-tracking window
            // for whichever package just left the foreground.
            lastHandledPackage?.let { previous -> flushTracker(previous, now) }
        }
        if (packageName == lastHandledPackage && now - lastHandledAt < 800) return
        lastHandledPackage = packageName
        lastHandledAt = now
        if (packageName != applicationContext.packageName && packageName != "com.android.systemui") {
            lastExternalPackage = packageName
        }

        if (packageName == Constants.CHATGPT_PACKAGE && pendingChatGptPrompt != null) {
            attemptChatGptAutomation()
            return
        }

        scope.launch {
            try {
                val app = GuardianApplication.from(applicationContext)

                // A voice-requested lockout ("block Instagram for an hour") is a
                // harder line than ordinary monitoring: it fires even if monitoring
                // itself is paused, and skips the gate entirely rather than letting
                // a check-in override it — that's the whole point of asking for one.
                // ALWAYS_ALLOWED_PACKAGES (GPay included) can never carry a lockout
                // row in the first place (see GuardianRepository.lockApp), but this
                // check is skipped for them too, for clarity and one less DB hit.
                if (packageName !in Constants.ALWAYS_ALLOWED_PACKAGES) {
                    val lockRemaining = app.repository.lockoutRemainingMillis(packageName)
                    if (lockRemaining > 0) {
                        performGlobalAction(GLOBAL_ACTION_HOME)
                        maybeSpeakLockoutReminder(packageName, lockRemaining, app)
                        return@launch
                    }
                }

                if (enforceStudyBlock(packageName, app)) return@launch

                if (app.secureKeyStore.monitoringPaused) return@launch // user has frozen Guardian
                if (!app.repository.isMonitored(packageName)) return@launch

                val remaining = app.repository.remainingMillis(packageName)
                if (remaining > 0) return@launch // already in an active session — let it through

                launchGate(packageName)
            } catch (t: Throwable) {
                Log.e(TAG, "Failed handling foreground change for $packageName", t)
            }
        }
    }

    /** Throttled so reopening the same locked app repeatedly in a burst (the
     * launcher briefly showing, then the app, then Guardian kicking you back to
     * the launcher, which itself fires another window-state event…) speaks the
     * reminder once every 15s per package rather than talking over itself. */
    private fun maybeSpeakLockoutReminder(packageName: String, remainingMillis: Long, app: GuardianApplication) {
        val now = System.currentTimeMillis()
        if (packageName == lastLockoutSpokenPackage && now - lastLockoutSpokenAt < 15_000) return
        lastLockoutSpokenPackage = packageName
        lastLockoutSpokenAt = now
        if (!app.secureKeyStore.voiceReplyEnabled) return
        val assistant = JarvisHeadlessAssistant.instanceOrNull()
        if (assistant != null) {
            assistant.challengeBlockedApp(appLabel(packageName))
        } else {
            val minutesLeft = ((remainingMillis + 59_999) / 60_000).toInt().coerceAtLeast(1)
            val unit = if (minutesLeft == 1) "minute" else "minutes"
            app.voiceController.speak("Still blocked — $minutesLeft $unit left.")
        }
    }

    private fun handleScroll(packageName: String) {
        if (packageName != lastHandledPackage) return
        lastScrollAt[packageName] = System.currentTimeMillis()
    }

    private fun handleContentChanged(packageName: String) {
        if (packageName != lastHandledPackage) return // only ever sample the current foreground app

        val now = System.currentTimeMillis()
        if (now - lastContentSampleAt < 3000) return // heavy debounce — a few samples a minute at most
        lastContentSampleAt = now

        scope.launch {
            try {
                val app = GuardianApplication.from(applicationContext)
                if (app.secureKeyStore.monitoringPaused) return@launch
                if (!app.repository.isClassifyEnabled(packageName)) return@launch
                if (app.repository.remainingMillis(packageName) <= 0) return@launch // only during a live session

                val title = extractProbableTitle() ?: return@launch
                val tracker = trackers.getOrPut(packageName) { Tracker(windowStartMillis = now) }
                if (title == tracker.lastTitle) return@launch // nothing new to classify

                // Close out the previous segment under its own category before switching.
                flushSegment(packageName, tracker, now)

                val keyStore = app.secureKeyStore
                var category = classifier.classifyLocally(title)
                if (category == ContentCategory.UNKNOWN && keyStore.aiEnabled && !keyStore.openAiApiKey.isNullOrBlank()) {
                    val appLabel = try {
                        packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
                    } catch (e: Exception) {
                        packageName
                    }
                    category = runCatching {
                        classifier.classifyWithAi(keyStore.openAiApiKey!!, title, appLabel, keyStore.aiBaseUrl, keyStore.aiModel)
                    }.getOrDefault(ContentCategory.UNKNOWN)
                }

                tracker.lastTitle = title
                tracker.currentCategory = category
                tracker.windowStartMillis = now

                maybeNudge(packageName, tracker, title, category, now)
            } catch (t: Throwable) {
                Log.e(TAG, "Content classification failed for $packageName", t)
            }
        }
    }

    /**
     * Asks "do you need to see this right now?" at most once per distinct piece
     * of content, and only when (a) it was just classified WASTE and (b) the
     * user was actively scrolling in the last few seconds beforehand — i.e. a
     * feed being flicked through, not a video being calmly watched.
     */
    private fun maybeNudge(
        packageName: String,
        tracker: Tracker,
        title: String,
        category: ContentCategory,
        now: Long
    ) {
        if (category != ContentCategory.WASTE) return
        if (tracker.lastNudgedTitle == title) return
        if (now - tracker.lastNudgedAt < 60_000) return // don't nag more than once a minute
        val wasScrolling = now - (lastScrollAt[packageName] ?: 0) < 5000
        if (!wasScrolling) return

        tracker.lastNudgedTitle = title
        tracker.lastNudgedAt = now

        val intent = Intent(this, ScrollNudgeActivity::class.java).apply {
            putExtra(Constants.EXTRA_PACKAGE_NAME, packageName)
            putExtra(Constants.EXTRA_TITLE, title)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        startActivity(intent)
    }

    /** Persists the time elapsed in the tracker's *current* segment, then resets its clock. */
    private suspend fun flushSegment(packageName: String, tracker: Tracker, now: Long) {
        val elapsedSeconds = ((now - tracker.windowStartMillis) / 1000).coerceIn(0, 180)
        val minutes = (elapsedSeconds / 60).toInt()
        if (minutes > 0) {
            GuardianApplication.from(applicationContext).repository
                .addClassifiedUsage(packageName, tracker.currentCategory, minutes)
        }
    }

    private fun flushTracker(packageName: String, now: Long) {
        val tracker = trackers.remove(packageName) ?: return
        scope.launch {
            try {
                flushSegment(packageName, tracker, now)
            } catch (t: Throwable) {
                Log.e(TAG, "Failed flushing tracker for $packageName", t)
            }
        }
    }

    /**
     * Best-effort heuristic: the longest reasonably-sized text node on screen is
     * usually the video/content title. Bounded traversal (at most a few hundred
     * nodes) so this stays cheap even on a complex UI.
     */
    private fun extractProbableTitle(): String? {
        val root = rootInActiveWindow ?: return null
        var best: String? = null
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 400) {
            val node = queue.removeFirst()
            visited++
            val text = node.text?.toString()?.trim()
            if (!text.isNullOrEmpty() && text.length in 12..140 && text.any { it.isLetter() }) {
                if (best == null || text.length > best!!.length) best = text
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
            @Suppress("DEPRECATION")
            if (node !== root) node.recycle()
        }
        @Suppress("DEPRECATION")
        root.recycle()
        return best
    }

    private fun launchGate(packageName: String) {
        val intent = Intent(this, PermissionGateActivity::class.java).apply {
            putExtra(Constants.EXTRA_PACKAGE_NAME, packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        startActivity(intent)
    }

    /**
     * Best-effort: polls the ChatGPT app's window for up to ~6 seconds looking
     * for a text field and a send control, fills the pending prompt in, and taps
     * send. If it can't find either in time, falls back to putting the prompt on
     * the clipboard and telling the user to paste it — it never leaves them with
     * nothing. See ChatGptAutomator's own doc comment for why this is inherently
     * fragile.
     */
    private fun attemptChatGptAutomation() {
        val prompt = pendingChatGptPrompt ?: return
        pendingChatGptPrompt = null

        scope.launch {
            var succeeded = false
            try {
                var attempts = 0
                while (attempts < 12 && !succeeded) { // ~6 seconds total, 500ms apart
                    attempts++
                    val root = rootInActiveWindow
                    if (root != null) {
                        val filled = chatGptAutomator.fillPrompt(root, prompt)
                        @Suppress("DEPRECATION") root.recycle()
                        if (filled) {
                            delay(400) // let the UI settle before looking for send
                            val freshRoot = rootInActiveWindow
                            if (freshRoot != null) {
                                val sent = chatGptAutomator.tapSend(freshRoot)
                                @Suppress("DEPRECATION") freshRoot.recycle()
                                if (sent) {
                                    succeeded = true
                                    break
                                }
                            }
                        }
                    }
                    delay(500)
                }
            } catch (t: Throwable) {
                Log.e(TAG, "ChatGPT automation attempt failed", t)
            }

            if (!succeeded) {
                fallbackToClipboard(prompt)
            }
        }
    }

    private fun fallbackToClipboard(prompt: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("Guardian prompt", prompt))
        android.os.Handler(mainLooper).post {
            Toast.makeText(
                this,
                "Couldn't auto-fill ChatGPT this time — your question is copied, just paste it in.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onInterrupt() {
        trackers.clear()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = java.lang.ref.WeakReference(this)
        // Also seed lastExternalPackage right away from whatever's already on
        // screen, rather than waiting for the next app switch — belt-and-braces
        // with the onAccessibilityEvent seed above, for the same reason.
        val seedRoot = rootInActiveWindow
        val seedPackage = seedRoot?.packageName?.toString()
        @Suppress("DEPRECATION") seedRoot?.recycle()
        if (seedPackage != null && seedPackage != applicationContext.packageName && seedPackage != "com.android.systemui") {
            lastExternalPackage = seedPackage
        }
        // Make sure the foreground service (and thus accurate session timers) is
        // running whenever the accessibility service is alive.
        GuardianForegroundService.start(applicationContext)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instanceRef = null
        return super.onUnbind(intent)
    }

    companion object {
        private const val TAG = "GuardianA11yService"

        /**
         * Set just before launching the ChatGPT app (see AiTutorActivity's "Ask
         * ChatGPT instead" action). The service picks this up the moment ChatGPT
         * becomes the foreground app and clears it immediately after, whether or
         * not the automation itself succeeds.
         */
        @Volatile
        var pendingChatGptPrompt: String? = null

        @Volatile
        private var instanceRef: java.lang.ref.WeakReference<GuardianAccessibilityService>? = null

        /** The package currently in the foreground, per the last window-state
         * event this service saw — null if the service isn't alive. Used by
         * [JarvisHeadlessAssistant][com.personalguardian.accountability.voice.JarvisHeadlessAssistant]
         * to resolve "block/close/exit this" to a concrete app without needing
         * its own, separate foreground-tracking logic. */
        val currentForegroundPackage: String?
            get() = instanceRef?.get()?.lastExternalPackage

        /** Leaves whatever app is currently in front, right now, no questions
         * asked — the voice "close/exit this app" command. Same mechanism as
         * [redirectToStudy] and the lockout enforcement above (GLOBAL_ACTION_HOME),
         * just without the follow-up redirect to the tutor screen. */
        fun exitCurrentApp() {
            instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_HOME)
        }

        /**
         * Called when a scroll-nudge-granted 5-minute session expires (see
         * SessionExpiryReceiver): leaves whatever app was foreground and opens
         * the AI tutor with today's next task, so the "waste 5 minutes, then
         * get redirected" loop the user asked for actually closes.
         *
         * Routed through the live accessibility service — rather than having
         * the alarm's BroadcastReceiver start activities directly — because an
         * AccessibilityService acting on its own detected events is the same,
         * already-working pattern this file uses for PermissionGateActivity and
         * ScrollNudgeActivity above; a cold background BroadcastReceiver trying
         * to start arbitrary activities is exactly what Android 10+'s
         * background-activity-launch restrictions exist to block, so doing it
         * this way instead of through the receiver materially improves
         * reliability. If the service isn't alive for some reason, this quietly
         * does nothing — SessionExpiryReceiver's own notification is the
         * guaranteed fallback the user can tap instead.
         */
        fun redirectToStudy(taskSummary: String?) {
            val service = instanceRef?.get() ?: return
            service.performGlobalAction(GLOBAL_ACTION_HOME)
            android.os.Handler(service.mainLooper).postDelayed({
                val intent = Intent(service, com.personalguardian.accountability.ui.AiTutorActivity::class.java).apply {
                    putExtra(Constants.EXTRA_TASK_SUMMARY, taskSummary)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                service.startActivity(intent)
            }, 400)
        }
    }
}
