package com.reelspro.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/** Words heard between [startMs] and [endMs]. */
data class SpeechSegment(val startMs: Long, val endMs: Long, val text: String)

/** How captions look. Colors are ARGB. */
enum class CaptionStyle(val id: String, val color: Int, val background: Int) {
    /** White words on a dark box: readable on any video. */
    BOX("box", 0xFFFFFFFF.toInt(), 0x99000000.toInt()),
    YELLOW("yellow", 0xFFFFD60A.toInt(), 0x66000000),
    /** White words, no box. */
    PLAIN("plain", 0xFFFFFFFF.toInt(), 0x00000000);

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: BOX
    }
}

object CaptionMath {
    /** One caption line holds at most this many words... */
    const val MAX_WORDS = 6

    /** ...and this many characters, so it fits a 9:16 frame. */
    const val MAX_CHARS = 32

    /** Shortest time a caption stays on screen. */
    const val MIN_MS = 400L

    private val annotation = Regex("""\[[^\]]*]|\([^)]*\)|\*[^*]*\*""")
    private val spaces = Regex("""\s+""")

    /** Removes notes like "[Music]" or "(laughs)" that speech recognition adds, and extra spaces. */
    fun clean(text: String): String = text.replace(annotation, " ").replace(spaces, " ").trim()

    /** Splits recognised segments into short caption lines, sharing each segment's time by length. */
    fun chunk(segments: List<SpeechSegment>): List<SpeechSegment> {
        val out = mutableListOf<SpeechSegment>()
        for (seg in segments) {
            val words = clean(seg.text).split(' ').filter { it.isNotBlank() }
            if (words.isEmpty() || seg.endMs <= seg.startMs) continue
            val lines = mutableListOf<List<String>>()
            var line = mutableListOf<String>()
            var chars = 0
            for (w in words) {
                val add = if (line.isEmpty()) w.length else w.length + 1
                if (line.isNotEmpty() && (line.size >= MAX_WORDS || chars + add > MAX_CHARS)) {
                    lines += line
                    line = mutableListOf()
                    chars = 0
                }
                line += w
                chars += if (line.size == 1) w.length else w.length + 1
            }
            if (line.isNotEmpty()) lines += line
            val weights = lines.map { l -> l.sumOf { it.length } + l.size }
            val total = weights.sum().toDouble()
            val span = seg.endMs - seg.startMs
            var at = seg.startMs
            var acc = 0
            lines.forEachIndexed { i, l ->
                acc += weights[i]
                val end = if (i == lines.lastIndex) seg.endMs else seg.startMs + (span * acc / total).roundToLong()
                out += SpeechSegment(at, max(end, at + 1), l.joinToString(" "))
                at = end
            }
        }
        return out
    }

    /**
     * Moves segments heard in clip [index] (source ms of that clip's file) onto the timeline,
     * dropping what falls outside the clip's trim and following its speed.
     */
    fun toTimeline(t: Timeline, index: Int, segments: List<SpeechSegment>): List<SpeechSegment> {
        val c = t.clips.getOrNull(index) ?: return emptyList()
        val start = t.startOf(index)
        return segments.mapNotNull { s ->
            val a = max(s.startMs, c.trimStartMs)
            val b = min(s.endMs, c.trimEndMs)
            if (b <= a) return@mapNotNull null
            SpeechSegment(start + c.outputOffsetOf(a), start + c.outputOffsetOf(b), s.text)
        }
    }

    /** Captions in timeline order, each shown at least [MIN_MS] but never over the next one. */
    fun tidy(segments: List<SpeechSegment>, totalMs: Long): List<SpeechSegment> {
        val sorted = segments.sortedBy { it.startMs }
        return sorted.mapIndexedNotNull { i, s ->
            val next = sorted.getOrNull(i + 1)?.startMs ?: totalMs
            val start = s.startMs.coerceIn(0L, totalMs)
            val end = min(max(s.endMs, start + MIN_MS), next).coerceAtMost(totalMs)
            if (end - start < TimelineOps.MIN_TEXT_MS) null else s.copy(startMs = start, endMs = end)
        }
    }

    /** A recognizer gets at most this much sound at once. */
    const val MAX_SPAN_MS = 12_000L

    /** Shorter bits of sound are clicks, not words. */
    const val MIN_SPAN_MS = 300L

    /**
     * Stretches with speech, in ms from the start of [levels] (RMS windows of [windowMs]), cut at
     * pauses and then at the quietest moment so none is longer than [maxMs]. Each one is sent to
     * speech recognition on its own and its words are timed inside it.
     */
    fun speechSpans(levels: FloatArray, windowMs: Int, maxMs: Long = MAX_SPAN_MS): List<MsRange> {
        if (levels.isEmpty()) return emptyList()
        val total = levels.size.toLong() * windowMs
        val pauses = SilenceMath.silences(
            levels, windowMs,
            SilenceSettings(thresholdDb = -42f, minSilenceMs = 350L, paddingMs = 120L, minSoundMs = 150L),
        )
        val out = mutableListOf<MsRange>()
        for (span in SilenceMath.keep(MsRange(0, total), pauses)) {
            var s = span.startMs
            while (span.endMs - s > maxMs) {
                // Cut at the quietest window in the second half of the allowed length.
                val from = ((s + maxMs / 2) / windowMs).toInt()
                val to = (((s + maxMs) / windowMs).toInt()).coerceAtMost(levels.size - 1)
                var q = from
                for (i in from..to) if (levels[i] < levels[q]) q = i
                val cut = q.toLong() * windowMs
                out += MsRange(s, cut)
                s = cut
            }
            out += MsRange(s, span.endMs)
        }
        return out.filter { it.lengthMs >= MIN_SPAN_MS }
    }
}
