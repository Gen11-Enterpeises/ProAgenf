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
import android.util.DisplayMetrics
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
import com.personalguardian.accountability.GuardianApplication
import com.personalguardian.accountability.R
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

        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(projectionManager.createScreenCaptureIntent(), REQUEST_CODE)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_CODE || resultCode != Activity.RESULT_OK || data == null) {
            Toast.makeText(this, "Screen-capture permission wasn't granted.", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = try {
            projectionManager.getMediaProjection(resultCode, data)
        } catch (securityException: SecurityException) {
            // Android 14+ requires a running FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            // service at this exact call, which Guardian doesn't declare (its
            // existing foreground service is type "specialUse", not media
            // projection) — a known gap on very new OS versions; works as-is on
            // the Android 10 device this was built for. Fails loudly rather than
            // silently instead of crashing the app.
            Toast.makeText(
                this,
                "Screen capture isn't wired up for this Android version yet.",
                Toast.LENGTH_LONG
            ).show()
            finish()
            return
        }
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

        virtualDisplay = projection.createVirtualDisplay(
            "GuardianExplainThis",
            width, height, density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface, null, null
        )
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
    }

    /** Runs independently of this (already-finished) activity's lifecycle. */
    @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
    private fun processFrame(bitmap: Bitmap) {
        val appContext = applicationContext
        GlobalScope.launch(Dispatchers.IO) {
            val keyStore = GuardianApplication.from(appContext).secureKeyStore
            val apiKey = keyStore.openAiApiKey ?: return@launch
            val explanation = runCatching {
                ExplainThisClient.explain(apiKey, bitmap, keyStore.aiBaseUrl, keyStore.aiModel)
            }
                .getOrElse { "Sorry — couldn't reach the AI service just now. Try again in a moment." }

            withContext(Dispatchers.Main) {
                showExplanationNotification(appContext, explanation)
                if (keyStore.voiceReplyEnabled) {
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
    }
}
