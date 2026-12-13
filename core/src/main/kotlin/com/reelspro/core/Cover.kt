package com.reelspro.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Shape of a cover image. */
enum class CoverShape(val id: String, val width: Int, val height: Int) {
    REEL("9:16", 1080, 1920),
    SQUARE("1:1", 1080, 1080),
    WIDE("16:9", 1920, 1080);

    val ratio: Float get() = width.toFloat() / height
}

/** How the title sits on the cover. */
enum class CoverStyle(val id: String) {
    /** Big white words on a dark fade at the bottom, the key word in yellow. */
    BOTTOM("bottom"),
    /** Words on a solid colored band across the middle. */
    BAND("band"),
    /** Big outlined words at the top. */
    TOP("top"),
}

object CoverMath {
    /**
     * How good a small gray frame (0..255, [w] x [h]) looks as a cover: sharp (edges), well lit and
     * with contrast. 0..1; blurry, dark, washed-out or flat frames score low.
     */
    fun frameScore(gray: IntArray, w: Int, h: Int): Float {
        if (w < 3 || h < 3) return 0f
        var sum = 0.0
        var sumSq = 0.0
        for (v in gray) { sum += v; sumSq += v.toDouble() * v }
        val n = gray.size
        val mean = sum / n
        val sd = sqrt(max(0.0, sumSq / n - mean * mean))
        var edge = 0.0
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            edge += abs(4 * gray[i] - gray[i - 1] - gray[i + 1] - gray[i - w] - gray[i + w])
        }
        val sharp = min(1.0, edge / ((w - 2) * (h - 2)) / 40.0)
        val light = 1.0 - min(1.0, abs(mean - 125.0) / 110.0)
        val contrast = min(1.0, sd / 60.0)
        return (0.5 * sharp + 0.25 * light + 0.25 * contrast).toFloat()
    }

    /** Indices of the [count] best scores, at least [minGap] samples apart, best first. */
    fun best(scores: List<Float>, count: Int, minGap: Int = 2): List<Int> {
        val out = ArrayList<Int>()
        for (i in scores.indices.sortedByDescending { scores[it] }) {
            if (out.size >= count) break
            if (out.all { abs(it - i) >= minGap }) out += i
        }
        return out
    }

    /** Source rectangle (normalized) of a frame of [sourceRatio] cropped to [shape], centered on [center] (0..1). */
    fun crop(sourceRatio: Float, shape: CoverShape, center: Float = 0.5f): NormalizedRect {
        val half = FrameMath.cropRegion(VideoSize(1000, (1000 / sourceRatio).toInt().coerceAtLeast(1)), shape.ratio)
        return if (half.width < 1f) {
            val w = half.width
            NormalizedRect(left = (center - w / 2f).coerceIn(0f, 1f - w), top = 0f, width = w, height = 1f)
        } else {
            val h = half.height
            NormalizedRect(left = 0f, top = (center - h / 2f).coerceIn(0f, 1f - h), width = 1f, height = h)
        }
    }

    /** The word to color in the title: the longest one (ties: the first). */
    fun keyWord(title: String): String? =
        title.split(Regex("\\s+")).map { it.trim(',', '.', '!', '?', '،', '؟', ':') }
            .filter { it.length >= 3 }.maxByOrNull { it.length }
}
