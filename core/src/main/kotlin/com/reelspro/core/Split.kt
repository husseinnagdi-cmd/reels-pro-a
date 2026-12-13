package com.reelspro.core

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min

/** Split screen settings: [divider] is the share of the height the top (main) half gets. */
@Serializable
data class SplitLayout(
    val enabled: Boolean = false,
    val divider: Float = 0.5f,
    val topPan: Float = 0.5f,
    val bottomPan: Float = 0.5f,
    val topZoom: Float = 1f,
    val bottomZoom: Float = 1f,
    /** Sound of the lower clips (0 = only the talking clip is heard). */
    val lowerVolume: Float = 0f,
) {
    companion object {
        const val MIN_DIVIDER = 0.3f
        const val MAX_DIVIDER = 0.7f
        const val MAX_ZOOM = 3f
    }
}

/** A clip of the lower track, starting at [atMs] on the timeline. */
@Serializable
data class LowerClip(val clip: Clip, val atMs: Long) {
    val endMs: Long get() = atMs + clip.outputMs
}

enum class DrawKind(val id: String) { ARROW("arrow"), CIRCLE("circle"), LINE("line");
    companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } ?: ARROW }
}

/**
 * A shape drawn over the picture for tactics: from (x1, y1) to (x2, y2), normalized to the area
 * it is drawn on (the lower half in split screen, else the whole frame), shown [startMs]..[endMs].
 */
@Serializable
data class Drawing(
    val id: String,
    val kindId: String,
    val x1: Float, val y1: Float, val x2: Float, val y2: Float,
    val startMs: Long, val endMs: Long,
    val color: Int = YELLOW,
) {
    val kind: DrawKind get() = DrawKind.of(kindId)
    fun isVisibleAt(ms: Long) = ms in startMs until endMs

    companion object {
        const val YELLOW = 0xFFFFD400.toInt()
        /** Colors offered for drawings: yellow, white, red, cyan. */
        val COLORS = listOf(YELLOW, 0xFFFFFFFF.toInt(), 0xFFFF3B30.toInt(), 0xFF00E5FF.toInt())
    }
}

/** One stretch of the lower track: a clip, or a gap (black) when [index] is -1. */
data class LowerSegment(val index: Int, val startMs: Long, val lengthMs: Long) {
    val endMs: Long get() = startMs + lengthMs
    val isGap: Boolean get() = index < 0
}

object SplitMath {
    const val MIN_PIECE_MS = 100L

    /** Height of the top half in pixels (even), for an output [height]. */
    fun topHeight(height: Int, divider: Float): Int {
        val d = divider.coerceIn(SplitLayout.MIN_DIVIDER, SplitLayout.MAX_DIVIDER)
        return ((height * d / 2f).toInt() * 2).coerceIn(2, height - 2)
    }

    /**
     * The lower track from 0 to [totalMs]: clips in time order, each starting where it was put
     * (or right after the one before when they overlap), gaps in between, cut at the end.
     */
    fun segments(lower: List<LowerClip>, totalMs: Long): List<LowerSegment> {
        val out = ArrayList<LowerSegment>()
        var t = 0L
        for ((i, l) in lower.withIndex().sortedBy { it.value.atMs }) {
            var start = max(t, l.atMs)
            if (start >= totalMs) continue
            if (start - t in 1 until MIN_PIECE_MS) start = t // no slivers of black
            val len = min(l.clip.outputMs, totalMs - start)
            if (len < MIN_PIECE_MS) continue
            if (start > t) out += LowerSegment(-1, t, start - t)
            out += LowerSegment(i, start, len)
            t = start + len
        }
        if (totalMs > t) {
            if (totalMs - t >= MIN_PIECE_MS || out.isEmpty()) out += LowerSegment(-1, t, totalMs - t)
            else out[out.lastIndex] = out.last().let { it.copy(lengthMs = it.lengthMs + (totalMs - t)) }
        }
        return out
    }

    /** Which lower clip shows at [timeMs] and where in its source, or null for a gap. */
    fun lowerAt(t: Timeline, timeMs: Long): Pair<Int, Long>? {
        val seg = segments(t.lower, t.totalMs).firstOrNull { timeMs >= it.startMs && timeMs < it.endMs } ?: return null
        if (seg.isGap) return null
        val c = t.lower[seg.index].clip
        val src = c.trimStartMs + ((timeMs - seg.startMs) * c.speed).toLong()
        return seg.index to src.coerceIn(c.trimStartMs, c.trimEndMs)
    }

    fun add(t: Timeline, clip: Clip, atMs: Long): Timeline =
        normalize(t.copy(lower = t.lower + LowerClip(clip, atMs.coerceIn(0L, max(0L, t.totalMs - MIN_PIECE_MS))),
            split = t.split.copy(enabled = true)))

    fun move(t: Timeline, index: Int, atMs: Long): Timeline =
        normalize(t.copy(lower = t.lower.mapIndexed { i, l -> if (i == index) l.copy(atMs = max(0L, atMs)) else l }))

    fun remove(t: Timeline, index: Int): Timeline = t.copy(lower = t.lower.filterIndexed { i, _ -> i != index })

    fun normalize(t: Timeline): Timeline {
        val total = t.totalMs
        val s = t.split
        val split = s.copy(
            divider = s.divider.coerceIn(SplitLayout.MIN_DIVIDER, SplitLayout.MAX_DIVIDER),
            topPan = s.topPan.coerceIn(0f, 1f), bottomPan = s.bottomPan.coerceIn(0f, 1f),
            topZoom = s.topZoom.coerceIn(1f, SplitLayout.MAX_ZOOM), bottomZoom = s.bottomZoom.coerceIn(1f, SplitLayout.MAX_ZOOM),
            lowerVolume = s.lowerVolume.coerceIn(0f, 1f),
        )
        val lower = t.lower.filter { it.atMs < total }.sortedBy { it.atMs }
        val drawings = t.drawings.mapNotNull { d ->
            val st = d.startMs.coerceIn(0L, total)
            val en = d.endMs.coerceIn(0L, total)
            if (en - st < MIN_PIECE_MS) null else d.copy(startMs = st, endMs = en)
        }
        return t.copy(split = split, lower = lower, drawings = drawings)
    }
}
