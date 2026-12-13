package com.reelspro.core

/** Placement rules shared by the preview and the exporter, so both draw overlays in the same spot. */
object OverlayMath {
    /** Margin from the frame edges, as a fraction of the frame's short side. */
    const val LOGO_MARGIN = 0.04f

    /** Text box padding as a fraction of the font size. */
    const val TEXT_PADDING = 0.35f

    fun fontPx(item: TextItem, frameHeightPx: Float): Float = item.size * frameHeightPx

    /** NDC point (x right, y up, -1..1) for a normalized point (0..1, y down). */
    fun toNdc(x: Float, y: Float): Pair<Float, Float> = (2f * x - 1f) to (1f - 2f * y)

    /** Logo size in pixels inside a frame, keeping the image aspect ratio. */
    fun logoSizePx(logo: LogoItem, frameW: Float): Pair<Float, Float> {
        val w = logo.size.coerceIn(0.05f, 0.6f) * frameW
        val h = w * logo.imageHeight / logo.imageWidth.coerceAtLeast(1)
        return w to h
    }

    /** Normalized center (0..1, y down) of the logo inside a frame. */
    fun logoCenter(logo: LogoItem, frameW: Float, frameH: Float): Pair<Float, Float> {
        val (w, h) = logoSizePx(logo, frameW)
        val margin = LOGO_MARGIN * minOf(frameW, frameH)
        val left = logo.corner == LogoCorner.TOP_LEFT || logo.corner == LogoCorner.BOTTOM_LEFT
        val top = logo.corner == LogoCorner.TOP_LEFT || logo.corner == LogoCorner.TOP_RIGHT
        val cx = if (left) margin + w / 2f else frameW - margin - w / 2f
        val cy = if (top) margin + h / 2f else frameH - margin - h / 2f
        return (cx / frameW) to (cy / frameH)
    }
}
