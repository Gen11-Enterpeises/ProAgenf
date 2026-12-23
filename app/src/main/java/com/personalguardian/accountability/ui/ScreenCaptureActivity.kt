package com.personalguardian.accountability.ui

import android.app.Activity
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.personalguardian.accountability.GuardianApplication
import com.personalguardian.accountability.R
import com.personalguardian.accountability.service.GuardianAccessibilityService
import com.personalguardian.accountability.service.ScreenCaptureService
import com.personalguardian.accountability.util.Constants
import com.personalguardian.accountability.vision.ExplainThisClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A single, user-triggered screenshot ("Explain what's on screen") — NOT
 * screen recording. Android's own MediaProjection permission dialog pops up
 * every time this runs; that is the operating system's own consent control
 * for screen capture, and Guardian neither bypasses nor pre-approves it — see
 * README for why. This activity is translucent and finishes itself within a
 * second or two either way, so the app you were in reappears immediately;
 * the AI explanation is then delivered as a notification (and spoken aloud if
 * you've turned that on in Settings), not by keeping this screen open.
 */
class ScreenCaptureActivity : AppCompatActivity() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val keyStore = GuardianApplication.from(this).secureKeyStore
        if (keyStore.openAiApiKey.isNullOrBlank()) {
            Toast.makeText(this, "Add your OpenAI key in Settings to use \"Explain this\".", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        // Unknown app (Accessibility off) counts as off limits: it could be a private one.
        if (GuardianAccessibilityService.currentForegroundPackage == null) {
            deliver(applicationContext, "Turn on Guardian's Accessibility access, then ask again.")
            finish()
            return
        }

        if (GuardianAccessibilityService.currentForegroundPackage in Constants.NEVER_CLASSIFY_PACKAGES) {
            deliver(applicationContext, "I don't read GPay, messages, email or browser screens.")
            finish()
            return
        }

        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(projectionManager.createScreenCaptureIntent(), REQUEST_CODE)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_CODE || resultCode != Activity.RESULT_OK || data == null) {
            Toast.makeText(this, "Screen-capture permission wasn't granted.", Toast.LENGTH_SHORT).show()
            deliver(applicationContext, "Okay, I didn't take the screenshot.")
            finish()
            return
        }

        ScreenCaptureService.onReady = { capture(resultCode, data) }
        ContextCompat.startForegroundService(this, Intent(this, ScreenCaptureService::class.java))
    }

    private fun capture(resultCode: Int, data: Intent) {
        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = try {
            projectionManager.getMediaProjection(resultCode, data)
        } catch (t: Exception) {
            null
        }
        if (projection == null) {
            deliver(applicationContext, "Android wouldn't let me capture the screen.")
            stopService(Intent(this, ScreenCaptureService::class.java))
            finish()
            return
        }
        // Android 14 refuses to create a display until a callback is registered.
        projection.registerCallback(object : MediaProjection.Callback() {}, Handler(Looper.getMainLooper()))
        mediaProjection = projection

        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        val density = metrics.densityDpi

        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader = reader

        reader.setOnImageAvailableListener({ r ->
            val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val bitmap = imageToBitmap(image, width, height)
                teardown()
                finish() // hand the screen straight back — processing continues in the background
                if (bitmap != null) processFrame(bitmap)
            } finally {
                image.close()
            }
        }, null)

        Handler(Looper.getMainLooper()).postDelayed({
            virtualDisplay = projection.createVirtualDisplay(
                "GuardianExplainThis",
                width, height, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface, null, null
            )
        }, 600)
    }

    private fun imageToBitmap(image: android.media.Image, width: Int, height: Int): Bitmap? {
        return try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * width

            val bitmap = Bitmap.createBitmap(
                width + rowPadding / pixelStride, height, Bitmap.Config.ARGB_8888
            )
            bitmap.copyPixelsFromBuffer(buffer)
            if (rowPadding == 0) bitmap else Bitmap.createBitmap(bitmap, 0, 0, width, height)
        } catch (t: Throwable) {
            null
        }
    }

    private fun teardown() {
        virtualDisplay?.release()
        imageReader?.close()
        mediaProjection?.stop()
        virtualDisplay = null
        imageReader = null
        mediaProjection = null
        stopService(Intent(this, ScreenCaptureService::class.java))
    }

    /** Runs independently of this (already-finished) activity's lifecycle. */
    @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
    private fun processFrame(bitmap: Bitmap) {
        val appContext = applicationContext
        val question = intent.getStringExtra(EXTRA_QUESTION)
        GlobalScope.launch(Dispatchers.IO) {
            val keyStore = GuardianApplication.from(appContext).secureKeyStore
            val apiKey = keyStore.openAiApiKey ?: return@launch
            val explanation = runCatching {
                ExplainThisClient.explain(apiKey, bitmap, keyStore.aiBaseUrl, keyStore.aiModel, question)
            }
                .getOrElse { "Sorry — couldn't reach the AI service just now. Try again in a moment." }

            withContext(Dispatchers.Main) {
                showExplanationNotification(appContext, explanation)
                if (onResult != null) {
                    deliver(appContext, explanation)
                } else if (keyStore.voiceReplyEnabled) {
                    GuardianApplication.from(appContext).voiceController.speak(explanation)
                }
            }
        }
    }

    private fun showExplanationNotification(context: Context, explanation: String) {
        val pendingIntent = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = NotificationCompat.Builder(context, Constants.NOTIFICATION_CHANNEL_REMINDERS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Here's what that meant")
            .setContentText(explanation)
            .setStyle(NotificationCompat.BigTextStyle().bigText(explanation))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()
        val manager = context.getSystemService(NotificationManager::class.java)
        manager?.notify(Constants.STUDY_REMINDER_NOTIFICATION_ID + 1, notification)
    }

    override fun onDestroy() {
        teardown()
        super.onDestroy()
    }

    companion object {
        private const val REQUEST_CODE = 9100
        const val EXTRA_QUESTION = "question"

        /** Set by the floating assistant so it can speak the answer itself. */
        var onResult: ((String) -> Unit)? = null

        private fun deliver(context: Context, text: String) {
            val listener = onResult
            onResult = null
            if (listener != null) listener(text) else Toast.makeText(context, text, Toast.LENGTH_LONG).show()
        }
    }
}
