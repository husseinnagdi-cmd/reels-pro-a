package com.reelspro.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TimelineTest {
    private var n = 0
    private val ids: () -> String = { "id${n++}" }

    private fun clip(id: String, ms: Long, speed: Float = 1f) =
        Clip(id = id, uri = "content://$id", durationMs = ms, width = 1920, height = 1080, speed = speed)

    private val two = Timeline(clips = listOf(clip("a", 4000), clip("b", 6000)))

    @Test
    fun totalAndStartsFollowSpeed() {
        val t = Timeline(clips = listOf(clip("a", 4000), clip("b", 6000, speed = 2f)))
        assertEquals(7000, t.totalMs)
        assertEquals(listOf(0L, 4000L), t.starts)
    }

    @Test
    fun locateMapsTimelineToSource() {
        val t = Timeline(clips = listOf(clip("a", 4000), clip("b", 6000, speed = 2f).copy(trimStartMs = 1000)))
        val loc = assertNotNull(t.locate(5000))
        assertEquals(1, loc.index)
        assertEquals(1000 + 1000 * 2, loc.sourceMs)
        assertEquals(5000, t.timelineTimeOf(1, loc.sourceMs))
        assertEquals(t.clips.lastIndex, t.locate(t.totalMs)!!.index)
    }

    @Test
    fun splitKeepsTotalLength() {
        val r = assertNotNull(TimelineOps.split(two, 5000, ids))
        assertEquals(3, r.timeline.clips.size)
        assertEquals(two.totalMs, r.timeline.totalMs)
        assertEquals(2, r.secondIndex)
        assertEquals(1000, r.timeline.clips[1].trimEndMs)
        assertEquals(1000, r.timeline.clips[2].trimStartMs)
    }

    @Test
    fun splitTooCloseToEdgeIsRefused() {
        assertNull(TimelineOps.split(two, 4050, ids))
        assertNull(TimelineOps.split(two, 3950, ids))
    }

    @Test
    fun deleteKeepsLastClipAndClampsTexts() {
        val withText = TimelineOps.addText(two, 8000, "hi", "t")
        val d = assertNotNull(TimelineOps.delete(withText, 1))
        assertEquals(4000, d.totalMs)
        assertTrue(d.texts.all { it.endMs <= 4000 && it.durationMs >= TimelineOps.MIN_TEXT_MS })
        assertNull(TimelineOps.delete(d, 0))
    }

    @Test
    fun moveAndDuplicate() {
        val (moved, idx) = TimelineOps.move(two, 0, 1)
        assertEquals(listOf("b", "a"), moved.clips.map { it.id })
        assertEquals(1, idx)
        val dup = TimelineOps.duplicate(two, 0, ids)
        assertEquals(3, dup.clips.size)
        assertEquals(dup.clips[0].uri, dup.clips[1].uri)
        assertEquals(14000, dup.totalMs)
    }

    @Test
    fun speedAndVolumeAreClamped() {
        assertEquals(10f, TimelineOps.setSpeed(two, 0, 50f).clips[0].speed)
        assertEquals(0.1f, TimelineOps.setSpeed(two, 0, 0f).clips[0].speed)
        assertEquals(2f, TimelineOps.setVolume(two, 0, 9f).clips[0].volume)
    }

    @Test
    fun trimUsesClampRules() {
        val t = TimelineOps.setTrim(two, 0, 3900, 4000, movedStart = true)
        assertEquals(3500, t.clips[0].trimStartMs)
        assertEquals(6500, t.totalMs)
    }

    @Test
    fun textWindowsArePerClip() {
        val t = two.copy(texts = listOf(TextItem("t", "x", startMs = 3000, endMs = 5000)))
        val w0 = t.textWindowsForClip(0).single()
        assertEquals(3000, w0.startMs); assertEquals(4000, w0.endMs)
        val w1 = t.textWindowsForClip(1).single()
        assertEquals(0, w1.startMs); assertEquals(1000, w1.endMs)
        assertEquals(1, t.textsAt(4500).size)
        assertEquals(0, t.textsAt(5000).size)
    }

    @Test
    fun addTextNearEndStillFits() {
        val t = TimelineOps.addText(two, 9990, "end", "t")
        val item = t.texts.single()
        assertEquals(10000, item.endMs)
        assertEquals(TimelineOps.DEFAULT_TEXT_MS, item.durationMs)
    }

    @Test
    fun jsonRoundTrip() {
        val t = TimelineOps.addText(two, 0, "مرحبا", "t").copy(
            logo = LogoItem("/x/logo.png", 400, 200, LogoCorner.BOTTOM_LEFT),
            color = ColorAdjust(filterId = "warm", contrast = 0.2f),
        )
        assertEquals(t, Timeline.fromJson(t.toJson()))
    }

    @Test
    fun originalRatioFollowsFirstClip() {
        val t = two.copy(aspectId = AspectPreset.ORIGINAL.id)
        assertEquals(16f / 9f, t.ratio, 1e-4f)
    }
}
