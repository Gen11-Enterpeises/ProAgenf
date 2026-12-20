package com.personalguardian.accountability.vision

import android.graphics.Bitmap
import android.graphics.Matrix
import com.personalguardian.accountability.ai.AiChatClient
import com.personalguardian.accountability.util.Constants
import java.io.ByteArrayOutputStream

/**
 * Turns ONE already-captured screen frame (see ScreenCaptureActivity — a
 * single user-triggered shot, never continuous recording) into a plain-English
 * explanation via OpenAI's vision input. The frame is downsized and
 * JPEG-compressed before sending, both to keep the request small and because
 * full resolution adds nothing an explanation needs.
 */
object ExplainThisClient {

    private const val MAX_DIMENSION = 900

    fun explain(
        apiKey: String,
        frame: Bitmap,
        baseUrl: String = Constants.DEFAULT_AI_BASE_URL,
        model: String = Constants.DEFAULT_AI_MODEL
    ): String {
        val resized = downscale(frame, MAX_DIMENSION)
        val base64 = toBase64Jpeg(resized)
        val prompt = "This is a single frame from whatever I was just looking at on my phone " +
            "(likely a lecture/video paused on a moment I didn't understand). Explain what's shown " +
            "or being discussed in the simplest possible terms — as if explaining it to a complete " +
            "beginner, step by step, with a short concrete example if it helps. If the image doesn't " +
            "show anything explainable (a home screen, a blank frame, etc.), say so plainly instead " +
            "of inventing an explanation."
        return AiChatClient().sendWithImage(apiKey, prompt, base64, baseUrl = baseUrl, model = model)
    }

    private fun downscale(bitmap: Bitmap, maxDimension: Int): Bitmap {
        val largestSide = maxOf(bitmap.width, bitmap.height)
        if (largestSide <= maxDimension) return bitmap
        val scale = maxDimension.toFloat() / largestSide
        val matrix = Matrix().apply { postScale(scale, scale) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun toBase64Jpeg(bitmap: Bitmap): String {
        val stream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 70, stream)
        return android.util.Base64.encodeToString(stream.toByteArray(), android.util.Base64.NO_WRAP)
    }
}
