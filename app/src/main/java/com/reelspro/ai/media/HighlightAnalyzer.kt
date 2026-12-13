package com.reelspro.ai.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.reelspro.core.HighlightMath
import com.reelspro.core.MomentSignals
import com.reelspro.core.SilenceMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min

/**
 * Listens to and looks at a whole video on the phone (nothing is uploaded) and returns how
 * loud it is and how much the picture moves over time, for [HighlightMath].
 */
object HighlightAnalyzer {
    private const val FRAME_W = 32
    private const val FRAME_H = 18

    /** Most frames looked at, so a long video still takes a reasonable time. */
    private const val MAX_FRAMES = 360

    /** [progress] goes from 0 to 1: the first third is the sound, the rest the picture. */
    suspend fun analyze(
        context: Context,
        uri: Uri,
        durationMs: Long,
        progress: (Float) -> Unit,
    ): MomentSignals? = withContext(Dispatchers.Default) {
        if (durationMs <= 0L) return@withContext null
        val stepMs = when {
            durationMs <= 3 * 60_000L -> 500
            durationMs <= 15 * 60_000L -> 1000
            else -> 2000
        }
        val steps = max(1, (durationMs / stepMs).toInt())
        progress(0f)
        val levels = AudioLevels.read(context, uri, 0L, durationMs, SilenceMath.WINDOW_MS)
        val loudness = if (levels != null) HighlightMath.loudnessSteps(levels, SilenceMath.WINDOW_MS, stepMs, steps)
        else FloatArray(steps) { -30f } // no sound: only the picture decides
        progress(0.33f)

        // Picture change between frames taken every frameStepMs, spread over the steps between them.
        val frameStepMs = max(stepMs.toLong(), durationMs / MAX_FRAMES)
        val frames = max(2, (durationMs / frameStepMs).toInt())
        val motion = FloatArray(steps)
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            var prev: IntArray? = null
            var prevMs = 0L
            for (f in 0 until frames) {
                coroutineContext.ensureActive()
                val ms = min(durationMs - 1, f * frameStepMs)
                val bmp = r.getScaledFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST, FRAME_W, FRAME_H)
                val gray = bmp?.let { gray(it) }
                bmp?.recycle()
                if (gray != null && prev != null) {
                    val d = HighlightMath.frameDifference(prev, gray)
                    val a = (prevMs / stepMs).toInt().coerceIn(0, steps - 1)
                    val b = (ms / stepMs).toInt().coerceIn(0, steps - 1)
                    for (i in a..b) motion[i] = max(motion[i], d)
                }
                if (gray != null) {
                    prev = gray
                    prevMs = ms
                }
                progress(0.33f + 0.67f * (f + 1) / frames)
            }
        } catch (e: Exception) {
            // Picture could not be read: the sound alone still finds highlights.
        } finally {
            r.release()
        }
        MomentSignals(stepMs, loudness, motion)
    }

    private fun gray(b: Bitmap): IntArray {
        val w = b.width
        val h = b.height
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, 0, 0, w, h)
        // Resize differences between frames don't matter: all frames have the same size.
        return IntArray(px.size) { i ->
            val c = px[i]
            ((c shr 16 and 0xFF) * 299 + (c shr 8 and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
        }
    }
}
