package com.reelspro.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HighlightsTest {
    /** 2 minutes at 500 ms steps: quiet talk at -30 dB, little motion. */
    private fun base(steps: Int = 240) = MomentSignals(500, FloatArray(steps) { -30f + (it % 3) }, FloatArray(steps) { 0.02f + (it % 2) * 0.005f })

    private fun MomentSignals.with(fromS: Double, toS: Double, db: Float, motion: Float? = null): MomentSignals {
        val l = loudnessDb.copyOf()
        val m = this.motion.copyOf()
        for (i in (fromS * 1000 / stepMs).toInt() until (toS * 1000 / stepMs).toInt()) {
            l[i] = db
            if (motion != null) m[i] = motion
        }
        return MomentSignals(stepMs, l, m)
    }

    @Test
    fun loudMomentIsTheBestHighlight() {
        val sig = base().with(60.0, 64.0, -8f)
        val h = HighlightMath.pick(sig, HighlightMode.GENERAL, 3)
        assertTrue(h.isNotEmpty())
        assertTrue(h[0].peakMs in 59_000..65_000, "peak ${h[0].peakMs}")
        assertEquals(1f, h[0].score)
        assertTrue(h[0].startMs <= 60_000 && h[0].endMs >= 64_000, "covers the moment: ${h[0]}")
    }

    @Test
    fun footballKeepsTheBuildUp() {
        val sig = base().with(80.0, 84.0, -5f)
        val g = HighlightMath.pick(sig, HighlightMode.GENERAL, 1)[0]
        val f = HighlightMath.pick(sig, HighlightMode.FOOTBALL, 1)[0]
        assertTrue(f.peakMs - f.startMs > g.peakMs - g.startMs, "football starts earlier before the roar")
        assertTrue(f.startMs <= 75_000, "build-up kept: $f")
    }

    @Test
    fun highlightsDoNotOverlapAndStayInside() {
        val sig = base().with(10.0, 12.0, -10f).with(50.0, 53.0, -8f, 0.3f).with(100.0, 102.0, -12f)
        val h = HighlightMath.pick(sig, HighlightMode.GENERAL, 5)
        assertTrue(h.size >= 3)
        val sorted = h.sortedBy { it.startMs }
        sorted.zipWithNext().forEach { (a, b) -> assertTrue(a.endMs <= b.startMs, "$a overlaps $b") }
        assertTrue(h.all { it.startMs >= 0 && it.endMs <= sig.durationMs })
        assertTrue(h.zipWithNext().all { (a, b) -> a.score >= b.score })
    }

    @Test
    fun weakMomentsAreLeftOut() {
        val sig = base().with(60.0, 64.0, -5f)
        val h = HighlightMath.pick(sig, HighlightMode.GENERAL, 10)
        assertTrue(h.size < 10, "only moments close to the best are kept: ${h.size}")
    }

    @Test
    fun shortVideoIsOneHighlight() {
        val sig = MomentSignals(500, FloatArray(10) { -20f }, FloatArray(10))
        assertEquals(listOf(Highlight(0, 5000, 1f, 2500)), HighlightMath.pick(sig, HighlightMode.GENERAL, 3))
    }

    @Test
    fun reelFitsTheTargetInTimeOrder() {
        val hs = listOf(
            Highlight(50_000, 58_000, 1f, 54_000),
            Highlight(10_000, 18_000, 0.8f, 14_000),
            Highlight(90_000, 98_000, 0.6f, 94_000),
        )
        val reel = HighlightMath.forReel(hs, 20_000)
        assertEquals(20_000L, reel.sumOf { it.lengthMs })
        assertEquals(listOf(10_000L, 50_000L, 92_000L), reel.map { it.startMs })
        // A piece shorter than the minimum is not added.
        assertEquals(2, HighlightMath.forReel(hs, 18_000).size)
    }

    @Test
    fun sceneCutsAreFound() {
        val m = FloatArray(100) { 0.02f }
        m[40] = 0.5f
        val sig = MomentSignals(500, FloatArray(100) { -30f }, m)
        assertEquals(listOf(40), HighlightMath.sceneCuts(sig))
    }

    @Test
    fun loudnessAndFrameHelpers() {
        val levels = FloatArray(50) { 0.1f }
        val steps = HighlightMath.loudnessSteps(levels, 20, 500, 2)
        assertEquals(-20f, steps[0], 0.01f)
        assertEquals(0.5f, HighlightMath.frameDifference(IntArray(4) { 0 }, IntArray(4) { if (it < 2) 255 else 0 }), 1e-6f)
    }

    @Test
    fun reelFillsUpWithWeakerMoments() {
        // One loud moment in a flat 60 s video: a 30 s reel still gets about 30 s.
        val loud = FloatArray(120) { -45f }
        for (i in 48..54) loud[i] = -10f
        val sig = MomentSignals(500, loud, FloatArray(120) { 0.01f })
        assertEquals(1, HighlightMath.pick(sig, HighlightMode.GENERAL, 20).size)
        val all = HighlightMath.pick(sig, HighlightMode.GENERAL, 20, minRelative = 0f)
        val reel = HighlightMath.forReel(all, 30_000)
        assertTrue(reel.sumOf { it.lengthMs } in 26_000..30_000, "reel ${reel.sumOf { it.lengthMs }}")
        assertTrue(reel.any { it.startMs <= 25_000 && it.endMs >= 27_000 }, "the loud moment is in: $reel")
    }
}
