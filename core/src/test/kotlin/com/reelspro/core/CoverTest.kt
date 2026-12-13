package com.reelspro.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CoverTest {
    private fun frame(w: Int, h: Int, f: (Int, Int) -> Int) = IntArray(w * h) { f(it % w, it / w) }

    @Test
    fun sharpLitFramesBeatDarkAndFlatOnes() {
        val w = 32; val h = 18
        val sharp = CoverMath.frameScore(frame(w, h) { x, y -> if ((x / 3 + y / 3) % 2 == 0) 40 else 210 }, w, h)
        val dark = CoverMath.frameScore(frame(w, h) { x, y -> if ((x / 3 + y / 3) % 2 == 0) 0 else 25 }, w, h)
        val flat = CoverMath.frameScore(frame(w, h) { _, _ -> 128 }, w, h)
        val blurry = CoverMath.frameScore(frame(w, h) { x, _ -> 60 + x * 4 }, w, h)
        assertTrue(sharp > dark && sharp > flat && sharp > blurry, "sharp $sharp dark $dark flat $flat blurry $blurry")
        assertTrue(flat < 0.35f)
    }

    @Test
    fun bestKeepsDistanceAndCropFollowsTheCenter() {
        assertEquals(listOf(1, 4), CoverMath.best(listOf(0.1f, 0.9f, 0.85f, 0.2f, 0.8f), 2))
        val r = CoverMath.crop(16f / 9f, CoverShape.REEL, 0.9f)
        assertEquals(1f - r.width, r.left, 1e-4f)
        assertTrue(r.width < 0.4f)
        val full = CoverMath.crop(16f / 9f, CoverShape.WIDE)
        assertEquals(1f, full.width, 1e-3f)
        assertEquals("الأهداف", CoverMath.keyWord("أجمل الأهداف اليوم"))
    }
}
