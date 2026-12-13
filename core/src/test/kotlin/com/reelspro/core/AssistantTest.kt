package com.reelspro.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AssistantTest {
    private fun clip(id: String, ms: Long, w: Int = 1080, h: Int = 1920) = Clip(id, "u", ms, w, h)

    @Test
    fun aGoodReelScoresHighAndALongWideOneLow() {
        val good = Timeline(
            clips = List(6) { clip("c$it", 4_000) },
            texts = listOf(TextItem("t", "hook", 0, 2_000), TextItem("c", "words", 2_000, 4_000, caption = true)),
        )
        val r = ReelReviewer.review(good, 0.05f)
        assertEquals(100, r.score, "${r.checks}")
        val bad = Timeline(clips = listOf(clip("w", 180_000, 1920, 1080)), aspectId = AspectPreset.ORIGINAL.id)
        val b = ReelReviewer.review(bad, 0.5f)
        assertTrue(b.score < 20, "${b.score} ${b.checks}")
        assertTrue(b.checks.none { it.id == CheckId.VERTICAL && it.passed })
        assertTrue(ReelReviewer.review(bad, null).checks.none { it.id == CheckId.DEAD_AIR })
    }

    @Test
    fun keywordsSkipFillerWords() {
        val text = "النهارده هنتكلم عن الكورة المصرية. الكورة في مصر حاجة كبيرة، والكورة دي حياتنا يعني"
        val k = ContentIdeas.keywords(text)
        assertEquals("الكورة", k.first())
        assertTrue("يعني" !in k && "النهارده" !in k)
        assertEquals(listOf("#الكورة", "#reels"), ContentIdeas.hashtags(listOf("الكورة"), listOf("reels")))
        val t = ContentIdeas.titles(listOf("أهلا", "أحلى أهداف الأسبوع ده"), listOf("الكورة", "مصر"))
        assertEquals(listOf("أحلى أهداف الأسبوع ده", "الكورة مصر"), t)
    }
}
