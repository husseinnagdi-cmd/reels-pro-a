package com.reelspro.ai.media

import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.SpeedChangingAudioProcessor
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.Crop
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import com.google.common.collect.ImmutableList
import com.reelspro.core.Clip
import com.reelspro.core.ColorMath
import com.reelspro.core.FrameMath
import com.reelspro.core.FrameMode
import com.reelspro.core.OverlayMath
import com.reelspro.core.Timeline
import com.reelspro.core.VideoSize

/**
 * Turns a [Timeline] into a Media3 [Composition]: one sequence of clips, each with its own trim,
 * speed, volume, framing, color and overlays. Everything is drawn at the output size.
 */
@OptIn(UnstableApi::class)
object CompositionBuilder {

    fun outputSize(timeline: Timeline, shortSide: Int): VideoSize = FrameMath.outputSize(timeline.ratio, shortSide)

    fun build(timeline: Timeline, shortSide: Int): Composition {
        require(timeline.clips.isNotEmpty()) { "Timeline has no clips" }
        val out = outputSize(timeline, shortSide)
        val colorMatrix = if (timeline.color.isIdentity) null else ColorMath.transformFor(timeline.color).toGlMatrix4()
        val logoBitmap = timeline.logo?.let { logo ->
            val (w, h) = OverlayMath.logoSizePx(logo, out.width.toFloat())
            OverlayRenderer.loadLogo(logo.path, w.toInt(), h.toInt())
        }

        val items = timeline.clips.mapIndexed { index, clip ->
            editedItem(timeline, index, clip, out, colorMatrix, logoBitmap)
        }

        // Clips without sound get silence so the whole video keeps one continuous audio track.
        // HDR phone recordings are tone-mapped to SDR so the MP4 plays correctly everywhere.
        return Composition.Builder(listOf(EditedMediaItemSequence(items)))
            .experimentalSetForceAudioTrack(true)
            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
            .build()
    }

    private fun editedItem(
        timeline: Timeline,
        index: Int,
        clip: Clip,
        out: VideoSize,
        colorMatrix: FloatArray?,
        logoBitmap: Bitmap?,
    ): EditedMediaItem {
        val video = mutableListOf<Effect>()
        val audio = mutableListOf<AudioProcessor>()

        if (clip.speed != 1f) {
            video += SpeedChangeEffect(clip.speed)
            audio += SpeedChangingAudioProcessor(ConstantSpeed(clip.speed))
        }
        if (clip.volume != 1f) {
            audio += ChannelMixingAudioProcessor().apply {
                putChannelMixingMatrix(ChannelMixingMatrix.create(1, 1).scaleBy(clip.volume))
                putChannelMixingMatrix(ChannelMixingMatrix.create(2, 2).scaleBy(clip.volume))
            }
        }

        val ratio = timeline.ratio
        if (timeline.mode == FrameMode.CROP) {
            val region = FrameMath.cropRegion(clip.source, ratio, timeline.pan)
            if (!region.isFull) {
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
        if (colorMatrix != null) {
            video += RgbMatrix { _, _ -> colorMatrix }
        }

        val overlays = mutableListOf<TextureOverlay>()
        timeline.textWindowsForClip(index).forEach { window ->
            val bitmap = OverlayRenderer.renderText(window.item, out.width, out.height)
            val (ax, ay) = OverlayMath.toNdc(window.item.x, window.item.y)
            overlays += TimedOverlay(bitmap, ax, ay, 1f, window.startMs * 1000, window.endMs * 1000)
        }
        val logo = timeline.logo
        if (logo != null && logoBitmap != null) {
            val (cx, cy) = OverlayMath.logoCenter(logo, out.width.toFloat(), out.height.toFloat())
            val (ax, ay) = OverlayMath.toNdc(cx, cy)
            overlays += TimedOverlay(logoBitmap, ax, ay, logo.opacity.coerceIn(0f, 1f), 0L, Long.MAX_VALUE)
        }
        if (overlays.isNotEmpty()) video += OverlayEffect(ImmutableList.copyOf(overlays))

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
        private val visible: OverlaySettings = StaticOverlaySettings.Builder()
            .setBackgroundFrameAnchor(anchorX, anchorY)
            .setAlphaScale(alpha)
            .build()
        private val hidden: OverlaySettings = StaticOverlaySettings.Builder()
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
