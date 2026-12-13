package com.reelspro.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * One video clip on the main track. Times are in source milliseconds except where a name says
 * "output": output time is what the viewer sees after the speed change.
 */
@Serializable
data class Clip(
    val id: String,
    val uri: String,
    val durationMs: Long,
    /** Displayed size (rotation already applied). */
    val width: Int,
    val height: Int,
    val hasAudio: Boolean = true,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = durationMs,
    val speed: Float = 1f,
    val volume: Float = 1f,
    /** "video" or "image". An image clip has [durationMs] = [IMAGE_MAX_MS]; its length is the trim. */
    val kindId: String = KIND_VIDEO,
    /** MIME type when known (needed for images). */
    val mimeType: String? = null,
    /** Clockwise rotation in degrees: 0, 90, 180 or 270. */
    val rotation: Int = 0,
    /** Extra zoom toward the center after framing, 1..[MAX_ZOOM]. */
    val zoom: Float = 1f,
    /** Slow zoom-in across the whole clip ("Ken Burns"), mostly for photos. */
    val kenBurns: Boolean = false,
    /** Transition from this clip into the next one. */
    val transitionOut: Transition = Transition(),
    /** Voice clean-up on this clip's sound (see [VoiceEnhancer]). */
    val enhanceVoice: Boolean = false,
    /**
     * Smart reframe: where the crop window sits (0..1, like the timeline's pan), one value per
     * [ReframeMath.STEP_MS] of source time from 0. Empty uses the timeline's fixed pan.
     */
    val follow: List<Float> = emptyList(),
) {
    /** Pan at source time [sourceMs]: the smart reframe path when there is one, else [fallback]. */
    fun panAt(sourceMs: Long, fallback: Float): Float = ReframeMath.panAt(follow, sourceMs, fallback)

    val isImage: Boolean get() = kindId == KIND_IMAGE

    /** Frame size after rotation; framing math works on this. */
    val source: VideoSize get() = if (rotation % 180 == 90) VideoSize(height, width) else VideoSize(width, height)

    companion object {
        const val KIND_VIDEO = "video"
        const val KIND_IMAGE = "image"
        const val IMAGE_MAX_MS = 30_000L
        const val IMAGE_DEFAULT_MS = 3_000L
        const val MAX_ZOOM = 3f
    }

    val trimmedMs: Long get() = trimEndMs - trimStartMs

    /** Length of this clip in the exported video. */
    val outputMs: Long get() = max(1L, (trimmedMs / speed.toDouble()).roundToLong())

    /** Source position for an output offset inside this clip. */
    fun sourceAt(outputOffsetMs: Long): Long =
        (trimStartMs + outputOffsetMs.coerceIn(0L, outputMs) * speed.toDouble()).roundToLong()
            .coerceIn(trimStartMs, trimEndMs)

    /** Output offset inside this clip for a source position. */
    fun outputOffsetOf(sourceMs: Long): Long =
        ((sourceMs.coerceIn(trimStartMs, trimEndMs) - trimStartMs) / speed.toDouble()).roundToLong()
}

/** A text placed on the video. Times are timeline (output) milliseconds. */
@Serializable
data class TextItem(
    val id: String,
    val text: String,
    val startMs: Long,
    val endMs: Long,
    /** Center of the text box, normalized to the output frame (0..1, y down). */
    val x: Float = 0.5f,
    val y: Float = 0.78f,
    /** Font size as a fraction of the output frame height. */
    val size: Float = 0.055f,
    /** ARGB colors. */
    val color: Int = 0xFFFFFFFF.toInt(),
    val background: Int = 0x00000000,
    val bold: Boolean = true,
    /** Made by auto captions; "make captions" again replaces these and leaves other texts alone. */
    val caption: Boolean = false,
) {
    val durationMs: Long get() = endMs - startMs
    fun isVisibleAt(timeMs: Long): Boolean = timeMs in startMs until endMs
}

enum class LogoCorner { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

/** Logo / watermark image shown on the whole video. */
@Serializable
data class LogoItem(
    /** Absolute path of a PNG copied into the app's private storage. */
    val path: String,
    /** Image size in pixels, used to keep its aspect ratio. */
    val imageWidth: Int,
    val imageHeight: Int,
    val corner: LogoCorner = LogoCorner.TOP_RIGHT,
    /** Logo width as a fraction of the output frame width. */
    val size: Float = 0.2f,
    val opacity: Float = 0.9f,
)

/** A complete non-destructive edit: the main track, texts, logo, color and canvas. */
@Serializable
data class Timeline(
    val clips: List<Clip>,
    val texts: List<TextItem> = emptyList(),
    val logo: LogoItem? = null,
    val color: ColorAdjust = ColorAdjust(),
    val aspectId: String = AspectPreset.PORTRAIT_9_16.id,
    val modeId: String = FrameMode.CROP.id,
    val pan: Float = 0.5f,
    /** Music and voice-over, mixed over the clips' own sound. */
    val audios: List<AudioItem> = emptyList(),
    /** Split screen: the main clips on top, [lower] clips (e.g. match footage) under them. */
    val split: SplitLayout = SplitLayout(),
    val lower: List<LowerClip> = emptyList(),
    val drawings: List<Drawing> = emptyList(),
    /** Arrows and circles drawn over the lower half (or the whole frame without split). */
) {
    val aspect: AspectPreset get() = AspectPreset.fromId(aspectId)
    val mode: FrameMode get() = FrameMode.fromId(modeId)
    val isEmpty: Boolean get() = clips.isEmpty()

    /** Output ratio. ORIGINAL follows the first clip. */
    val ratio: Float get() = clips.firstOrNull()?.let { aspect.ratioFor(it.source) } ?: (9f / 16f)

    val totalMs: Long get() = clips.sumOf { it.outputMs }

    /** Timeline start of each clip. */
    val starts: List<Long>
        get() {
            var acc = 0L
            return clips.map { c -> acc.also { acc += c.outputMs } }
        }

    fun startOf(index: Int): Long = clips.take(index).sumOf { it.outputMs }

    /** Clip index and source position for a timeline time. */
    fun locate(timeMs: Long): Location? {
        if (clips.isEmpty()) return null
        val t = timeMs.coerceIn(0L, totalMs)
        var start = 0L
        clips.forEachIndexed { i, c ->
            val end = start + c.outputMs
            if (t < end || i == clips.lastIndex) {
                return Location(i, c.sourceAt(t - start), t - start)
            }
            start = end
        }
        return null
    }

    fun timelineTimeOf(index: Int, sourceMs: Long): Long =
        startOf(index) + clips[index].outputOffsetOf(sourceMs)

    fun textsAt(timeMs: Long): List<TextItem> = texts.filter { it.isVisibleAt(timeMs) }

    /**
     * Texts that show during clip [index], with their window in that clip's output time
     * (0 = first frame of the clip).
     */
    fun textWindowsForClip(index: Int): List<TextWindow> {
        val start = startOf(index)
        val end = start + clips[index].outputMs
        return texts.mapNotNull { t ->
            val s = max(t.startMs, start)
            val e = min(t.endMs, end)
            if (e > s) TextWindow(t, s - start, e - start) else null
        }
    }

    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        fun fromJson(text: String): Timeline = json.decodeFromString(serializer(), text)
    }
}

data class Location(val index: Int, val sourceMs: Long, val offsetMs: Long)

data class TextWindow(val item: TextItem, val startMs: Long, val endMs: Long)

/** Pure editing operations. Each returns a new valid timeline. */
object TimelineOps {
    const val MIN_SPLIT_MS = 200L
    const val MIN_TEXT_MS = 100L
    const val MIN_SPEED = 0.1f
    const val MAX_SPEED = 10f
    const val MAX_VOLUME = 2f
    const val DEFAULT_TEXT_MS = 3000L

    fun addClips(t: Timeline, newClips: List<Clip>, at: Int = t.clips.size): Timeline {
        val i = at.coerceIn(0, t.clips.size)
        return normalize(t.copy(clips = t.clips.take(i) + newClips + t.clips.drop(i)))
    }

    /** Splits the clip under [timeMs]. Returns null when too close to a clip edge. */
    fun split(t: Timeline, timeMs: Long, newId: () -> String): SplitResult? {
        val loc = t.locate(timeMs) ?: return null
        val c = t.clips[loc.index]
        val cut = loc.sourceMs
        if (cut - c.trimStartMs < MIN_SPLIT_MS || c.trimEndMs - cut < MIN_SPLIT_MS) return null
        val first = c.copy(trimEndMs = cut)
        val second = c.copy(id = newId(), trimStartMs = cut)
        val clips = t.clips.toMutableList().apply {
            set(loc.index, first)
            add(loc.index + 1, second)
        }
        return SplitResult(t.copy(clips = clips), loc.index + 1)
    }

    fun delete(t: Timeline, index: Int): Timeline? {
        if (t.clips.size <= 1 || index !in t.clips.indices) return null
        return normalize(t.copy(clips = t.clips.filterIndexed { i, _ -> i != index }))
    }

    fun duplicate(t: Timeline, index: Int, newId: () -> String): Timeline {
        if (index !in t.clips.indices) return t
        val copy = t.clips[index].copy(id = newId())
        return normalize(t.copy(clips = t.clips.toMutableList().apply { add(index + 1, copy) }))
    }

    /** Moves a clip by [delta] places. Returns the timeline and the clip's new index. */
    fun move(t: Timeline, index: Int, delta: Int): Pair<Timeline, Int> {
        if (index !in t.clips.indices) return t to index
        val target = (index + delta).coerceIn(0, t.clips.lastIndex)
        if (target == index) return t to index
        val list = t.clips.toMutableList()
        val c = list.removeAt(index)
        list.add(target, c)
        return t.copy(clips = list) to target
    }

    fun setTrim(t: Timeline, index: Int, startMs: Long, endMs: Long, movedStart: Boolean): Timeline {
        val c = t.clips.getOrNull(index) ?: return t
        val (s, e) = Trim.clamp(startMs, endMs, c.durationMs, movedStart)
        return normalize(t.withClip(index, c.copy(trimStartMs = s, trimEndMs = e)))
    }

    fun setSpeed(t: Timeline, index: Int, speed: Float): Timeline {
        val c = t.clips.getOrNull(index) ?: return t
        if (c.isImage) return t
        return normalize(t.withClip(index, c.copy(speed = speed.coerceIn(MIN_SPEED, MAX_SPEED))))
    }

    fun setVolume(t: Timeline, index: Int, volume: Float): Timeline {
        val c = t.clips.getOrNull(index) ?: return t
        return t.withClip(index, c.copy(volume = volume.coerceIn(0f, MAX_VOLUME)))
    }

    fun addText(t: Timeline, atMs: Long, text: String, id: String): Timeline {
        val total = t.totalMs
        if (total <= 0L) return t
        var start = atMs.coerceIn(0L, total)
        if (total - start < MIN_TEXT_MS * 5) start = max(0L, total - DEFAULT_TEXT_MS)
        val end = min(total, start + DEFAULT_TEXT_MS)
        return t.copy(texts = t.texts + TextItem(id = id, text = text, startMs = start, endMs = end))
    }

    fun updateText(t: Timeline, item: TextItem): Timeline =
        normalize(t.copy(texts = t.texts.map { if (it.id == item.id) item else it }))

    /** Replaces the auto captions with [captions] (timeline ms), leaving other texts as they are. */
    fun setCaptions(t: Timeline, captions: List<SpeechSegment>, style: CaptionStyle, newId: () -> String): Timeline {
        val lines = CaptionMath.tidy(captions, t.totalMs)
        val items = lines.map {
            TextItem(
                id = newId(),
                text = it.text,
                startMs = it.startMs,
                endMs = it.endMs,
                y = 0.8f,
                size = 0.045f,
                color = style.color,
                background = style.background,
                bold = true,
                caption = true,
            )
        }
        return normalize(t.copy(texts = t.texts.filterNot { it.caption } + items))
    }

    /** Restyles the auto captions. */
    fun setCaptionStyle(t: Timeline, style: CaptionStyle): Timeline =
        t.copy(texts = t.texts.map { if (it.caption) it.copy(color = style.color, background = style.background) else it })

    fun clearCaptions(t: Timeline): Timeline = t.copy(texts = t.texts.filterNot { it.caption })

    fun deleteText(t: Timeline, id: String): Timeline = t.copy(texts = t.texts.filterNot { it.id == id })

    fun setRotation(t: Timeline, index: Int, degrees: Int): Timeline {
        val c = t.clips.getOrNull(index) ?: return t
        val r = ((degrees % 360) + 360) % 360 / 90 * 90
        return t.withClip(index, c.copy(rotation = r))
    }

    fun rotateClockwise(t: Timeline, index: Int): Timeline {
        val c = t.clips.getOrNull(index) ?: return t
        return setRotation(t, index, c.rotation + 90)
    }

    fun setZoom(t: Timeline, index: Int, zoom: Float): Timeline {
        val c = t.clips.getOrNull(index) ?: return t
        return t.withClip(index, c.copy(zoom = zoom.coerceIn(1f, Clip.MAX_ZOOM)))
    }

    fun setKenBurns(t: Timeline, index: Int, on: Boolean): Timeline {
        val c = t.clips.getOrNull(index) ?: return t
        return t.withClip(index, c.copy(kenBurns = on))
    }

    fun setTransition(t: Timeline, index: Int, transition: Transition): Timeline {
        val c = t.clips.getOrNull(index) ?: return t
        val d = transition.durationMs.coerceIn(Transition.MIN_MS, Transition.MAX_MS)
        return t.withClip(index, c.copy(transitionOut = transition.copy(durationMs = d)))
    }

    fun setEnhanceVoice(t: Timeline, index: Int, on: Boolean): Timeline {
        val c = t.clips.getOrNull(index) ?: return t
        if (c.isImage) return t
        return t.withClip(index, c.copy(enhanceVoice = on))
    }

    /**
     * Cuts [silences] (source ms of clip [index]) out of that clip, splitting it into the parts
     * that have sound. Texts and audio tracks after a cut move earlier with the video.
     * Returns null when nothing is cut or when nothing would be left.
     */
    fun removeSilence(t: Timeline, index: Int, silences: List<MsRange>, newId: () -> String): SilenceResult? {
        val c = t.clips.getOrNull(index) ?: return null
        if (c.isImage) return null
        val keep = SilenceMath.keep(MsRange(c.trimStartMs, c.trimEndMs), silences)
            .filter { it.lengthMs >= MIN_SPLIT_MS }
        if (keep.isEmpty()) return null
        val keptMs = keep.sumOf { it.lengthMs }
        if (keptMs >= c.trimmedMs) return null
        val pieces = keep.mapIndexed { i, r ->
            c.copy(
                id = if (i == 0) c.id else newId(),
                trimStartMs = r.startMs,
                trimEndMs = r.endMs,
                transitionOut = if (i == keep.lastIndex) c.transitionOut else Transition(),
            )
        }
        // Removed stretches in timeline (output) time, for moving texts and audio.
        val clipStart = t.startOf(index)
        val removed = SilenceMath.keep(MsRange(c.trimStartMs, c.trimEndMs), keep)
            .map { MsRange(clipStart + c.outputOffsetOf(it.startMs), clipStart + c.outputOffsetOf(it.endMs)) }
            .filter { it.lengthMs > 0 }
        val texts = t.texts.map {
            it.copy(startMs = SilenceMath.remap(it.startMs, removed), endMs = SilenceMath.remap(it.endMs, removed))
        }
        val audios = t.audios.map { it.copy(startMs = SilenceMath.remap(it.startMs, removed)) }
        val clips = t.clips.toMutableList().apply {
            removeAt(index)
            addAll(index, pieces)
        }
        val out = normalize(t.copy(clips = clips, texts = texts, audios = audios))
        return SilenceResult(out, removed.sumOf { it.lengthMs }, pieces.size)
    }

    /** Where each of [sourceCuts] (source ms of clip [index]) sits on the timeline. */
    fun foundCuts(t: Timeline, index: Int, sourceCuts: List<MsRange>): List<FoundCut> {
        val c = t.clips.getOrNull(index) ?: return emptyList()
        val clipStart = t.startOf(index)
        return sourceCuts.mapNotNull { r ->
            val s = max(r.startMs, c.trimStartMs)
            val e = min(r.endMs, c.trimEndMs)
            if (e <= s) null
            else FoundCut(index, MsRange(s, e), MsRange(clipStart + c.outputOffsetOf(s), clipStart + c.outputOffsetOf(e)))
        }
    }

    /**
     * Takes [cuts] (source ms, by clip index) out of the clips in one step. A clip with nothing
     * left is removed; a video clip is split around its cuts. Texts inside a removed stretch go,
     * later texts and audio tracks move earlier with the video. Returns null when nothing would
     * be cut or nothing would be left.
     */
    fun cut(t: Timeline, cuts: Map<Int, List<MsRange>>, newId: () -> String, minPieceMs: Long = MIN_SPLIT_MS): SilenceResult? {
        val clips = mutableListOf<Clip>()
        val removed = mutableListOf<MsRange>()
        var pieces = 0
        t.clips.forEachIndexed { i, c ->
            val cs = cuts[i].orEmpty()
            val whole = MsRange(c.trimStartMs, c.trimEndMs)
            val overlaps = SilenceMath.keep(whole, SilenceMath.keep(whole, cs)) // cut parts inside the clip
            if (overlaps.isEmpty()) {
                clips += c
                return@forEachIndexed
            }
            val clipStart = t.startOf(i)
            val keep: List<MsRange>
            if (c.isImage) {
                val left = c.trimmedMs - overlaps.sumOf { it.lengthMs }
                keep = if (left >= minPieceMs) listOf(MsRange(c.trimStartMs, c.trimStartMs + left)) else emptyList()
                // An image looks the same all along, so its cut is the same length, at the end.
                val keptOut = if (keep.isEmpty()) 0L else c.copy(trimEndMs = keep[0].endMs).outputMs
                removed += MsRange(clipStart + keptOut, clipStart + c.outputMs)
            } else {
                keep = SilenceMath.keep(whole, cs).filter { it.lengthMs >= minPieceMs }
                SilenceMath.keep(whole, keep).forEach {
                    removed += MsRange(clipStart + c.outputOffsetOf(it.startMs), clipStart + c.outputOffsetOf(it.endMs))
                }
            }
            keep.forEachIndexed { k, r ->
                clips += c.copy(
                    id = if (k == 0) c.id else newId(),
                    trimStartMs = r.startMs,
                    trimEndMs = r.endMs,
                    transitionOut = if (k == keep.lastIndex) c.transitionOut else Transition(),
                )
            }
            pieces += keep.size
        }
        val gone = removed.filter { it.lengthMs > 0 }.sortedBy { it.startMs }
        if (gone.isEmpty() || clips.isEmpty()) return null
        val texts = t.texts
            .filterNot { x -> gone.any { x.startMs >= it.startMs && x.endMs <= it.endMs } }
            .map { it.copy(startMs = SilenceMath.remap(it.startMs, gone), endMs = SilenceMath.remap(it.endMs, gone)) }
        val audios = t.audios.map { it.copy(startMs = SilenceMath.remap(it.startMs, gone)) }
        val lower = t.lower.map { it.copy(atMs = SilenceMath.remap(it.atMs, gone)) }
        val drawings = t.drawings
            .filterNot { d -> gone.any { d.startMs >= it.startMs && d.endMs <= it.endMs } }
            .map { it.copy(startMs = SilenceMath.remap(it.startMs, gone), endMs = SilenceMath.remap(it.endMs, gone)) }
        val out = normalize(t.copy(clips = clips, texts = texts, audios = audios, lower = lower, drawings = drawings))
        return SilenceResult(out, gone.sumOf { it.lengthMs }, pieces)
    }

    /** Deletes timeline time [fromMs]..[toMs], across clips. Null when nothing would be left. */
    /**
     * Deletes [fromMs]..[toMs] of the timeline, across clips, and closes the gap (ripple delete).
     * Frame-precise: a piece shorter than [RazorMath.MIN_PIECE_MS] left at a clip edge goes too,
     * and anything shorter than one frame is not a cut.
     */
    fun deleteRange(t: Timeline, fromMs: Long, toMs: Long, newId: () -> String): SilenceResult? {
        val a = min(fromMs, toMs).coerceIn(0L, t.totalMs)
        val b = max(fromMs, toMs).coerceIn(0L, t.totalMs)
        if (b - a < RazorMath.MIN_CUT_MS) return null
        val cuts = mutableMapOf<Int, List<MsRange>>()
        var start = 0L
        t.clips.forEachIndexed { i, c ->
            val end = start + c.outputMs
            val s = max(a, start)
            val e = min(b, end)
            if (e > s) {
                var srcS = c.sourceAt(s - start)
                var srcE = c.sourceAt(e - start)
                // A sliver shorter than a piece would be left at an edge: take it too.
                if (srcS - c.trimStartMs < RazorMath.MIN_PIECE_MS) srcS = c.trimStartMs
                if (c.trimEndMs - srcE < RazorMath.MIN_PIECE_MS) srcE = c.trimEndMs
                if (srcE > srcS) cuts[i] = listOf(MsRange(srcS, srcE))
            }
            start = end
        }
        return cut(t, cuts, newId, RazorMath.MIN_PIECE_MS)
    }

    fun addAudio(t: Timeline, item: AudioItem): Timeline = normalize(t.copy(audios = t.audios + item))

    fun updateAudio(t: Timeline, item: AudioItem): Timeline =
        normalize(t.copy(audios = t.audios.map { if (it.id == item.id) item else it }))

    fun deleteAudio(t: Timeline, id: String): Timeline = t.copy(audios = t.audios.filterNot { it.id == id })

    /** Keeps texts inside the timeline and fixes their ranges after the length changed. */
    fun normalize(t: Timeline): Timeline {
        val total = t.totalMs
        val texts = t.texts.mapNotNull { item ->
            val s = item.startMs.coerceIn(0L, total)
            val e = item.endMs.coerceIn(0L, total)
            when {
                e - s >= MIN_TEXT_MS -> item.copy(startMs = s, endMs = e)
                total >= MIN_TEXT_MS -> {
                    val ns = max(0L, min(s, total - MIN_TEXT_MS))
                    item.copy(startMs = ns, endMs = ns + MIN_TEXT_MS)
                }
                else -> null
            }
        }.map { it.copy(x = it.x.coerceIn(0f, 1f), y = it.y.coerceIn(0f, 1f)) }
        val audios = t.audios.map { a ->
            val (ts, te) = Trim.clamp(a.trimStartMs, a.trimEndMs, a.durationMs, false)
            a.copy(
                startMs = a.startMs.coerceIn(0L, max(0L, total - MIN_TEXT_MS)),
                trimStartMs = ts,
                trimEndMs = te,
                volume = a.volume.coerceIn(0f, MAX_VOLUME),
                fadeMs = a.fadeMs.coerceIn(0L, AudioItem.MAX_FADE_MS),
            )
        }
        return SplitMath.normalize(t.copy(texts = texts, audios = audios))
    }

    private fun Timeline.withClip(index: Int, clip: Clip): Timeline =
        copy(clips = clips.toMutableList().apply { set(index, clip) })
}

data class SplitResult(val timeline: Timeline, val secondIndex: Int)

/** [removedMs] is how much shorter the video got; the clip became [pieces] clips. */
data class SilenceResult(val timeline: Timeline, val removedMs: Long, val pieces: Int)

/** A stretch found to cut: in clip [clipIndex]'s source time and on the timeline. */
data class FoundCut(val clipIndex: Int, val source: MsRange, val timeline: MsRange)
