package com.personalguardian.accountability.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.personalguardian.accountability.GuardianApplication
import com.personalguardian.accountability.data.GrantSource
import com.personalguardian.accountability.databinding.ActivityScrollNudgeBinding
import com.personalguardian.accountability.service.AutoCloseScheduler
import com.personalguardian.accountability.util.Constants
import com.personalguardian.accountability.util.ScheduleContext
import com.personalguardian.accountability.voice.VoiceController
import kotlinx.coroutines.launch

/**
 * "Do you need to see this right now?" — shown when Guardian notices you're
 * scrolling through content it just classified as likely-wasted time, in any
 * app you've opted into content classification for (see ContentClassifier).
 *
 * This now always SPEAKS the question (on-device text-to-speech — this is the
 * one place in Guardian that always talks, by explicit request, separate from
 * the "speak replies aloud" toggle elsewhere) and reminds you what you should
 * be doing instead, using today's next calendar event or your study target
 * (see ScheduleContext). It also listens for a spoken yes/no if the
 * microphone permission is already granted — tapping a button always works
 * too, voice or not.
 *
 * Saying/tapping "keep watching" grants a fresh, bounded 5-minute session for
 * this app specifically (on top of whatever time was already used) and
 * schedules an automatic redirect back to the AI tutor — with today's task
 * reminder — the moment it runs out. Saying/tapping "close" leaves right away
 * with nothing granted. Either way, you're never blocked without a way out.
 */
class ScrollNudgeActivity : AppCompatActivity() {

    private lateinit var binding: ActivityScrollNudgeBinding
    private lateinit var voiceController: VoiceController
    private var targetPackage: String = ""
    private var contentTitle: String? = null
    private var decided = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityScrollNudgeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        voiceController = VoiceController(this)

        targetPackage = intent.getStringExtra(Constants.EXTRA_PACKAGE_NAME) ?: run { finish(); return }
        contentTitle = intent.getStringExtra(Constants.EXTRA_TITLE)

        binding.keepWatchingButton.setOnClickListener { onKeepWatching() }
        binding.closeAppButton.setOnClickListener { onCloseApp() }

        lifecycleScope.launch {
            val taskSummary = ScheduleContext.summarize(this@ScrollNudgeActivity)
            val message = buildMessage(taskSummary)
            binding.nudgeBody.text = message
            GuardianApplication.from(this@ScrollNudgeActivity).voiceController.speak(message)
            maybeListenForAnswer()
        }
    }

    private fun buildMessage(taskSummary: String?): String = buildString {
        if (contentTitle.isNullOrBlank()) {
            append("This looks like entertainment, not what you set out to do.")
        } else {
            append("\u201C$contentTitle\u201D looks like entertainment, not what you set out to do.")
        }
        if (!taskSummary.isNullOrBlank()) {
            append(" You've got $taskSummary to focus on.")
        } else {
            append(" You've got studying to do.")
        }
        append(" Keep watching, or get back to it?")
    }

    private fun maybeListenForAnswer() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return // don't interrupt with a permission prompt over whatever app this is shown on
        }
        voiceController.startListening(
            onResult = { text -> interpretSpokenAnswer(text) },
            onError = { /* silent — the buttons remain the fallback */ }
        )
    }

    private fun interpretSpokenAnswer(text: String) {
        if (decided) return
        val lower = text.lowercase()
        val saysYes = listOf("yes", "yeah", "yep", "sure", "keep watching", "watch").any { lower.contains(it) }
        val saysNo = listOf("no", "nope", "close", "stop", "get back").any { lower.contains(it) }
        when {
            saysYes -> onKeepWatching()
            saysNo -> onCloseApp()
            else -> maybeListenForAnswer() // didn't understand — listen once more
        }
    }

    private fun onKeepWatching() {
        if (decided) return
        decided = true
        voiceController.stopListening()
        lifecycleScope.launch {
            val app = GuardianApplication.from(this@ScrollNudgeActivity)
            val session = app.repository.grantSession(
                packageName = targetPackage,
                source = GrantSource.MANUAL,
                reasonText = "Confirmed via scroll nudge",
                minutes = Constants.MAX_SESSION_MINUTES
            )
            val taskSummary = ScheduleContext.summarize(this@ScrollNudgeActivity)
            AutoCloseScheduler.schedule(this@ScrollNudgeActivity, session.endAtMillis, targetPackage, taskSummary)
            finish()
        }
    }

    private fun onCloseApp() {
        if (decided) return
        decided = true
        voiceController.stopListening()
        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(homeIntent)
        finish()
    }

    override fun onBackPressed() {
        // Dismissing without an answer defaults to "keep watching" — this is a
        // nudge, never a trap with no safe way out. No extra session is
        // granted in this path; whatever time was already running continues.
        super.onBackPressed()
        voiceController.stopListening()
        finish()
    }

    override fun onDestroy() {
        voiceController.release()
        super.onDestroy()
    }
}
