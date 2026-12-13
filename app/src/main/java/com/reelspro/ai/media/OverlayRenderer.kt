package com.reelspro.ai.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.reelspro.core.DrawKind
import com.reelspro.core.Drawing
import com.reelspro.core.OverlayMath
import com.reelspro.core.TextItem
import kotlin.math.ceil
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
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

    /**
     * Draws a tactics shape for a frame of [frameW] x [frameH] whose drawing area starts at
     * [areaTop] px and runs to the bottom. Returns the bitmap (only the shape's box, to keep it
     * small) and the box center as a 0..1 point of the whole frame.
     */
    fun renderDrawing(d: Drawing, frameW: Int, frameH: Int, areaTop: Int): Pair<Bitmap, Pair<Float, Float>> {
        val areaH = (frameH - areaTop).coerceAtLeast(1)
        val x1 = d.x1 * frameW; val y1 = areaTop + d.y1 * areaH
        val x2 = d.x2 * frameW; val y2 = areaTop + d.y2 * areaH
        val stroke = strokeFor(frameW)
        val margin = stroke * 6.5f
        val r = hypot(x2 - x1, y2 - y1)
        val left: Float; val top: Float; val right: Float; val bottom: Float
        if (d.kind == DrawKind.CIRCLE) {
            left = x1 - r - margin; right = x1 + r + margin
            top = y1 - r * ELLIPSE - margin; bottom = y1 + r * ELLIPSE + margin
        } else {
            left = min(x1, x2) - margin; right = max(x1, x2) + margin
            top = min(y1, y2) - margin; bottom = max(y1, y2) + margin
        }
        val w = (right - left).roundToInt().coerceIn(2, 4 * frameW)
        val h = (bottom - top).roundToInt().coerceIn(2, 4 * frameH)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.translate(-left, -top)
        drawShape(canvas, d.kind, x1, y1, x2, y2, stroke, d.color)
        return bitmap to (((left + w / 2f) / frameW) to ((top + h / 2f) / frameH))
    }

    /** Line width for drawings on a frame [frameW] px wide. */
    fun strokeFor(frameW: Int): Float = max(3f, frameW * 0.009f)

    /** Draws one shape straight onto [canvas] (the editor preview uses this too). */
    fun drawShape(canvas: Canvas, kind: DrawKind, x1: Float, y1: Float, x2: Float, y2: Float, stroke: Float, color: Int) {
        val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = stroke * 1.9f; strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND; this.color = 0x8C000000.toInt()
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND; this.color = color
        }
        when (kind) {
            DrawKind.CIRCLE -> {
                val r = hypot(x2 - x1, y2 - y1)
                val oval = RectF(x1 - r, y1 - r * ELLIPSE, x1 + r, y1 + r * ELLIPSE)
                canvas.drawOval(oval, shadow); canvas.drawOval(oval, paint)
            }
            DrawKind.LINE -> {
                canvas.drawLine(x1, y1, x2, y2, shadow); canvas.drawLine(x1, y1, x2, y2, paint)
            }
            DrawKind.ARROW -> {
                val head = stroke * 4.5f
                val a = atan2(y2 - y1, x2 - x1)
                val path = Path().apply {
                    moveTo(x2 - head * cos(a - 0.45f), y2 - head * sin(a - 0.45f))
                    lineTo(x2, y2)
                    lineTo(x2 - head * cos(a + 0.45f), y2 - head * sin(a + 0.45f))
                }
                canvas.drawLine(x1, y1, x2, y2, shadow); canvas.drawPath(path, shadow)
                canvas.drawLine(x1, y1, x2, y2, paint); canvas.drawPath(path, paint)
            }
        }
    }

    /** Circles are drawn a bit flat, like a ring on the pitch around a player. */
    const val ELLIPSE = 0.55f

    /** Loads the logo PNG scaled to [targetWidthPx] wide, or null if the file is gone. */
    fun loadLogo(path: String, targetWidthPx: Int, targetHeightPx: Int): Bitmap? {
        val raw = BitmapFactory.decodeFile(path) ?: return null
        val w = targetWidthPx.coerceAtLeast(2)
        val h = targetHeightPx.coerceAtLeast(2)
        if (raw.width == w && raw.height == h) return raw
        return Bitmap.createScaledBitmap(raw, w, h, true).also { if (it !== raw) raw.recycle() }
    }
}
