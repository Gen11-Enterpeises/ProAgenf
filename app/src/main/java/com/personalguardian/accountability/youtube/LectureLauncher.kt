package com.personalguardian.accountability.youtube

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.personalguardian.accountability.GuardianApplication
import com.personalguardian.accountability.data.GrantSource

/**
 * Grants a "study lecture" session (longer cap than the normal 5-minute
 * entertainment one — see Constants.MAX_STUDY_SESSION_MINUTES) BEFORE opening
 * the video, so the usual check-in gate is skipped for a video Guardian itself
 * just picked at your request — same reasoning as "session already active"
 * elsewhere in the app. Still logged as a session, still shows in the daily
 * report, still bounded.
 */
object LectureLauncher {

    suspend fun openVideo(context: Context, candidate: YouTubeCandidate) {
        val app = GuardianApplication.from(context)
        app.repository.grantSession(
            packageName = com.personalguardian.accountability.util.Constants.YOUTUBE_PACKAGE,
            source = GrantSource.STUDY_LECTURE,
            reasonText = candidate.title,
            minutes = app.secureKeyStore.studySessionMinutes
        )

        val appIntent = Intent(Intent.ACTION_VIEW, Uri.parse("vnd.youtube:${candidate.videoId}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val webIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://www.youtube.com/watch?v=${candidate.videoId}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        if (appIntent.resolveActivity(context.packageManager) != null) {
            context.startActivity(appIntent)
        } else {
            context.startActivity(webIntent)
        }
    }
}
