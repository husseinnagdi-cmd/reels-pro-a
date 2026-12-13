package com.reelspro.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * What a video sounds and looks like over time, one value per [stepMs]: [loudnessDb] is the
 * sound level in dBFS, [motion] how much the picture changed since the step before (0..1).
 */
class MomentSignals(val stepMs: Int, val loudnessDb: FloatArray, val motion: FloatArray) {
    init {
        require(loudnessDb.size == motion.size) { "signals differ in length" }
    }

    val steps: Int get() = loudnessDb.size
    val durationMs: Long get() = steps.toLong() * stepMs
}

/** What kind of video it is, which changes what counts as a highlight. */
enum class HighlightMode(
    val id: String,
    val loudWeight: Float,
    val riseWeight: Float,
    val motionWeight: Float,
    /** Usual highlight length. */
    val lengthMs: Long,
    /** Share of the highlight placed before its peak (football keeps the build-up to a goal). */
    val beforePeak: Float,
) {
    GENERAL("general", 0.45f, 0.25f, 0.30f, 8_000, 0.5f),
    /** Crowd noise is the best sign of a goal or chance; the move starts well before it. */
    FOOTBALL("football", 0.55f, 0.35f, 0.10f, 12_000, 0.7f),
    /** Talking videos: lively, loud speech counts; motion matters little. */
    TALK("talk", 0.65f, 0.15f, 0.20f, 15_000, 0.4f);

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: GENERAL
    }
}

/** A stretch of the source video worth keeping. [score] is 0..1, the best being 1. */
data class Highlight(val startMs: Long, val endMs: Long, val score: Float, val peakMs: Long) {
    val lengthMs: Long get() = endMs - startMs
}

object HighlightMath {
    /** Picks below this share of the best score are not worth showing. */
    const val MIN_RELATIVE_SCORE = 0.35f

    /** Shortest piece kept when a reel is cut to its length. */
    const val MIN_PIECE_MS = 3_000L

    private fun median(a: FloatArray): Float {
        if (a.isEmpty()) return 0f
        val s = a.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    /** Robust z-score: how far each value is above the usual level, ignoring outliers. */
    private fun robustZ(a: FloatArray, floor: Float): FloatArray {
        val m = median(a)
        val mad = median(FloatArray(a.size) { abs(a[it] - m) }) * 1.4826f
        val scale = max(mad, floor)
        return FloatArray(a.size) { (a[it] - m) / scale }
    }

    private fun smooth(a: FloatArray, radius: Int): FloatArray {
        if (radius <= 0 || a.isEmpty()) return a.copyOf()
        val out = FloatArray(a.size)
        for (i in a.indices) {
            var s = 0f
            var n = 0
            for (j in max(0, i - radius)..min(a.lastIndex, i + radius)) { s += a[j]; n++ }
            out[i] = s / n
        }
        return out
    }

    /** Interest of each step, higher is better. Silence and still pictures score low. */
    fun scores(sig: MomentSignals, mode: HighlightMode): FloatArray {
        if (sig.steps == 0) return FloatArray(0)
        val loud = robustZ(sig.loudnessDb, 3f)
        // A sudden jump in sound (a shout, a roar) over the few seconds before.
        val back = max(1, (3000 / sig.stepMs))
        val rise = FloatArray(sig.steps) { i ->
            if (i == 0) 0f
            else {
                var s = 0f
                var n = 0
                for (j in max(0, i - back) until i) { s += sig.loudnessDb[j]; n++ }
                max(0f, sig.loudnessDb[i] - s / n)
            }
        }
        val riseZ = robustZ(rise, 3f)
        val motionZ = robustZ(sig.motion, 0.02f)
        val raw = FloatArray(sig.steps) { i ->
            // Near-silence is never a highlight, however much the picture moves.
            val quietPenalty = if (sig.loudnessDb[i] < -55f) -1.5f else 0f
            mode.loudWeight * loud[i].coerceIn(-3f, 6f) +
                mode.riseWeight * riseZ[i].coerceIn(-1f, 6f) +
                mode.motionWeight * motionZ[i].coerceIn(-3f, 6f) + quietPenalty
        }
        return smooth(raw, max(1, 1000 / sig.stepMs))
    }

    /** Steps where the picture jumps: likely scene cuts. */
    fun sceneCuts(sig: MomentSignals): List<Int> {
        val z = robustZ(sig.motion, 0.02f)
        return sig.motion.indices.filter { i ->
            z[i] > 4f && sig.motion[i] > 0.12f &&
                (i == 0 || sig.motion[i] >= sig.motion[i - 1]) &&
                (i == sig.motion.lastIndex || sig.motion[i] >= sig.motion[i + 1])
        }
    }

    /**
     * Up to [count] best moments, best first, not overlapping. Moments much weaker than the best
     * one are left out, unless [minRelative] is lowered (a reel of a set length fills up with them).
     */
    fun pick(
        sig: MomentSignals,
        mode: HighlightMode,
        count: Int,
        lengthMs: Long = mode.lengthMs,
        minRelative: Float = MIN_RELATIVE_SCORE,
    ): List<Highlight> {
        val total = sig.durationMs
        if (total <= 0L || count <= 0) return emptyList()
        if (total <= lengthMs) return listOf(Highlight(0, total, 1f, total / 2))
        val score = scores(sig, mode)
        val cuts = sceneCuts(sig)
        val step = sig.stepMs
        val taken = BooleanArray(sig.steps)
        val out = mutableListOf<Highlight>()
        var best = Float.NaN
        val lo = score.minOrNull() ?: 0f
        while (out.size < count) {
            var peak = -1
            for (i in score.indices) if (!taken[i] && (peak < 0 || score[i] > score[peak])) peak = i
            if (peak < 0) break
            if (best.isNaN()) best = score[peak]
            val rel = if (best - lo <= 1e-6f) 1f else (score[peak] - lo) / (best - lo)
            if (out.isNotEmpty() && rel < minRelative) break
            val peakMs = peak.toLong() * step + step / 2
            var start = peakMs - (lengthMs * mode.beforePeak).toLong()
            // Start on a scene cut when one is close before the planned start.
            val near = cuts.map { it.toLong() * step }.filter { it in (start - 2000)..(start + 1500) && it < peakMs }
            if (near.isNotEmpty()) start = near.minBy { abs(it - start) }
            start = start.coerceIn(0L, max(0L, total - lengthMs))
            var end = min(total, start + lengthMs)
            // End in a quieter moment so a word or cheer isn't cut in half.
            val endStep = (end / step).toInt()
            val from = max((peakMs / step).toInt() + 1, endStep - 1500 / step)
            val to = min(sig.steps - 1, endStep + 1500 / step)
            if (from <= to) {
                var q = endStep.coerceIn(from, to)
                for (i in from..to) if (sig.loudnessDb[i] < sig.loudnessDb[q] - 3f) q = i
                end = min(total, (q + 1).toLong() * step)
            }
            if (end - start < min(lengthMs, MIN_PIECE_MS)) end = min(total, start + lengthMs)
            out += Highlight(start, end, rel, peakMs)
            // Nothing else may start inside this one or right next to it.
            val a = max(0, ((start - 1000) / step).toInt())
            val b = min(sig.steps - 1, ((end + 1000) / step).toInt())
            for (i in a..b) taken[i] = true
        }
        return out
    }

    /**
     * Best highlights that together fill about [targetMs], in the order they happen. The last
     * one picked is shortened to fit, if what is left of it is long enough to be worth keeping.
     */
    fun forReel(highlights: List<Highlight>, targetMs: Long): List<Highlight> {
        val chosen = mutableListOf<Highlight>()
        var used = 0L
        for (h in highlights.sortedByDescending { it.score }) {
            val left = targetMs - used
            if (left < MIN_PIECE_MS) break
            val piece = if (h.lengthMs <= left) h else {
                // Keep the part around the peak.
                val s = (h.peakMs - left / 2).coerceIn(h.startMs, h.endMs - left)
                h.copy(startMs = s, endMs = s + left)
            }
            chosen += piece
            used += piece.lengthMs
        }
        return chosen.sortedBy { it.startMs }
    }

    /** Signals from a sound level series of [windowMs] windows, averaged to [stepMs]. */
    fun loudnessSteps(levels: FloatArray, windowMs: Int, stepMs: Int, steps: Int): FloatArray {
        val per = max(1, stepMs / windowMs)
        return FloatArray(steps) { i ->
            var p = 0.0
            var n = 0
            for (j in i * per until min(levels.size, (i + 1) * per)) { p += levels[j].toDouble() * levels[j]; n++ }
            if (n == 0) -90f else SilenceMath.db(kotlin.math.sqrt(p / n).toFloat()).coerceAtLeast(-90f)
        }
    }

    /** Picture change between two small grayscale frames (0..255 values), 0..1. */
    fun frameDifference(a: IntArray, b: IntArray): Float {
        if (a.isEmpty() || a.size != b.size) return 0f
        var s = 0L
        for (i in a.indices) s += abs(a[i] - b[i])
        return (s.toDouble() / a.size / 255.0).toFloat()
    }

    /** Percent for showing a score. */
    fun percent(score: Float): Int = (score.coerceIn(0f, 1f) * 100).roundToInt()
}
