package com.reelspro.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TemplatesTest {
    private var n = 0
    private val id = { "t${n++}" }
    private val words = TemplateWords("Title", "Before", "After")
    private fun video(ms: Long) = Clip("v$ms", "u", ms, 1920, 1080)
    private val photo = Clip("p", "img", Clip.IMAGE_MAX_MS, 1080, 1080, trimEndMs = Clip.IMAGE_DEFAULT_MS, kindId = Clip.KIND_IMAGE)

    @Test
    fun fastCutsAreShortAndCapped() {
        val t = TemplateMath.apply(ReelTemplate.FAST_CUTS, List(12) { video(20_000L + it) }, words, id)!!
        assertTrue(t.clips.all { it.outputMs <= TemplateMath.FAST_PIECE_MS })
        assertTrue(t.totalMs <= TemplateMath.FAST_MAX_MS, "${t.totalMs}")
        assertEquals("9:16", t.aspectId)
        assertEquals(t.clips.size, t.clips.map { it.id }.toSet().size)
    }

    @Test
    fun slideshowAndListTimeEveryItem() {
        val s = TemplateMath.apply(ReelTemplate.SLIDESHOW, listOf(video(10_000), photo), words, id)!!
        assertEquals(listOf(3_000L, 3_000L), s.clips.map { it.outputMs })
        assertTrue(s.clips[1].kenBurns)
        assertEquals(3_500L, s.clips[0].trimStartMs)
        val l = TemplateMath.apply(ReelTemplate.TOP_LIST, listOf(video(10_000), video(4_000), photo), words, id)!!
        assertEquals(listOf("#3", "#2", "#1", "Title"), l.texts.map { it.text })
        assertEquals(l.starts[2], l.texts[2].startMs)
    }

    @Test
    fun beforeAfterNeedsTwoAndIntroHasATitle() {
        assertNull(TemplateMath.apply(ReelTemplate.BEFORE_AFTER, listOf(photo), words, id))
        val b = TemplateMath.apply(ReelTemplate.BEFORE_AFTER, listOf(photo, video(8_000)), words, id)!!
        assertEquals(listOf("Before", "After"), b.texts.map { it.text })
        assertEquals(b.starts[1], b.texts[1].startMs)
        val i = TemplateMath.apply(ReelTemplate.TITLE_INTRO, listOf(video(8_000)), words.copy(title = ""), id)!!
        assertTrue(i.texts.isEmpty())
        assertEquals(8_000L, i.totalMs)
    }
}
