package com.reelspro.core

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min

/** How one clip hands over to the next. */
enum class TransitionKind(val id: String) {
    NONE("none"),
    /** Picture and sound fade out to black, then the next clip fades in. */
    FADE_BLACK("fade_black"),
    /** Same through white (a "flash"). */
    FADE_WHITE("fade_white"),
    /** Quick push-in at the end of a clip and pull-out at the start of the next. */
    ZOOM("zoom");

    companion object {
        fun fromId(id: String?): TransitionKind = entries.firstOrNull { it.id == id } ?: NONE
    }
}

@Serializable
data class Transition(val kindId: String = TransitionKind.NONE.id, val durationMs: Long = 600L) {
    val kind: TransitionKind get() = TransitionKind.fromId(kindId)

    companion object {
        const val MIN_MS = 200L
        const val MAX_MS = 2000L
    }
}

/**
 * Picture state of a clip at one moment: how much to fade (and to which color) and how much to
 * zoom. Used both by the preview and by the export, so they match.
 */
data class ClipFx(
    /** 0 = no fade, 1 = fully covered by [fadeWhite] ? white : black. */
    val fade: Float = 0f,
    val fadeWhite: Boolean = false,
    /** Scale around the frame center, >= 1. */
    val scale: Float = 1f,
    /** Sound level from transitions, 0..1 (the clip's own volume is separate). */
    val gain: Float = 1f,
) {
    /** Color transform for the fade, applied after any color filter. */
    fun fadeTransform(): ColorTransform? {
        if (fade <= 0f) return null
        val k = 1f - fade.coerceIn(0f, 1f)
        val o = if (fadeWhite) fade.coerceIn(0f, 1f) else 0f
        return ColorTransform(floatArrayOf(k, 0f, 0f, o, 0f, k, 0f, o, 0f, 0f, k, o))
    }
}

object EffectMath {
    const val KEN_BURNS_ZOOM = 0.15f
    const val ZOOM_TRANSITION = 0.35f

    /** True when nothing about this clip changes over time, so a fixed effect is enough. */
    fun isStatic(t: Timeline, index: Int): Boolean {
        val c = t.clips.getOrNull(index) ?: return true
        val incoming = t.clips.getOrNull(index - 1)?.transitionOut?.kind ?: TransitionKind.NONE
        val outgoing = if (index < t.clips.lastIndex) c.transitionOut.kind else TransitionKind.NONE
        return !c.kenBurns && incoming == TransitionKind.NONE && outgoing == TransitionKind.NONE
    }

    /** Half the transition length, limited so the two halves of a short clip never overlap. */
    private fun half(transition: Transition, a: Clip, b: Clip): Long =
        min(transition.durationMs / 2, min(a.outputMs, b.outputMs) / 2)

    /** Effect state of clip [index] at [localMs] of its own output time (0 = its first frame). */
    fun clipFx(t: Timeline, index: Int, localMs: Long): ClipFx {
        val c = t.clips.getOrNull(index) ?: return ClipFx()
        val len = c.outputMs
        val local = localMs.coerceIn(0L, len)
        var fade = 0f
        var white = false
        var scale = c.zoom.coerceIn(1f, Clip.MAX_ZOOM)
        var gain = 1f

        if (c.kenBurns && len > 0) scale *= 1f + KEN_BURNS_ZOOM * local / len.toFloat()

        val prev = t.clips.getOrNull(index - 1)
        if (prev != null) {
            val tr = prev.transitionOut
            val h = half(tr, prev, c)
            if (tr.kind != TransitionKind.NONE && h > 0 && local < h) {
                val p = 1f - local / h.toFloat() // 1 at the cut, 0 when the transition ends
                when (tr.kind) {
                    TransitionKind.FADE_BLACK, TransitionKind.FADE_WHITE -> {
                        fade = max(fade, p); white = tr.kind == TransitionKind.FADE_WHITE; gain = min(gain, 1f - p)
                    }
                    TransitionKind.ZOOM -> scale *= 1f + ZOOM_TRANSITION * p * p
                    TransitionKind.NONE -> Unit
                }
            }
        }
        val next = t.clips.getOrNull(index + 1)
        if (next != null) {
            val tr = c.transitionOut
            val h = half(tr, c, next)
            if (tr.kind != TransitionKind.NONE && h > 0 && local > len - h) {
                val p = (local - (len - h)) / h.toFloat() // 0 when it starts, 1 at the cut
                when (tr.kind) {
                    TransitionKind.FADE_BLACK, TransitionKind.FADE_WHITE -> {
                        if (p > fade) { fade = p; white = tr.kind == TransitionKind.FADE_WHITE }
                        gain = min(gain, 1f - p)
                    }
                    TransitionKind.ZOOM -> scale *= 1f + ZOOM_TRANSITION * p * p
                    TransitionKind.NONE -> Unit
                }
            }
        }
        return ClipFx(fade.coerceIn(0f, 1f), white, scale, gain.coerceIn(0f, 1f))
    }

    /** Effect state at a timeline time (for the preview). */
    fun at(t: Timeline, timeMs: Long): ClipFx {
        val loc = t.locate(timeMs) ?: return ClipFx()
        return clipFx(t, loc.index, loc.offsetMs)
    }
}

enum class AudioKind(val id: String) {
    MUSIC("music"),
    VOICE("voice");

    companion object {
        fun fromId(id: String?): AudioKind = entries.firstOrNull { it.id == id } ?: MUSIC
    }
}

/** Music or a voice-over placed on the timeline. Times: [startMs] is timeline time, trims are source time. */
@Serializable
data class AudioItem(
    val id: String,
    val uri: String,
    val kindId: String = AudioKind.MUSIC.id,
    val name: String = "",
    val durationMs: Long,
    val startMs: Long = 0L,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = durationMs,
    val volume: Float = 1f,
    /** Repeat until the video ends. */
    val loop: Boolean = false,
    /** Fade in at the start and out at the end. */
    val fadeMs: Long = 0L,
) {
    val kind: AudioKind get() = AudioKind.fromId(kindId)
    val trimmedMs: Long get() = trimEndMs - trimStartMs

    /** Where this item actually plays, cut to the video's length. */
    fun segments(totalMs: Long): List<AudioSegment> {
        val piece = trimmedMs
        if (piece <= 0L || startMs >= totalMs) return emptyList()
        val out = mutableListOf<AudioSegment>()
        var at = startMs
        do {
            val len = min(piece, totalMs - at)
            if (len <= 0L) break
            out += AudioSegment(sourceStartMs = trimStartMs, sourceEndMs = trimStartMs + len, timelineStartMs = at)
            at += len
        } while (loop && at < totalMs && out.size < MAX_LOOPS)
        return out
    }

    /** End of the last segment in timeline time. */
    fun endMs(totalMs: Long): Long = segments(totalMs).lastOrNull()?.let { it.timelineStartMs + it.lengthMs } ?: startMs

    /** Level from the fades at a timeline time, 0..1 (volume not included). */
    fun fadeGainAt(timeMs: Long, totalMs: Long): Float {
        if (fadeMs <= 0L) return 1f
        val end = endMs(totalMs)
        val fromStart = (timeMs - startMs).toFloat()
        val toEnd = (end - timeMs).toFloat()
        val f = fadeMs.toFloat()
        return min(1f, min(fromStart / f, toEnd / f)).coerceIn(0f, 1f)
    }

    /** Source position playing at a timeline time, or null when silent there. */
    fun sourceAt(timeMs: Long, totalMs: Long): Long? {
        val seg = segments(totalMs).firstOrNull { timeMs >= it.timelineStartMs && timeMs < it.timelineStartMs + it.lengthMs }
            ?: return null
        return seg.sourceStartMs + (timeMs - seg.timelineStartMs)
    }

    companion object {
        const val MAX_LOOPS = 500
        const val MAX_FADE_MS = 5000L
    }
}

data class AudioSegment(val sourceStartMs: Long, val sourceEndMs: Long, val timelineStartMs: Long) {
    val lengthMs: Long get() = sourceEndMs - sourceStartMs
}
