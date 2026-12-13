package com.reelspro.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CutTest {
    private var n = 0
    private val ids = { "n${n++}" }
    private fun video(id: String, ms: Long) = Clip(id, "content://$id", ms, 1920, 1080)

    @Test
    fun deleteInsideOneClipSplitsIt() {
        val t = Timeline(clips = listOf(video("a", 10_000)))
        val r = TimelineOps.deleteRange(t, 3_000, 5_000, ids)!!
        assertEquals(8_000L, r.timeline.totalMs)
        assertEquals(listOf(0L to 3_000L, 5_000L to 10_000L), r.timeline.clips.map { it.trimStartMs to it.trimEndMs })
        assertEquals(2_000L, r.removedMs)
    }

    @Test
    fun deleteAcrossClipsRemovesTheMiddleClip() {
        val t = Timeline(clips = listOf(video("a", 4_000), video("b", 3_000), video("c", 5_000)))
        // From 3 s (inside a) to 9 s (inside c): b goes entirely.
        val r = TimelineOps.deleteRange(t, 3_000, 9_000, ids)!!
        assertEquals(6_000L, r.timeline.totalMs)
        assertEquals(listOf("a", "c"), r.timeline.clips.map { it.id })
        assertEquals(2_000L, r.timeline.clips[1].trimStartMs)
    }

    @Test
    fun deleteBackwardsAndSliversAreTaken() {
        val t = Timeline(clips = listOf(video("a", 10_000)))
        // 100 ms would be left at the start: it goes too.
        val r = TimelineOps.deleteRange(t, 4_000, 100, ids)!!
        assertEquals(1, r.timeline.clips.size)
        assertEquals(4_000L, r.timeline.clips[0].trimStartMs)
    }

    @Test
    fun deletingEverythingIsRefused() {
        val t = Timeline(clips = listOf(video("a", 4_000), video("b", 3_000)))
        assertNull(TimelineOps.deleteRange(t, 0, 7_000, ids))
        assertNull(TimelineOps.deleteRange(t, 2_000, 2_010, ids))
    }

    @Test
    fun textsMoveAndTextsInsideTheCutGo() {
        val t = Timeline(
            clips = listOf(video("a", 10_000)),
            texts = listOf(
                TextItem(id = "in", text = "x", startMs = 3_500, endMs = 4_500),
                TextItem(id = "after", text = "y", startMs = 6_000, endMs = 7_000),
            ),
        )
        val r = TimelineOps.deleteRange(t, 3_000, 5_000, ids)!!
        assertEquals(listOf("after"), r.timeline.texts.map { it.id })
        assertEquals(4_000L, r.timeline.texts[0].startMs)
    }

    @Test
    fun speedIsRespected() {
        val t = Timeline(clips = listOf(video("a", 10_000).copy(speed = 2f)))
        // Timeline 1..2 s is source 2..4 s.
        val r = TimelineOps.deleteRange(t, 1_000, 2_000, ids)!!
        assertEquals(listOf(0L to 2_000L, 4_000L to 10_000L), r.timeline.clips.map { it.trimStartMs to it.trimEndMs })
        assertEquals(4_000L, r.timeline.totalMs)
    }

    @Test
    fun chosenSilenceCutsOnlyTheKeptOnes() {
        val t = Timeline(clips = listOf(video("a", 10_000), video("b", 6_000)))
        val found = TimelineOps.foundCuts(t, 0, listOf(MsRange(1_000, 2_000), MsRange(5_000, 6_000))) +
            TimelineOps.foundCuts(t, 1, listOf(MsRange(1_000, 3_000)))
        assertEquals(MsRange(11_000, 13_000), found[2].timeline)
        // The user restores the second cut.
        val chosen = found.filterIndexed { i, _ -> i != 1 }.groupBy({ it.clipIndex }, { it.source })
        val r = TimelineOps.cut(t, chosen, ids)!!
        assertEquals(3_000L, r.removedMs)
        assertEquals(13_000L, r.timeline.totalMs)
        assertEquals(4, r.timeline.clips.size)
    }

    @Test
    fun settingsShapeTheSilences() {
        // 20 ms windows: 1 s speech, 0.4 s pause, 1 s speech, 0.2 s breath inside a 2 s pause, 1 s speech.
        val parts = listOf(0.3f to 50, 0.001f to 20, 0.3f to 50, 0.001f to 40, 0.05f to 10, 0.001f to 50, 0.3f to 50)
        val levels = parts.flatMap { (v, n) -> List(n) { v } }.toFloatArray()
        val default = SilenceMath.silences(levels, 20, SilenceSettings())
        // The 0.4 s pause stays; the long pause is split by the breath (-26 dB is sound at -38).
        assertTrue(default.none { it.startMs in 1_000L..1_400L }, "$default")
        val breaths = SilenceMath.silences(levels, 20, SilenceSettings(minSoundMs = SilenceSettings.BREATHS_MS))
        assertEquals(1, breaths.size, "$breaths")
        assertEquals(MsRange(2_520, 4_280), breaths[0])
        val shortPauses = SilenceMath.silences(levels, 20, SilenceSettings(minSilenceMs = 300, paddingMs = 50, minSoundMs = SilenceSettings.BREATHS_MS))
        assertEquals(2, shortPauses.size, "$shortPauses")
        assertEquals(MsRange(1_050, 1_350), shortPauses[0])
    }
}
