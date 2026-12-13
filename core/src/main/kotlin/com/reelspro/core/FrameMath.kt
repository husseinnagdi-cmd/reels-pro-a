package com.reelspro.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Video size as it is displayed (rotation already applied). */
data class VideoSize(val width: Int, val height: Int) {
    init {
        require(width > 0 && height > 0) { "Video size must be positive: ${width}x$height" }
    }

    val ratio: Float get() = width.toFloat() / height.toFloat()
    val shortSide: Int get() = min(width, height)

    companion object {
        /** Builds the displayed size from encoded size and rotation metadata (0, 90, 180, 270). */
        fun displayed(encodedWidth: Int, encodedHeight: Int, rotationDegrees: Int): VideoSize {
            val r = ((rotationDegrees % 360) + 360) % 360
            return if (r == 90 || r == 270) VideoSize(encodedHeight, encodedWidth)
            else VideoSize(encodedWidth, encodedHeight)
        }
    }
}

/** Output canvas aspect ratios supported in phase 1. */
enum class AspectPreset(val id: String, private val ratioW: Int, private val ratioH: Int) {
    ORIGINAL("original", 0, 0),
    PORTRAIT_9_16("9:16", 9, 16),
    LANDSCAPE_16_9("16:9", 16, 9),
    SQUARE_1_1("1:1", 1, 1),
    PORTRAIT_4_5("4:5", 4, 5);

    /** Fixed ratio (width / height), or null for [ORIGINAL]. */
    val fixedRatio: Float? get() = if (ratioW == 0) null else ratioW.toFloat() / ratioH

    fun ratioFor(source: VideoSize): Float = fixedRatio ?: source.ratio

    companion object {
        fun fromId(id: String?): AspectPreset = entries.firstOrNull { it.id == id } ?: ORIGINAL
    }
}

/** How the source fills the output canvas. */
enum class FrameMode(val id: String) {
    /** Fill the canvas, cropping the overflowing part of the source. */
    CROP("crop"),

    /** Show the whole source, with black bars where needed. */
    FIT("fit");

    companion object {
        fun fromId(id: String?): FrameMode = entries.firstOrNull { it.id == id } ?: CROP
    }
}

/** Rectangle in normalized source coordinates (0..1, y grows downwards). */
data class NormalizedRect(val left: Float, val top: Float, val width: Float, val height: Float) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height
    val isFull: Boolean get() = abs(width - 1f) < 1e-4f && abs(height - 1f) < 1e-4f
}

/**
 * Crop in normalized device coordinates as expected by Media3's `Crop` effect:
 * x and y in -1..1, y grows upwards.
 */
data class NdcCrop(val left: Float, val right: Float, val bottom: Float, val top: Float)

/** Plain float rectangle used for preview layout (pixels). */
data class LayoutRect(val x: Float, val y: Float, val width: Float, val height: Float)

object FrameMath {

    /**
     * Part of the source that stays visible when filling a canvas of [targetRatio] in CROP mode.
     * [pan] (0..1) moves the window along the axis that has extra content; 0.5 is centered.
     */
    fun cropRegion(source: VideoSize, targetRatio: Float, pan: Float = 0.5f): NormalizedRect {
        require(targetRatio > 0f) { "targetRatio must be > 0" }
        val p = pan.coerceIn(0f, 1f)
        val sourceRatio = source.ratio
        return if (sourceRatio > targetRatio) {
            val w = targetRatio / sourceRatio
            NormalizedRect(left = (1f - w) * p, top = 0f, width = w, height = 1f)
        } else {
            val h = sourceRatio / targetRatio
            NormalizedRect(left = 0f, top = (1f - h) * p, width = 1f, height = h)
        }
    }

    /** Converts a normalized rectangle (y down) into NDC (y up). */
    fun toNdc(rect: NormalizedRect): NdcCrop = NdcCrop(
        left = -1f + 2f * rect.left,
        right = -1f + 2f * rect.right,
        bottom = 1f - 2f * rect.bottom,
        top = 1f - 2f * rect.top,
    )

    /** True when the pan control changes anything for this combination. */
    fun hasPanRoom(source: VideoSize, targetRatio: Float, mode: FrameMode): Boolean =
        mode == FrameMode.CROP && !cropRegion(source, targetRatio).isFull

    /** Largest frame of [ratio] that fits inside [maxWidth] x [maxHeight]. */
    fun fitFrame(maxWidth: Float, maxHeight: Float, ratio: Float): Pair<Float, Float> {
        if (maxWidth <= 0f || maxHeight <= 0f) return 0f to 0f
        return if (maxWidth / maxHeight > ratio) (maxHeight * ratio) to maxHeight
        else maxWidth to (maxWidth / ratio)
    }

    /**
     * Where the source video is drawn inside a preview frame of [frameWidth] x [frameHeight].
     * Mirrors exactly what the exporter does so the preview matches the exported file.
     */
    fun contentRect(
        frameWidth: Float,
        frameHeight: Float,
        source: VideoSize,
        mode: FrameMode,
        pan: Float = 0.5f,
    ): LayoutRect {
        val sx = frameWidth / source.width
        val sy = frameHeight / source.height
        val scale = if (mode == FrameMode.CROP) max(sx, sy) else min(sx, sy)
        val w = source.width * scale
        val h = source.height * scale
        return if (mode == FrameMode.CROP) {
            val p = pan.coerceIn(0f, 1f)
            LayoutRect(x = -(w - frameWidth) * p, y = -(h - frameHeight) * p, width = w, height = h)
        } else {
            LayoutRect(x = (frameWidth - w) / 2f, y = (frameHeight - h) / 2f, width = w, height = h)
        }
    }

    /** Output size for a ratio and a short-side resolution (e.g. 1080), rounded to even numbers. */
    fun outputSize(targetRatio: Float, shortSide: Int): VideoSize {
        require(shortSide > 0) { "shortSide must be > 0" }
        return if (targetRatio >= 1f) {
            VideoSize(even(shortSide * targetRatio), even(shortSide.toFloat()))
        } else {
            VideoSize(even(shortSide.toFloat()), even(shortSide / targetRatio))
        }
    }

    private fun even(value: Float): Int {
        val r = value.roundToInt()
        return max(2, if (r % 2 == 0) r else r + 1)
    }
}
