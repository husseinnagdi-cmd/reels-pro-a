package com.reelspro.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CaptionsTest {
    @Test
    fun cleanRemovesNotes() {
        assertEquals("hello there", CaptionMath.clean(" [Music] hello  (laughs) there "))
        assertEquals("مرحبا بيكم", CaptionMath.clean("مرحبا   بيكم"))
    }

    @Test
    fun chunkSplitsLongSegmentsByLength() {
        val seg = SpeechSegment(0, 9000, "one two three four five six seven eight nine ten eleven twelve")
        val lines = CaptionMath.chunk(listOf(seg))
        assertTrue(lines.all { it.text.split(' ').size <= CaptionMath.MAX_WORDS && it.text.length <= CaptionMath.MAX_CHARS })
        assertEquals(seg.text, lines.joinToString(" ") { it.text })
        assertEquals(0L, lines.first().startMs)
        assertEquals(9000L, lines.last().endMs)
        lines.zipWithNext().forEach { (a, b) -> assertEquals(a.endMs, b.startMs) }
    }

    @Test
    fun chunkSkipsEmptySegments() {
        assertTrue(CaptionMath.chunk(listOf(SpeechSegment(0, 1000, " [Music] "))).isEmpty())
    }

    @Test
    fun toTimelineFollowsTrimAndSpeed() {
        val a = Clip("a", "u", 4000, 1920, 1080)
        val b = Clip("b", "u2", 10000, 1920, 1080, trimStartMs = 2000, trimEndMs = 8000, speed = 2f)
        val t = Timeline(clips = listOf(a, b))
        val segs = listOf(
            SpeechSegment(1000, 1500, "before trim"),
            SpeechSegment(3000, 5000, "inside"),
            SpeechSegment(7000, 9000, "cut at end"),
        )
        val out = CaptionMath.toTimeline(t, 1, segs)
        assertEquals(listOf(SpeechSegment(4500, 5500, "inside"), SpeechSegment(6500, 7000, "cut at end")), out)
    }

    @Test
    fun setCaptionsReplacesOnlyCaptions() {
        var n = 0
        val t = Timeline(
            clips = listOf(Clip("a", "u", 10000, 1920, 1080)),
            texts = listOf(TextItem("title", "My title", 0, 2000)),
        )
        val one = TimelineOps.setCaptions(t, listOf(SpeechSegment(1000, 1200, "hi"), SpeechSegment(1100, 3000, "there")), CaptionStyle.BOX) { "c${n++}" }
        assertEquals(3, one.texts.size)
        val caps = one.texts.filter { it.caption }
        // Short caption is stretched to the minimum time but stops where the next starts.
        assertEquals(1100L, caps[0].endMs)
        assertEquals(CaptionStyle.BOX.background, caps[0].background)
        val two = TimelineOps.setCaptions(one, listOf(SpeechSegment(5000, 6000, "again")), CaptionStyle.YELLOW) { "d${n++}" }
        assertEquals(listOf("My title", "again"), two.texts.map { it.text })
        val restyled = TimelineOps.setCaptionStyle(two, CaptionStyle.PLAIN)
        assertEquals(CaptionStyle.PLAIN.color, restyled.texts[1].color)
        assertEquals(0xFFFFFFFF.toInt(), restyled.texts[0].color)
        assertEquals(1, TimelineOps.clearCaptions(two).texts.size)
    }

    @Test
    fun oldProjectJsonStillLoads() {
        // A phase 1 or 2 project saved before captions, rotation and sound tools existed.
        val json = """{"clips":[{"id":"a","uri":"u","durationMs":5000,"width":1920,"height":1080}],
            "texts":[{"id":"t","text":"hi","startMs":0,"endMs":1000}]}"""
        val t = Timeline.fromJson(json)
        assertEquals(1, t.clips.size)
        assertEquals(false, t.texts[0].caption)
        assertEquals(false, t.clips[0].enhanceVoice)
        assertEquals(5000L, t.totalMs)
    }

    @Test
    fun speechSpansFollowPausesAndStayShort() {
        // 20 ms windows: 2 s speech, 1 s pause, 30 s speech with a quieter dip at 20 s.
        val levels = (List(100) { 0.2f } + List(50) { 0.001f } + List(1500) { if (it in 840..850) 0.02f else 0.2f }).toFloatArray()
        val spans = CaptionMath.speechSpans(levels, 20)
        assertEquals(0L, spans[0].startMs)
        assertTrue(spans[0].endMs in 2_000L..2_200L, "${spans[0]}")
        assertTrue(spans.all { it.lengthMs <= CaptionMath.MAX_SPAN_MS }, "$spans")
        assertTrue(spans.drop(1).first().startMs in 2_800L..3_000L, "$spans")
        // The long stretch is cut at the dip (about 3 s + 16.8 s).
        assertTrue(spans.any { kotlin.math.abs(it.endMs - 19_800) <= 220 }, "$spans")
        assertEquals(33_000L, spans.last().endMs)
    }
}
