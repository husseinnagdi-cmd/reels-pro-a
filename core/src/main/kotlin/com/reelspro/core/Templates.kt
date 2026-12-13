package com.reelspro.core

import kotlin.math.max
import kotlin.math.min

/** Ready-made reel recipes: they cut, order and decorate the picked videos and photos. */
enum class ReelTemplate(val id: String) {
    /** Short punchy cuts (about 1.2 s each) with zoom hits; up to 30 s. */
    FAST_CUTS("fast_cuts"),
    /** Each item about 3 s, slow zoom on photos, fades between. */
    SLIDESHOW("slideshow"),
    /** A big title over the first seconds, then the clips as they are. */
    TITLE_INTRO("title_intro"),
    /** Two items, "before" and "after" written on them. */
    BEFORE_AFTER("before_after"),
    /** Numbered countdown: #N … #1, up to 5 s per item. */
    TOP_LIST("top_list");

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: FAST_CUTS
    }
}

/** Words the templates write; the app passes them in the user's language. */
data class TemplateWords(val title: String, val before: String, val after: String)

object TemplateMath {
    const val FAST_PIECE_MS = 1_200L
    const val FAST_MAX_MS = 30_000L
    const val SLIDE_MS = 3_000L
    const val LIST_ITEM_MS = 5_000L
    const val BEFORE_AFTER_MS = 3_500L

    /** Smallest number of items the template needs. */
    fun minItems(t: ReelTemplate): Int = if (t == ReelTemplate.BEFORE_AFTER) 2 else 1

    /** Builds the timeline; clips get ids from [newId]. Null when there are too few items. */
    fun apply(template: ReelTemplate, items: List<Clip>, words: TemplateWords, newId: () -> String): Timeline? {
        if (items.size < minItems(template)) return null
        val clips = when (template) {
            ReelTemplate.FAST_CUTS -> fastCuts(items, newId)
            ReelTemplate.SLIDESHOW -> items.mapIndexed { i, c ->
                piece(c, SLIDE_MS, newId()).copy(
                    kenBurns = c.isImage,
                    transitionOut = if (i == items.lastIndex) Transition() else Transition(TransitionKind.FADE_BLACK.id, 500),
                )
            }
            ReelTemplate.TITLE_INTRO -> items.mapIndexed { i, c ->
                c.copy(id = newId(), transitionOut = if (i == items.lastIndex) Transition() else Transition(TransitionKind.ZOOM.id, 400))
            }
            ReelTemplate.BEFORE_AFTER -> items.take(2).mapIndexed { i, c ->
                piece(c, BEFORE_AFTER_MS, newId()).copy(transitionOut = if (i == 0) Transition(TransitionKind.FADE_WHITE.id, 400) else Transition())
            }
            ReelTemplate.TOP_LIST -> items.mapIndexed { i, c ->
                piece(c, LIST_ITEM_MS, newId()).copy(
                    transitionOut = if (i == items.lastIndex) Transition() else Transition(TransitionKind.FADE_BLACK.id, 400),
                )
            }
        }
        val t = Timeline(clips = clips, aspectId = AspectPreset.PORTRAIT_9_16.id, modeId = FrameMode.CROP.id)
        val starts = t.starts
        val texts = when (template) {
            ReelTemplate.TITLE_INTRO -> listOf(
                TextItem(newId(), words.title, 0L, min(2_500L, t.totalMs), y = 0.22f, size = 0.07f, background = 0xCC7C4DFF.toInt()),
            )
            ReelTemplate.BEFORE_AFTER -> listOf(
                TextItem(newId(), words.before, starts[0], starts[0] + clips[0].outputMs, y = 0.12f, size = 0.065f, background = 0x99000000.toInt()),
                TextItem(newId(), words.after, starts[1], starts[1] + clips[1].outputMs, y = 0.12f, size = 0.065f, background = 0xCC7C4DFF.toInt()),
            )
            ReelTemplate.TOP_LIST -> clips.indices.map { i ->
                TextItem(newId(), "#${clips.size - i}", starts[i], starts[i] + min(2_000L, clips[i].outputMs),
                    y = 0.15f, size = 0.09f, color = 0xFFFFD400.toInt())
            } + if (words.title.isNotBlank()) listOf(
                TextItem(newId(), words.title, 0L, min(2_000L, t.totalMs), y = 0.5f, size = 0.06f, background = 0xCC000000.toInt()),
            ) else emptyList()
            ReelTemplate.FAST_CUTS, ReelTemplate.SLIDESHOW -> if (words.title.isNotBlank()) listOf(
                TextItem(newId(), words.title, 0L, min(2_000L, t.totalMs), y = 0.5f, size = 0.07f, background = 0xCC000000.toInt()),
            ) else emptyList()
        }
        return t.copy(texts = texts.filter { it.text.isNotBlank() && it.endMs > it.startMs })
    }

    /** About [lengthMs] from the middle of a video, or a photo shown for [lengthMs]. */
    private fun piece(c: Clip, lengthMs: Long, id: String): Clip {
        if (c.isImage) return c.copy(id = id, trimStartMs = 0L, trimEndMs = lengthMs)
        val len = c.trimEndMs - c.trimStartMs
        if (len <= lengthMs) return c.copy(id = id)
        val start = c.trimStartMs + (len - lengthMs) / 2
        return c.copy(id = id, trimStartMs = start, trimEndMs = start + lengthMs)
    }

    /** Videos give up to 3 short pieces spread over them, photos one; all within [FAST_MAX_MS]. */
    private fun fastCuts(items: List<Clip>, newId: () -> String): List<Clip> {
        val out = ArrayList<Clip>()
        for (c in items) {
            val len = c.trimEndMs - c.trimStartMs
            val n = if (c.isImage) 1 else min(3, max(1, (len / (FAST_PIECE_MS * 3)).toInt()))
            for (k in 0 until n) {
                if (c.isImage) { out += c.copy(id = newId(), trimStartMs = 0L, trimEndMs = 1_000L); continue }
                val piece = min(FAST_PIECE_MS, len)
                val start = c.trimStartMs + (len - piece) * (2 * k + 1) / (2 * n)
                out += c.copy(id = newId(), trimStartMs = start, trimEndMs = start + piece)
            }
        }
        var total = 0L
        val kept = out.takeWhile { total += it.outputMs; total <= FAST_MAX_MS }.ifEmpty { out.take(1) }
        return kept.mapIndexed { i, c ->
            c.copy(transitionOut = if (i == kept.lastIndex || i % 3 != 2) Transition() else Transition(TransitionKind.ZOOM.id, 300))
        }
    }
}
