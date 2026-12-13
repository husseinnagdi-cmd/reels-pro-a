package com.reelspro.ai.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.reelspro.core.OverlayMath
import com.reelspro.core.TextItem
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Draws overlays into bitmaps. The preview and the exporter both use these bitmaps, at their own
 * frame size, so a text looks the same on screen and in the MP4.
 */
object OverlayRenderer {

    /**
     * Renders [item] for a frame of [frameWidthPx] x [frameHeightPx]. The bitmap is the text box
     * only (text plus padding and optional background); its center goes at (item.x, item.y).
     */
    fun renderText(item: TextItem, frameWidthPx: Int, frameHeightPx: Int): Bitmap {
        val fontPx = OverlayMath.fontPx(item, frameHeightPx.toFloat()).coerceAtLeast(6f)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = item.color
            textSize = fontPx
            typeface = if (item.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        val pad = OverlayMath.TEXT_PADDING * fontPx
        val maxTextWidth = max(1, (frameWidthPx * 0.9f - 2 * pad).roundToInt())
        val text = item.text.ifEmpty { " " }
        val natural = ceil(Layout.getDesiredWidth(text, paint)).toInt().coerceAtLeast(1)
        val layoutWidth = natural.coerceAtMost(maxTextWidth)
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, layoutWidth)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(false)
            .build()
        val w = (layoutWidth + 2 * pad).roundToInt().coerceAtLeast(2)
        val h = (layout.height + 2 * pad).roundToInt().coerceAtLeast(2)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        if (android.graphics.Color.alpha(item.background) > 0) {
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = item.background }
            val r = fontPx * 0.25f
            canvas.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), r, r, bg)
        } else {
            // Soft shadow keeps plain text readable on bright video.
            paint.setShadowLayer(fontPx * 0.08f, 0f, fontPx * 0.04f, 0x99000000.toInt())
        }
        canvas.translate(pad, pad)
        layout.draw(canvas)
        return bitmap
    }

    /** Loads the logo PNG scaled to [targetWidthPx] wide, or null if the file is gone. */
    fun loadLogo(path: String, targetWidthPx: Int, targetHeightPx: Int): Bitmap? {
        val raw = BitmapFactory.decodeFile(path) ?: return null
        val w = targetWidthPx.coerceAtLeast(2)
        val h = targetHeightPx.coerceAtLeast(2)
        if (raw.width == w && raw.height == h) return raw
        return Bitmap.createScaledBitmap(raw, w, h, true).also { if (it !== raw) raw.recycle() }
    }
}
