package com.reelspro.ai.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import com.reelspro.core.CoverMath
import com.reelspro.core.CoverShape
import com.reelspro.core.CoverStyle
import kotlin.math.roundToInt

/** Draws a cover: the chosen frame cropped to the shape, and the title in one of the styles. */
object CoverRenderer {
    private const val YELLOW = 0xFFFFD400.toInt()
    private const val BAND = 0xFF7C4DFF.toInt()

    /** [scale] shrinks the output (the preview uses less than 1). */
    fun render(
        frame: Bitmap,
        shape: CoverShape,
        center: Float,
        title: String,
        subtitle: String,
        style: CoverStyle,
        scale: Float = 1f,
    ): Bitmap {
        val w = (shape.width * scale).roundToInt().coerceAtLeast(2)
        val h = (shape.height * scale).roundToInt().coerceAtLeast(2)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.BLACK)
        val r = CoverMath.crop(frame.width.toFloat() / frame.height, shape, center)
        val src = Rect(
            (r.left * frame.width).roundToInt(), (r.top * frame.height).roundToInt(),
            (r.right * frame.width).roundToInt(), (r.bottom * frame.height).roundToInt(),
        )
        c.drawBitmap(frame, src, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))

        val text = title.trim()
        val sub = subtitle.trim()
        if (text.isEmpty() && sub.isEmpty()) return out
        val margin = w * 0.07f
        val boxW = (w - 2 * margin).roundToInt()
        val maxH = h * if (shape == CoverShape.WIDE) 0.55f else 0.38f
        val titleLayout = if (text.isEmpty()) null else fit(colored(text, style), boxW, maxH, w * 0.16f, style)
        val subLayout = if (sub.isEmpty()) null else layout(sub, boxW, w * 0.05f, Color.WHITE, Typeface.DEFAULT_BOLD, false)
        val block = (titleLayout?.height ?: 0) + (subLayout?.height?.plus(w * 0.02f)?.toInt() ?: 0)

        val top = when (style) {
            CoverStyle.TOP -> h * 0.08f
            CoverStyle.BAND -> (h - block) / 2f
            CoverStyle.BOTTOM -> h - h * 0.08f - block
        }
        when (style) {
            CoverStyle.BOTTOM -> {
                val p = Paint().apply {
                    shader = LinearGradient(0f, top - h * 0.15f, 0f, h.toFloat(), 0x00000000, 0xE6000000.toInt(), Shader.TileMode.CLAMP)
                }
                c.drawRect(0f, top - h * 0.15f, w.toFloat(), h.toFloat(), p)
            }
            CoverStyle.BAND -> {
                val pad = w * 0.04f
                c.drawRect(RectF(0f, top - pad, w.toFloat(), top + block + pad), Paint().apply { color = BAND })
            }
            CoverStyle.TOP -> {
                val p = Paint().apply {
                    shader = LinearGradient(0f, 0f, 0f, top + block + h * 0.12f, 0xB3000000.toInt(), 0x00000000, Shader.TileMode.CLAMP)
                }
                c.drawRect(0f, 0f, w.toFloat(), top + block + h * 0.12f, p)
            }
        }
        var y = top
        titleLayout?.let {
            c.save(); c.translate(margin, y)
            if (style != CoverStyle.BAND) {
                // Dark outline under the words, so they read on any picture.
                val plain = it.text.toString()
                val outline = StaticLayout.Builder.obtain(plain, 0, plain.length, TextPaint(it.paint).apply {
                    this.style = Paint.Style.STROKE; strokeWidth = it.paint.textSize * 0.12f; color = Color.BLACK
                    strokeJoin = Paint.Join.ROUND
                }, boxW).setAlignment(Layout.Alignment.ALIGN_CENTER).setLineSpacing(0f, 0.92f).setIncludePad(false).build()
                outline.draw(c)
            }
            it.draw(c)
            c.restore()
            y += it.height + w * 0.02f
        }
        subLayout?.let { c.save(); c.translate(margin, y); it.draw(c); c.restore() }
        return out
    }

    private fun colored(text: String, style: CoverStyle): CharSequence {
        val key = CoverMath.keyWord(text) ?: return text
        if (style == CoverStyle.BAND) return text
        val s = SpannableString(text)
        val i = text.indexOf(key)
        if (i >= 0) s.setSpan(ForegroundColorSpan(YELLOW), i, i + key.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return s
    }

    /** Biggest text size (down from [start]) that fits in [maxH]. */
    private fun fit(text: CharSequence, width: Int, maxH: Float, start: Float, style: CoverStyle): StaticLayout {
        var size = start
        while (true) {
            val l = layout(text, width, size, Color.WHITE, Typeface.create(Typeface.DEFAULT, Typeface.BOLD), true)
            if (l.height <= maxH || size < start * 0.25f) return l
            size *= 0.9f
        }
    }

    private fun layout(text: CharSequence, width: Int, size: Float, color: Int, face: Typeface, tight: Boolean): StaticLayout {
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; this.color = color; typeface = face }
        return StaticLayout.Builder.obtain(text, 0, text.length, p, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(0f, if (tight) 0.92f else 1f)
            .setIncludePad(false)
            .build()
    }
}
