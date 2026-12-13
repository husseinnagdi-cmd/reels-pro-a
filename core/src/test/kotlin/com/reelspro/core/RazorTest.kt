package com.reelspro.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RazorTest {
    private var n = 0
    private val ids = { "id${n++}" }
    private fun video(id: String, ms: Long, uri: String = "u-$id") = Clip(id, uri, ms, 1920, 1080)

    @Test
    fun aRepeatedSentenceIsCutToTheFrame() {
        val t = Timeline(clips = listOf(video("a", 10_000)))
        // 4.233 s to 5.467 s: kept exactly, no rounding to half seconds.
        val r = TimelineOps.deleteRange(t, 4_233, 5_467, ids)!!
        assertEquals(listOf(0L to 4_233L, 5_467L to 10_000L), r.timeline.clips.map { it.trimStartMs to it.trimEndMs })
        assertEquals(10_000L - 1_234L, r.timeline.totalMs)
    }

    @Test
    fun cutsCloseToAClipEdgeKeepWhatIsLeft() {
        val t = Timeline(clips = listOf(video("a", 3_000), video("b", 3_000)))
        // 150 ms before the end of a and 150 ms into b are kept (more than 3 frames).
        val r = TimelineOps.deleteRange(t, 2_000, 2_850, ids)!!
        assertEquals(listOf(0L to 2_000L, 2_850L to 3_000L, 0L to 3_000L), r.timeline.clips.map { it.trimStartMs to it.trimEndMs })
        val r2 = TimelineOps.deleteRange(t, 3_150, 4_000, ids)!!
        assertEquals(listOf(0L to 3_000L, 0L to 150L, 1_000L to 3_000L), r2.timeline.clips.map { it.trimStartMs to it.trimEndMs })
    }

    @Test
    fun oneFrameCanBeCutButLessIsNot() {
        val t = Timeline(clips = listOf(video("a", 10_000)))
        assertEquals(9_967L, TimelineOps.deleteRange(t, 5_000, 5_033, ids)!!.timeline.totalMs)
        assertNull(TimelineOps.deleteRange(t, 5_000, 5_020, ids))
    }

    @Test
    fun framesStepAndSnap() {
        assertEquals(1_033L, RazorMath.step(1_000, 1, 30f, 10_000))
        assertEquals(967L, RazorMath.step(1_000, -1, 30f, 10_000))
        assertEquals(1_040L, RazorMath.step(1_000, 1, 25f, 10_000))
        assertEquals(0L, RazorMath.step(10, -3, 30f, 10_000))
        assertEquals(10_000L, RazorMath.step(9_990, 3, 30f, 10_000))
        assertEquals(1_033L, RazorMath.snap(1_030, 30f))
        // Unknown frame rate falls back to 30.
        assertEquals(1_033L, RazorMath.step(1_000, 1, 0f, 10_000))
    }

    @Test
    fun zoomStaysInItsLimits() {
        assertEquals(3_000L, RazorMath.zoom(6_000, 2f, 60_000))
        assertEquals(RazorMath.MIN_SPAN_MS, RazorMath.zoom(1_500, 4f, 60_000))
        assertEquals(RazorMath.MAX_SPAN_MS, RazorMath.zoom(40_000, 0.2f, 120_000))
        // A short video is never shown wider than itself.
        assertEquals(5_000L, RazorMath.zoom(4_000, 0.5f, 5_000))
    }

    @Test
    fun theWaveFollowsTrimAndSpeedAcrossClips() {
        // Source a: loud from 1 s to 2 s (100 ms windows). b: loud everywhere at half level.
        val a = FloatArray(30) { if (it in 10 until 20) 1f else 0f }
        val b = FloatArray(30) { 0.5f }
        val t = Timeline(
            clips = listOf(
                video("a", 3_000).copy(trimStartMs = 1_000, trimEndMs = 3_000),
                video("b", 3_000).copy(speed = 2f),
            )
        )
        // Timeline: 0..2 s is a's 1..3 s (loud then quiet), 2..3.5 s is b at double speed.
        val w = RazorMath.wave(t, mapOf("u-a" to a, "u-b" to b), 100, 0, 4_000, 8)
        assertArrayEquals(floatArrayOf(1f, 1f, 0f, 0f, 0.5f, 0.5f, 0.5f, 0f), w, 0.001f)
    }

    @Test
    fun missingLevelsAndVolumeAreRespected() {
        val t = Timeline(clips = listOf(video("a", 2_000).copy(volume = 0.5f), video("b", 2_000)))
        val w = RazorMath.wave(t, mapOf("u-a" to FloatArray(20) { 1f }), 100, 0, 4_000, 4)
        assertArrayEquals(floatArrayOf(0.5f, 0.5f, 0f, 0f), w, 0.001f)
        assertTrue(RazorMath.wave(t, emptyMap(), 100, 0, 4_000, 0).isEmpty())
    }
}
