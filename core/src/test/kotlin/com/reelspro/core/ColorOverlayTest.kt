package com.reelspro.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ColorOverlayTest {
    private fun close(a: Float, b: Float, eps: Float = 1e-4f) = assertEquals(a, b, eps)

    @Test
    fun identityLeavesColorsAlone() {
        val t = ColorMath.transformFor(ColorAdjust())
        val out = t.apply(floatArrayOf(0.2f, 0.5f, 0.9f))
        close(0.2f, out[0]); close(0.5f, out[1]); close(0.9f, out[2])
    }

    @Test
    fun monoMakesGray() {
        val out = ColorMath.transformFor(ColorAdjust(filterId = "mono", contrast = -0.1f))
            .apply(floatArrayOf(1f, 0f, 0f))
        close(out[0], out[1]); close(out[1], out[2])
    }

    @Test
    fun brightnessAndWarmthDirection() {
        val bright = ColorMath.transformFor(ColorAdjust(brightness = 1f)).apply(floatArrayOf(0.5f, 0.5f, 0.5f))
        assertTrue(bright[0] > 0.5f)
        val warm = ColorMath.transformFor(ColorAdjust(warmth = 1f)).apply(floatArrayOf(0.5f, 0.5f, 0.5f))
        assertTrue(warm[0] > warm[2])
    }

    @Test
    fun matrixLayoutsAgree() {
        val t = ColorMath.transformFor(ColorAdjust(filterId = "cinema", brightness = 0.3f))
        val rgb = floatArrayOf(0.3f, 0.6f, 0.1f)
        val expected = t.apply(rgb)
        val a = t.toAndroidColorMatrix()
        for (i in 0 until 3) {
            val v = a[i * 5] * rgb[0] + a[i * 5 + 1] * rgb[1] + a[i * 5 + 2] * rgb[2] + a[i * 5 + 4] / 255f
            close(expected[i], v)
        }
        val g = t.toGlMatrix4()
        val v4 = floatArrayOf(rgb[0], rgb[1], rgb[2], 1f)
        for (row in 0 until 3) {
            var v = 0f
            for (col in 0 until 4) v += g[col * 4 + row] * v4[col]
            close(expected[row], v)
        }
    }

    @Test
    fun logoCorners() {
        val logo = LogoItem("p", 200, 100, LogoCorner.TOP_RIGHT, size = 0.2f)
        val (w, h) = OverlayMath.logoSizePx(logo, 1080f)
        close(216f, w); close(108f, h)
        val (cx, cy) = OverlayMath.logoCenter(logo, 1080f, 1920f)
        val margin = 0.04f * 1080f
        close((1080f - margin - 108f) / 1080f, cx)
        close((margin + 54f) / 1920f, cy)
        val (bx, by) = OverlayMath.logoCenter(logo.copy(corner = LogoCorner.BOTTOM_LEFT), 1080f, 1920f)
        assertTrue(bx < 0.5f && by > 0.5f)
    }

    @Test
    fun ndcPoint() {
        assertEquals(0f to 0f, OverlayMath.toNdc(0.5f, 0.5f))
        assertEquals(-1f to 1f, OverlayMath.toNdc(0f, 0f))
    }
}
