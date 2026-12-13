package com.reelspro.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/** Frame-precise cutting: frame steps, the zoom of the cut view, and the sound wave under it. */
object RazorMath {
    /** The smallest cut: about one frame at 30 fps. */
    const val MIN_CUT_MS = 30L
    /** The shortest piece a cut may leave of a clip (about 3 frames). */
    const val MIN_PIECE_MS = 100L
    const val DEFAULT_FPS = 30f
    /** What the cut view shows across its width, from a close look to a wide one. */
    const val MIN_SPAN_MS = 1_000L
    const val MAX_SPAN_MS = 60_000L
    const val DEFAULT_SPAN_MS = 6_000L

    fun frameMs(fps: Float): Double = 1000.0 / (if (fps in 1f..240f) fps else DEFAULT_FPS)

    /** [timeMs] moved by [frames] frames, kept on the timeline. */
    fun step(timeMs: Long, frames: Int, fps: Float, totalMs: Long): Long =
        (timeMs + (frames * frameMs(fps)).roundToLong()).coerceIn(0L, max(0L, totalMs))

    /** The nearest frame start to [timeMs]. */
    fun snap(timeMs: Long, fps: Float): Long {
        val f = frameMs(fps)
        return ((timeMs / f).roundToLong() * f).roundToLong()
    }

    fun clampSpan(spanMs: Long, totalMs: Long): Long =
        spanMs.coerceIn(MIN_SPAN_MS, max(MIN_SPAN_MS, min(MAX_SPAN_MS, max(totalMs, MIN_SPAN_MS))))

    /** Zoom by [factor] (more than 1 = closer). */
    fun zoom(spanMs: Long, factor: Float, totalMs: Long): Long =
        clampSpan((spanMs / factor.coerceIn(0.1f, 10f).toDouble()).roundToLong(), totalMs)

    /**
     * The sound wave of the timeline from [fromMs] to [toMs] in [buckets] columns (0..1, the
     * loudest level in each). [levels] holds, per source file, one level per [windowMs] of the
     * file; a clip whose file has no levels (yet) shows as silent.
     */
    fun wave(t: Timeline, levels: Map<String, FloatArray>, windowMs: Int, fromMs: Long, toMs: Long, buckets: Int): FloatArray {
        val out = FloatArray(max(0, buckets))
        if (buckets <= 0 || toMs <= fromMs || t.clips.isEmpty()) return out
        val per = (toMs - fromMs).toDouble() / buckets
        // Walk the clips once; each bucket takes the loudest window it covers.
        var clipStart = 0L
        t.clips.forEach { c ->
            val clipEnd = clipStart + c.outputMs
            val lv = levels[c.uri]
            if (lv != null && !c.isImage && clipEnd > fromMs && clipStart < toMs) {
                val first = max(0, ((max(fromMs, clipStart) - fromMs) / per).toInt())
                val last = min(buckets - 1, ((min(toMs, clipEnd) - 1 - fromMs) / per).toInt())
                for (k in first..last) {
                    val bs = max(clipStart, (fromMs + k * per).roundToLong())
                    val be = min(clipEnd, (fromMs + (k + 1) * per).roundToLong())
                    if (be <= bs) continue
                    val ws = (c.sourceAt(bs - clipStart) / windowMs).toInt()
                    val we = (c.sourceAt(be - clipStart) / windowMs).toInt()
                    var peak = 0f
                    for (w in ws..max(ws, we)) if (w in lv.indices) peak = max(peak, lv[w])
                    out[k] = max(out[k], (peak * c.volume).coerceIn(0f, 1f))
                }
            }
            clipStart = clipEnd
        }
        return out
    }
}
