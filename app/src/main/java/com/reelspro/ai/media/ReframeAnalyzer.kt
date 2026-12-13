package com.reelspro.ai.media

import android.content.Context
import android.graphics.Bitmap
import android.media.FaceDetector
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.reelspro.core.Clip
import com.reelspro.core.FrameMath
import com.reelspro.core.ReframeMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min

/**
 * Smart reframe on the phone (nothing is uploaded): looks at frames of a clip, finds the
 * largest face, or else where the picture moves, and turns that into a calm camera path
 * ([ReframeMath.path]) that keeps the subject inside a narrower frame such as 9:16.
 */
object ReframeAnalyzer {
    /** Most moments looked at per clip. */
    private const val MAX_SAMPLES = 120
    private const val FACE_W = 320
    private const val SMALL = 40
    private const val MOTION_GAP_MS = 160L

    /** Path for [clip] in a frame of [ratio], or null when this clip needs none (photos, no room to move). */
    suspend fun follow(context: Context, clip: Clip, ratio: Float, progress: (Float) -> Unit): List<Float>? =
        withContext(Dispatchers.Default) {
            if (clip.isImage) return@withContext null
            val region = FrameMath.cropRegion(clip.source, ratio)
            if (region.isFull) return@withContext null
            val horizontal = region.width < 1f
            val window = if (horizontal) region.width else region.height
            val trimLen = clip.trimEndMs - clip.trimStartMs
            if (trimLen <= 0L) return@withContext null
            val stepMs = max(500L, trimLen / MAX_SAMPLES)
            val centers = FloatArray((clip.durationMs / stepMs + 1).toInt()) { Float.NaN }
            val first = (clip.trimStartMs / stepMs).toInt()
            val last = min(centers.lastIndex, (clip.trimEndMs / stepMs).toInt())
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(context, Uri.parse(clip.uri))
                for (i in first..last) {
                    coroutineContext.ensureActive()
                    val ms = min(clip.durationMs - MOTION_GAP_MS - 1, i * stepMs).coerceAtLeast(0L)
                    centers[i] = subjectAt(r, ms, clip.rotation, horizontal)
                    progress((i - first + 1f) / (last - first + 1f))
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                return@withContext null
            } finally {
                runCatching { r.release() }
            }
            ReframeMath.path(centers, stepMs, clip.durationMs, window)
        }

    /** Subject center (0..1 along the moving axis, after the clip's own rotation), NaN if none. */
    private fun subjectAt(r: MediaMetadataRetriever, ms: Long, rotation: Int, horizontal: Boolean): Float {
        val frame = r.getScaledFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST, FACE_W, FACE_W)
            ?: return Float.NaN
        var point = faceCenter(frame)
        if (point == null) {
            val next = r.getScaledFrameAtTime((ms + MOTION_GAP_MS) * 1000, MediaMetadataRetriever.OPTION_CLOSEST, FACE_W, FACE_W)
            if (next != null) {
                val a = gray(frame)
                val b = gray(next)
                val x = ReframeMath.motionCenter(a.first, b.first, a.second, a.third, true)
                val y = ReframeMath.motionCenter(a.first, b.first, a.second, a.third, false)
                if (!x.isNaN() && !y.isNaN()) point = x to y
                next.recycle()
            }
        }
        frame.recycle()
        val (x, y) = point ?: return Float.NaN
        // The app turns the picture clockwise after reading it.
        val (rx, ry) = when (rotation) {
            90 -> (1f - y) to x
            180 -> (1f - x) to (1f - y)
            270 -> y to (1f - x)
            else -> x to y
        }
        return if (horizontal) rx else ry
    }

    /** Center of the largest face (0..1, 0..1), or null. */
    internal fun faceCenter(frame: Bitmap): Pair<Float, Float>? {
        val w = frame.width and 1.inv()
        val h = frame.height
        if (w < 16 || h < 16) return null
        val bmp = frame.copy(Bitmap.Config.RGB_565, false)?.let {
            if (it.width == w) it else Bitmap.createBitmap(it, 0, 0, w, h).also { _ -> it.recycle() }
        } ?: return null
        return try {
            val faces = arrayOfNulls<FaceDetector.Face>(4)
            val n = FaceDetector(w, h, faces.size).findFaces(bmp, faces)
            val best = faces.take(n).filterNotNull()
                .filter { it.confidence() >= 0.3f }
                .maxByOrNull { it.eyesDistance() }
                ?: return null
            val p = android.graphics.PointF()
            best.getMidPoint(p)
            (p.x / w).coerceIn(0f, 1f) to (p.y / h).coerceIn(0f, 1f)
        } catch (_: Exception) {
            null
        } finally {
            bmp.recycle()
        }
    }

    private fun gray(b: Bitmap): Triple<IntArray, Int, Int> {
        val scale = SMALL.toFloat() / max(b.width, b.height)
        val w = max(2, (b.width * scale).toInt())
        val h = max(2, (b.height * scale).toInt())
        val s = Bitmap.createScaledBitmap(b, w, h, true)
        val px = IntArray(w * h)
        s.getPixels(px, 0, w, 0, 0, w, h)
        if (s !== b) s.recycle()
        return Triple(IntArray(w * h) { i ->
            val c = px[i]
            ((c shr 16 and 0xFF) * 3 + (c shr 8 and 0xFF) * 6 + (c and 0xFF)) / 10
        }, w, h)
    }
}
