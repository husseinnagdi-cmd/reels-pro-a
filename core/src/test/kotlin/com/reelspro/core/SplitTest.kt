package com.reelspro.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SplitTest {
    private fun clip(id: String, ms: Long) = Clip(id, "u$id", ms, 1920, 1080)
    private val talk = Timeline(clips = listOf(clip("talk", 20_000)))

    @Test
    fun lowerTrackHasGapsAndIsCutAtTheEnd() {
        var t = SplitMath.add(talk, clip("m1", 5_000), 2_000)
        t = SplitMath.add(t, clip("m2", 10_000), 15_000)
        assertEquals(true, t.split.enabled)
        val segs = SplitMath.segments(t.lower, t.totalMs)
        assertEquals(listOf(-1 to 2_000L, 0 to 5_000L, -1 to 8_000L, 1 to 5_000L), segs.map { it.index to it.lengthMs })
        assertEquals(20_000L, segs.last().endMs)
        assertEquals(0 to 1_000L, SplitMath.lowerAt(t, 3_000))
        assertNull(SplitMath.lowerAt(t, 10_000))
    }

    @Test
    fun overlapsFollowOnAndSliversAreClosed() {
        var t = SplitMath.add(talk, clip("m1", 5_000), 0)
        t = SplitMath.add(t, clip("m2", 3_000), 4_000) // overlaps: starts at 5 s
        t = SplitMath.add(t, clip("m3", 2_000), 8_050) // 50 ms after m2: starts at 8 s
        val segs = SplitMath.segments(t.lower, t.totalMs)
        assertEquals(listOf(0L, 5_000L, 8_000L, 10_000L), segs.map { it.startMs })
        assertEquals(-1, segs.last().index)
    }

    @Test
    fun cuttingTheMainTrackMovesLowerClipsAndDrawings() {
        var t = SplitMath.add(talk, clip("m1", 3_000), 10_000)
        t = t.copy(drawings = listOf(Drawing("d", "arrow", 0f, 0f, 1f, 1f, 10_000, 12_000)))
        var n = 0
        val r = TimelineOps.deleteRange(t, 2_000, 6_000) { "x${n++}" }!!.timeline
        assertEquals(6_000L, r.lower.single().atMs)
        assertEquals(6_000L, r.drawings.single().startMs)
        assertEquals(1000, SplitMath.topHeight(2000, 0.5f))
    }
}
