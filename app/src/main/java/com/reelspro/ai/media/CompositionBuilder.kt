package com.reelspro.ai.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.VideoCompositorSettings
import androidx.media3.common.util.Size
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.SpeedChangingAudioProcessor
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.Crop
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import com.google.common.collect.ImmutableList
import com.reelspro.core.AudioItem
import com.reelspro.core.Clip
import com.reelspro.core.ColorTransform
import com.reelspro.core.EffectMath
import com.reelspro.core.ColorMath
import com.reelspro.core.FrameMath
import com.reelspro.core.FrameMode
import com.reelspro.core.OverlayMath
import com.reelspro.core.SplitMath
import com.reelspro.core.Timeline
import com.reelspro.core.VideoSize
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Turns a [Timeline] into a Media3 [Composition]: one sequence of clips, each with its own trim,
 * speed, volume, framing, color and overlays. Everything is drawn at the output size.
 */
@OptIn(UnstableApi::class)
object CompositionBuilder {

    fun outputSize(timeline: Timeline, shortSide: Int): VideoSize = FrameMath.outputSize(timeline.ratio, shortSide)

    fun build(context: Context, timeline: Timeline, shortSide: Int): Composition {
        require(timeline.clips.isNotEmpty()) { "Timeline has no clips" }
        val out = outputSize(timeline, shortSide)
        val color: ColorTransform? = if (timeline.color.isIdentity) null else ColorMath.transformFor(timeline.color)
        val logoBitmap = timeline.logo?.let { logo ->
            val (w, h) = OverlayMath.logoSizePx(logo, out.width.toFloat())
            OverlayRenderer.loadLogo(logo.path, w.toInt(), h.toInt())
        }

        if (timeline.split.enabled) return buildSplit(context, timeline, out, color, logoBitmap)
        val frame = ItemFrame(out, timeline.ratio, timeline.mode, timeline.pan)
        val items = timeline.clips.mapIndexed { index, clip ->
            editedItem(timeline, index, clip, frame, color, logoBitmap)
        }
        val total = timeline.totalMs
        // Music and voice-over: one audio-only sequence each, mixed with the clips' sound.
        val audioSequences = timeline.audios.mapNotNull { audioSequence(context, it, total) }

        // Clips without sound get silence so the whole video keeps one continuous audio track.
        // HDR phone recordings are tone-mapped to SDR so the MP4 plays correctly everywhere.
        val drawings = drawingOverlays(timeline, out, 0)
        return Composition.Builder(listOf(EditedMediaItemSequence(items)) + audioSequences)
            .experimentalSetForceAudioTrack(true)
            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
            .apply { if (drawings.isNotEmpty()) setEffects(Effects(emptyList(), listOf(OverlayEffect(ImmutableList.copyOf(drawings))))) }
            .build()
    }

    /** Tactics drawings over the whole video, on the area from [areaTop] px down. */
    private fun drawingOverlays(timeline: Timeline, out: VideoSize, areaTop: Int): List<TextureOverlay> =
        timeline.drawings.map { d ->
            val (bitmap, center) = OverlayRenderer.renderDrawing(d, out.width, out.height, areaTop)
            val (ax, ay) = OverlayMath.toNdc(center.first, center.second)
            TimedOverlay(bitmap, ax, ay, 1f, d.startMs * 1000, d.endMs * 1000)
        }

    private fun editedItem(
        timeline: Timeline,
        index: Int,
        clip: Clip,
        frame: ItemFrame,
        color: ColorTransform?,
        logoBitmap: Bitmap?,
    ): EditedMediaItem {
        val out = frame.out
        val video = mutableListOf<Effect>()
        val audio = mutableListOf<AudioProcessor>()
        // Voice clean-up works on the original sound, before any speed change.
        if (clip.enhanceVoice && !clip.isImage) audio += VoiceProcessor()
        val static = !frame.fx || EffectMath.isStatic(timeline, index)

        if (clip.speed != 1f && !clip.isImage) {
            video += SpeedChangeEffect(clip.speed)
            audio += SpeedChangingAudioProcessor(ConstantSpeed(clip.speed))
        }
        if (static) {
            if (clip.volume * frame.volume != 1f) {
                audio += ChannelMixingAudioProcessor().apply {
                    putChannelMixingMatrix(ChannelMixingMatrix.create(1, 1).scaleBy(clip.volume * frame.volume))
                    putChannelMixingMatrix(ChannelMixingMatrix.create(2, 2).scaleBy(clip.volume))
                }
            }
        } else {
            // Transitions fade the sound together with the picture.
            audio += GainProcessor { localMs -> clip.volume * frame.volume * EffectMath.clipFx(timeline, index, localMs).gain }
        }
        if (clip.rotation != 0) {
            // Media3 turns counter-clockwise; the app's rotation is clockwise.
            video += ScaleAndRotateTransformation.Builder().setRotationDegrees((360 - clip.rotation).toFloat()).build()
        }

        val ratio = frame.ratio
        if (frame.mode == FrameMode.CROP) {
            val region = FrameMath.cropRegion(clip.source, ratio, frame.pan)
            if (!region.isFull && clip.follow.isNotEmpty()) {
                // Smart reframe: move the picture so the window's center lands in the middle,
                // then cut a centered window of the same size.
                val horizontal = region.width < 1f
                val w = if (horizontal) region.width else region.height
                video += FollowTransform(horizontal) { localMs ->
                    val pan = clip.panAt(clip.trimStartMs + (localMs * clip.speed).toLong(), frame.pan)
                    (1f - w) * pan + w / 2f
                }
                video += if (horizontal) Crop(-w, w, -1f, 1f) else Crop(-1f, 1f, -w, w)
            } else if (!region.isFull) {
                val ndc = FrameMath.toNdc(region)
                video += Crop(ndc.left, ndc.right, ndc.bottom, ndc.top)
            }
        }
        video += Presentation.createForWidthAndHeight(
            out.width,
            out.height,
            if (timeline.mode == FrameMode.CROP) Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
            else Presentation.LAYOUT_SCALE_TO_FIT,
        )
        if (static) {
            if (clip.zoom * frame.zoom > 1f) video += ZoomTransform { clip.zoom * frame.zoom }
            if (color != null) {
                val m = color.toGlMatrix4()
                video += RgbMatrix { _, _ -> m }
            }
        } else {
            video += ZoomTransform { localMs -> EffectMath.clipFx(timeline, index, localMs).scale * frame.zoom }
            video += FxColor(color) { localMs -> EffectMath.clipFx(timeline, index, localMs) }
        }

        val overlays = mutableListOf<TextureOverlay>()
        if (frame.overlays) timeline.textWindowsForClip(index).forEach { window ->
            val bitmap = OverlayRenderer.renderText(window.item, out.width, out.height)
            val (ax, ay) = OverlayMath.toNdc(window.item.x, window.item.y)
            overlays += TimedOverlay(bitmap, ax, ay, 1f, window.startMs * 1000, window.endMs * 1000)
        }
        val logo = timeline.logo
        if (frame.overlays && logo != null && logoBitmap != null) {
            val (cx, cy) = OverlayMath.logoCenter(logo, out.width.toFloat(), out.height.toFloat())
            val (ax, ay) = OverlayMath.toNdc(cx, cy)
            overlays += TimedOverlay(logoBitmap, ax, ay, logo.opacity.coerceIn(0f, 1f), 0L, Long.MAX_VALUE)
        }
        if (overlays.isNotEmpty()) video += OverlayEffect(ImmutableList.copyOf(overlays))

        if (clip.isImage) {
            val imageItem = MediaItem.Builder()
                .setUri(Uri.parse(clip.uri))
                .setMimeType(clip.mimeType ?: MimeTypes.IMAGE_JPEG)
                .setImageDurationMs(clip.outputMs)
                .build()
            @Suppress("DEPRECATION")
            return EditedMediaItem.Builder(imageItem)
                .setDurationUs(clip.outputMs * 1000)
                .setFrameRate(IMAGE_FPS)
                .setEffects(Effects(emptyList(), video))
                .build()
        }
        val mediaItem = MediaItem.Builder()
            .setUri(Uri.parse(clip.uri))
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(clip.trimStartMs)
                    .setEndPositionMs(clip.trimEndMs)
                    .build()
            )
            .build()
        return EditedMediaItem.Builder(mediaItem)
            .setEffects(Effects(audio, video))
            .build()
    }

    /** How one item is framed: its own output size and crop, and whether texts and transitions go on it. */
    private data class ItemFrame(
        val out: VideoSize,
        val ratio: Float,
        val mode: FrameMode,
        val pan: Float,
        val zoom: Float = 1f,
        val overlays: Boolean = true,
        val fx: Boolean = true,
        val volume: Float = 1f,
    )

    /**
     * Split screen: the main clips fill the top part, the lower track (with black where it has
     * nothing) fills the bottom part; texts, logo and drawings go over the joined picture.
     */
    private fun buildSplit(context: Context, timeline: Timeline, out: VideoSize, color: ColorTransform?, logoBitmap: Bitmap?): Composition {
        val sp = timeline.split
        val topH = SplitMath.topHeight(out.height, sp.divider)
        val top = VideoSize(out.width, topH)
        val bottom = VideoSize(out.width, out.height - topH)
        val topFrame = ItemFrame(top, top.width.toFloat() / top.height, FrameMode.CROP, sp.topPan, sp.topZoom, overlays = false)
        val bottomFrame = ItemFrame(bottom, bottom.width.toFloat() / bottom.height, FrameMode.CROP, sp.bottomPan, sp.bottomZoom,
            overlays = false, fx = false, volume = sp.lowerVolume)
        val upper = timeline.clips.mapIndexed { i, c -> editedItem(timeline, i, c, topFrame, color, null) }
        // Gaps are a small black video with silent sound, so every item of the lower track has
        // the same kind of tracks (Media3 refuses a track that switches from photo to video).
        val black = blackVideo(context)
        val lower = SplitMath.segments(timeline.lower, timeline.totalMs).flatMap { seg ->
            if (seg.isGap) {
                generateSequence(0L) { it + BLACK_MS }.takeWhile { it < seg.lengthMs }.map { from ->
                    val len = minOf(BLACK_MS, seg.lengthMs - from)
                    val gap = Clip("gap", Uri.fromFile(black).toString(), BLACK_MS, 128, 128, trimEndMs = len, volume = 0f)
                    editedItem(timeline, -1, gap, bottomFrame, null, null)
                }.toList()
            } else {
                val l = timeline.lower[seg.index].clip
                // A clip pushed later by the one before is cut to fit its place.
                val c = l.copy(trimEndMs = minOf(l.trimEndMs, l.trimStartMs + (seg.lengthMs * l.speed).toLong()))
                listOf(editedItem(timeline, -1, c, bottomFrame, color, null))
            }
        }
        val audioSequences = timeline.audios.mapNotNull { audioSequence(context, it, timeline.totalMs) }
        return Composition.Builder(listOf(EditedMediaItemSequence(upper), EditedMediaItemSequence(lower)) + audioSequences)
            .experimentalSetForceAudioTrack(true)
            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
            .setVideoCompositorSettings(SplitCompositorSettings(out))
            .build()
    }

    /**
     * Split screen with texts, logo or drawings is exported in two passes: Media3 1.5 draws
     * overlays wrongly when several inputs are joined (the top part disappears), so the joined
     * picture is made first without them, then they are drawn on it as a single input.
     */
    fun needsOverlayPass(timeline: Timeline): Boolean =
        timeline.split.enabled && (timeline.texts.isNotEmpty() || timeline.logo != null || timeline.drawings.isNotEmpty())

    /** The timeline for the first pass: everything but texts, logo and drawings. */
    fun withoutOverlays(timeline: Timeline): Timeline =
        timeline.copy(texts = emptyList(), logo = null, drawings = emptyList())

    /** Second pass: the joined video from the first pass, with texts, logo and drawings on top. */
    fun buildOverlayPass(context: Context, timeline: Timeline, video: File, shortSide: Int): Composition {
        val out = outputSize(timeline, shortSide)
        val topH = SplitMath.topHeight(out.height, timeline.split.divider)
        val overlays = mutableListOf<TextureOverlay>()
        timeline.texts.forEach { item ->
            val bitmap = OverlayRenderer.renderText(item, out.width, out.height)
            val (ax, ay) = OverlayMath.toNdc(item.x, item.y)
            overlays += TimedOverlay(bitmap, ax, ay, 1f, item.startMs * 1000, item.endMs * 1000)
        }
        val logo = timeline.logo
        val logoBitmap = logo?.let {
            val (w, h) = OverlayMath.logoSizePx(it, out.width.toFloat())
            OverlayRenderer.loadLogo(it.path, w.toInt(), h.toInt())
        }
        if (logo != null && logoBitmap != null) {
            val (cx, cy) = OverlayMath.logoCenter(logo, out.width.toFloat(), out.height.toFloat())
            val (ax, ay) = OverlayMath.toNdc(cx, cy)
            overlays += TimedOverlay(logoBitmap, ax, ay, logo.opacity.coerceIn(0f, 1f), 0L, Long.MAX_VALUE)
        }
        overlays += drawingOverlays(timeline, out, topH)
        val video0 = mutableListOf<Effect>(
            Presentation.createForWidthAndHeight(out.width, out.height, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)
        )
        if (overlays.isNotEmpty()) video0 += OverlayEffect(ImmutableList.copyOf(overlays))
        val item = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(video)))
            .setEffects(Effects(emptyList(), video0))
            .build()
        return Composition.Builder(listOf(EditedMediaItemSequence(item)))
            .experimentalSetForceAudioTrack(true)
            .build()
    }

    /**
     * Input 0 (the main clips) at the top edge, the lower track at the bottom edge. Each input
     * is already its part's size, and the compositor keeps that size within the output.
     */
    private class SplitCompositorSettings(private val out: VideoSize) : VideoCompositorSettings {
        private val top = OverlaySettings.Builder()
            .setOverlayFrameAnchor(0f, 1f).setBackgroundFrameAnchor(0f, 1f).build()
        private val bottom = OverlaySettings.Builder()
            .setOverlayFrameAnchor(0f, -1f).setBackgroundFrameAnchor(0f, -1f).build()
        override fun getOutputSize(inputSizes: List<Size>): Size = Size(out.width, out.height)
        override fun getOverlaySettings(inputId: Int, presentationTimeUs: Long): OverlaySettings = if (inputId == 0) top else bottom
    }

    /** The app's 30 s black clip (with silent sound), copied out of the APK once. */
    private fun blackVideo(context: Context): File {
        val f = File(context.cacheDir, "black-30s.mp4")
        if (!f.exists() || f.length() == 0L) {
            context.assets.open("black.mp4").use { input -> FileOutputStream(f).use { input.copyTo(it) } }
        }
        return f
    }

    private const val BLACK_MS = 30_000L
    private const val IMAGE_FPS = 30
    private const val SILENCE_MS = 10_000L

    /** [silence before it] + the item's pieces (repeated when looping), cut at the video's end. */
    private fun audioSequence(context: Context, item: AudioItem, totalMs: Long): EditedMediaItemSequence? {
        val segments = item.segments(totalMs)
        if (segments.isEmpty()) return null
        val list = mutableListOf<EditedMediaItem>()
        var gap = segments.first().timelineStartMs
        if (gap > 0) {
            val silence = silenceFile(context)
            while (gap > 0) {
                val len = minOf(gap, SILENCE_MS)
                list += audioOnly(Uri.fromFile(silence), 0L, len, emptyList())
                gap -= len
            }
        }
        segments.forEach { seg ->
            val gain = GainProcessor { localMs -> item.volume * item.fadeGainAt(seg.timelineStartMs + localMs, totalMs) }
            list += audioOnly(Uri.parse(item.uri), seg.sourceStartMs, seg.sourceEndMs, listOf(gain))
        }
        return EditedMediaItemSequence(list)
    }

    private fun audioOnly(uri: Uri, startMs: Long, endMs: Long, processors: List<AudioProcessor>): EditedMediaItem {
        val mi = MediaItem.Builder()
            .setUri(uri)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder().setStartPositionMs(startMs).setEndPositionMs(endMs).build()
            )
            .build()
        return EditedMediaItem.Builder(mi)
            .setRemoveVideo(true)
            .setEffects(Effects(processors, emptyList()))
            .build()
    }

    /** A 10 s silent WAV (44.1 kHz stereo) used to place audio later in the video. */
    fun silenceFile(context: Context): File {
        val f = File(context.cacheDir, "silence-10s.wav")
        val rate = 44_100
        val channels = 2
        val dataBytes = (rate * SILENCE_MS / 1000).toInt() * channels * 2
        if (f.exists() && f.length() == 44L + dataBytes) return f
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + dataBytes); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(channels.toShort())
            putInt(rate); putInt(rate * channels * 2); putShort((channels * 2).toShort()); putShort(16)
            put("data".toByteArray()); putInt(dataBytes)
        }
        FileOutputStream(f).use { out ->
            out.write(header.array())
            val zeros = ByteArray(64 * 1024)
            var left = dataBytes
            while (left > 0) {
                val n = minOf(left, zeros.size)
                out.write(zeros, 0, n)
                left -= n
            }
        }
        return f
    }

    /** Scales the frame around its center; the scale may change over the clip's time. */
    private class ZoomTransform(private val scaleAt: (Long) -> Float) : MatrixTransformation {
        private var firstUs = C.TIME_UNSET
        override fun getMatrix(presentationTimeUs: Long): Matrix {
            if (firstUs == C.TIME_UNSET || presentationTimeUs < firstUs) firstUs = presentationTimeUs
            val s = scaleAt((presentationTimeUs - firstUs) / 1000).coerceAtLeast(1f)
            return Matrix().apply { setScale(s, s) }
        }
    }

    /**
     * Shifts the frame so the point [centerAt] (0..1 from the left, or from the top, of the
     * frame) lands in the middle; [centerAt] gets milliseconds from the start of the item.
     */
    private class FollowTransform(
        private val horizontal: Boolean,
        private val centerAt: (Long) -> Float,
    ) : MatrixTransformation {
        private var firstUs = C.TIME_UNSET
        override fun getMatrix(presentationTimeUs: Long): Matrix {
            if (firstUs == C.TIME_UNSET || presentationTimeUs < firstUs) firstUs = presentationTimeUs
            val c = centerAt((presentationTimeUs - firstUs) / 1000)
            // NDC: x grows to the right, y grows up (top of the frame is y = 1).
            return Matrix().apply {
                if (horizontal) setTranslate(1f - 2f * c, 0f) else setTranslate(0f, 2f * c - 1f)
            }
        }
    }

    /** Color filter followed by the transition fade, both as one matrix per frame. */
    private class FxColor(
        private val color: ColorTransform?,
        private val fxAt: (Long) -> com.reelspro.core.ClipFx,
    ) : RgbMatrix {
        private var firstUs = C.TIME_UNSET
        private val identity = ColorTransform(floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f))
        override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
            if (firstUs == C.TIME_UNSET || presentationTimeUs < firstUs) firstUs = presentationTimeUs
            val fade = fxAt((presentationTimeUs - firstUs) / 1000).fadeTransform()
            val base = color ?: identity
            return (fade?.after(base) ?: base).toGlMatrix4()
        }
    }

    /**
     * Multiplies 16-bit or float PCM by a level that can change over time
     * ([gainAt] gets milliseconds from the start of the item, after any speed change).
     */
    private class GainProcessor(private val gainAt: (Long) -> Float) : BaseAudioProcessor() {
        private var frames = 0L
        private var cachedMs = -1L
        private var cachedGain = 1f

        override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
            if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
                throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
            }
            return inputAudioFormat
        }

        private fun gain(rate: Int): Float {
            val ms = frames * 1000 / rate
            if (ms != cachedMs) {
                cachedMs = ms
                cachedGain = gainAt(ms).coerceIn(0f, 4f)
            }
            return cachedGain
        }

        override fun queueInput(inputBuffer: ByteBuffer) {
            val fmt = inputAudioFormat
            val ch = fmt.channelCount
            val rate = fmt.sampleRate
            val out = replaceOutputBuffer(inputBuffer.remaining())
            if (fmt.encoding == C.ENCODING_PCM_16BIT) {
                while (inputBuffer.remaining() >= 2 * ch) {
                    val g = gain(rate)
                    repeat(ch) {
                        val v = (inputBuffer.short * g).toInt().coerceIn(-32768, 32767)
                        out.putShort(v.toShort())
                    }
                    frames++
                }
            } else {
                while (inputBuffer.remaining() >= 4 * ch) {
                    val g = gain(rate)
                    repeat(ch) { out.putFloat((inputBuffer.float * g).coerceIn(-1f, 1f)) }
                    frames++
                }
            }
            while (inputBuffer.hasRemaining()) out.put(inputBuffer.get())
            out.flip()
        }

        override fun onFlush() { frames = 0; cachedMs = -1 }
        override fun onReset() { frames = 0; cachedMs = -1 }
    }

    private class ConstantSpeed(private val speed: Float) : SpeedProvider {
        override fun getSpeed(timeUs: Long): Float = speed
        override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
    }

    /**
     * A bitmap shown between [startUs] and [endUs] of its clip's output time, centered at the
     * NDC point ([anchorX], [anchorY]). Times count from the clip's first frame, whatever offset
     * the sequence gives its timestamps, so the same rule works for every clip.
     */
    private class TimedOverlay(
        private val bitmap: Bitmap,
        anchorX: Float,
        anchorY: Float,
        alpha: Float,
        private val startUs: Long,
        private val endUs: Long,
    ) : BitmapOverlay() {
        private var firstFrameUs = C.TIME_UNSET
        private val visible: OverlaySettings = OverlaySettings.Builder()
            .setBackgroundFrameAnchor(anchorX, anchorY)
            .setAlphaScale(alpha)
            .build()
        private val hidden: OverlaySettings = OverlaySettings.Builder()
            .setBackgroundFrameAnchor(anchorX, anchorY)
            .setAlphaScale(0f)
            .build()

        override fun getBitmap(presentationTimeUs: Long): Bitmap = bitmap

        override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
            if (firstFrameUs == C.TIME_UNSET || presentationTimeUs < firstFrameUs) firstFrameUs = presentationTimeUs
            val t = presentationTimeUs - firstFrameUs
            return if (t in startUs until endUs) visible else hidden
        }
    }
}
