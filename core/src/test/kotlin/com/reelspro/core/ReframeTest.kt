package com.reelspro.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReframeTest {
    private val window = 0.316f // 9:16 out of 16:9

    @Test
    fun subjectOnTheRightIsFollowedAndKeptInView() {
        // 10 s, subject at 0.8 the whole time.
        val centers = FloatArray(20) { 0.8f }
        val path = ReframeMath.path(centers, 500, 10_000, window)
        assertEquals(41, path.size)
        val center = path.last() * (1 - window) + window / 2
        assertTrue(abs(center - 0.8f) < window / 2, "subject in view: $center")
    }

    @Test
    fun smallMovesDoNotShakeTheCamera() {
        val centers = FloatArray(40) { 0.5f + if (it % 2 == 0) 0.03f else -0.03f }
        val path = ReframeMath.path(centers, 500, 20_000, window)
        val spread = path.maxOrNull()!! - path.minOrNull()!!
        assertTrue(spread < 0.02f, "steady: $spread")
    }

    @Test
    fun movesAreLimitedInSpeedAndOneWrongDetectionIsIgnored() {
        val centers = FloatArray(20) { if (it < 10) 0.2f else 0.85f }
        centers[4] = 0.95f // a wrong detection
        val path = ReframeMath.path(centers, 500, 10_000, window)
        val centersOut = path.map { it * (1 - window) + window / 2 }
        for (k in 1 until centersOut.size) {
            assertTrue(abs(centersOut[k] - centersOut[k - 1]) <= ReframeMath.MAX_SPEED * 0.25f + 1e-4f, "step $k")
        }
        assertTrue(abs(centersOut[18] - centersOut[0]) < 0.05f, "ignored the single jump: ${centersOut.take(20)}")
        assertTrue(centersOut.last() > 0.65f, "moved to the right in the end: ${centersOut.last()}")
    }

    @Test
    fun unknownSamplesHoldAndPanInterpolates() {
        val centers = floatArrayOf(Float.NaN, Float.NaN, 0.3f, Float.NaN)
        val path = ReframeMath.path(centers, 500, 2_000, window)
        assertTrue(path.all { abs(it - path[0]) < 0.01f })
        assertEquals(0.5f, ReframeMath.panAt(emptyList(), 300, 0.5f))
        assertEquals(0.25f, ReframeMath.panAt(listOf(0f, 0.5f), 125, 0.5f), 1e-4f)
        assertTrue(ReframeMath.path(centers, 500, 2_000, 1f).isEmpty())
    }

    @Test
    fun motionCenterFindsTheMovingSide() {
        val w = 8; val h = 2
        val a = IntArray(w * h) { 100 }
        val b = a.copyOf().also { it[6] = 250; it[14] = 250 }
        assertEquals(6.5f / 8, ReframeMath.motionCenter(a, b, w, h, true), 1e-4f)
        assertTrue(ReframeMath.motionCenter(a, a, w, h, true).isNaN())
    }
}
