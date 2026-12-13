package com.reelspro.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Smart reframe: turns where the subject is in each sampled frame (a face, or else what moves)
 * into a calm camera path for the crop window, the way a camera operator would follow it.
 */
object ReframeMath {
    /** One path value per this much source time. */
    const val STEP_MS = 250L

    /** The window only moves once the subject leaves this share of it around its center. */
    const val DEAD_ZONE = 0.22f

    /** Fastest the window moves, in widths of the source frame per second. */
    const val MAX_SPEED = 0.45f

    fun panAt(path: List<Float>, sourceMs: Long, fallback: Float): Float {
        if (path.isEmpty()) return fallback
        val f = sourceMs.coerceAtLeast(0L).toFloat() / STEP_MS
        val i = f.toInt().coerceAtMost(path.lastIndex)
        val j = (i + 1).coerceAtMost(path.lastIndex)
        val t = (f - i).coerceIn(0f, 1f)
        return (path[i] + (path[j] - path[i]) * t).coerceIn(0f, 1f)
    }

    /**
     * Pan values for a window [window] wide (share of the source along the moving axis), from
     * subject centers (0..1 along that axis, NaN where nothing was found) sampled every
     * [sampleMs], resampled to [STEP_MS] steps up to [durationMs].
     */
    fun path(centers: FloatArray, sampleMs: Long, durationMs: Long, window: Float): List<Float> {
        if (window >= 0.999f || durationMs <= 0L) return emptyList()
        val n = (durationMs / STEP_MS + 1).toInt()
        // Unknown samples hold the last known subject; the start holds the first one found.
        val firstKnown = centers.firstOrNull { !it.isNaN() } ?: return List(n) { 0.5f }
        val filled = FloatArray(centers.size)
        var last = firstKnown
        for (i in centers.indices) {
            if (!centers[i].isNaN()) last = centers[i]
            filled[i] = last
        }
        // Median of 5 removes single wrong detections.
        val clean = FloatArray(filled.size) { i ->
            val a = max(0, i - 2)
            val b = min(filled.lastIndex, i + 2)
            filled.copyOfRange(a, b + 1).sorted()[(b - a) / 2]
        }
        val target = FloatArray(n) { k ->
            val f = (k * STEP_MS).toFloat() / sampleMs
            val i = f.toInt().coerceAtMost(clean.lastIndex)
            val j = (i + 1).coerceAtMost(clean.lastIndex)
            clean[i] + (clean[j] - clean[i]) * (f - i).coerceIn(0f, 1f)
        }
        // Follow like an operator: stay still while the subject is near the middle, then move
        // smoothly and no faster than MAX_SPEED.
        val maxStep = MAX_SPEED * STEP_MS / 1000f
        val half = window / 2f
        var center = target[0].coerceIn(half, 1f - half)
        val out = ArrayList<Float>(n)
        var velocity = 0f
        for (k in 0 until n) {
            val off = target[k] - center
            val goal = if (abs(off) > DEAD_ZONE * window) target[k] - DEAD_ZONE * window * 0.5f * kotlin.math.sign(off) else center
            val want = (goal - center).coerceIn(-maxStep, maxStep)
            velocity += (want - velocity) * 0.35f
            center = (center + velocity).coerceIn(half, 1f - half)
            out += toPan(center, window)
        }
        return out
    }

    /** Pan (0..1) that puts the window's center at [center]. */
    fun toPan(center: Float, window: Float): Float =
        if (window >= 1f) 0.5f else ((center - window / 2f) / (1f - window)).coerceIn(0f, 1f)

    /** Weighted center (0..1) of the change between two small gray frames along one axis; NaN when little moved. */
    fun motionCenter(a: IntArray, b: IntArray, w: Int, h: Int, horizontal: Boolean, minShare: Float = 0.01f): Float {
        var sum = 0.0
        var weighted = 0.0
        for (y in 0 until h) for (x in 0 until w) {
            val d = abs(a[y * w + x] - b[y * w + x])
            if (d < 18) continue
            sum += d
            weighted += d * ((if (horizontal) x else y) + 0.5)
        }
        if (sum < minShare * 255.0 * w * h) return Float.NaN
        return (weighted / sum / (if (horizontal) w else h)).toFloat()
    }
}
