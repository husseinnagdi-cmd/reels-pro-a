package com.reelspro.core

import kotlinx.serialization.Serializable

/** Ready-made looks. Each one is a set of slider offsets added to the user's sliders. */
enum class FilterPreset(
    val id: String,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val warmth: Float = 0f,
) {
    NONE("none"),
    VIVID("vivid", contrast = 0.15f, saturation = 0.4f),
    WARM("warm", saturation = 0.1f, warmth = 0.6f),
    COOL("cool", warmth = -0.6f),
    CINEMA("cinema", contrast = 0.25f, saturation = -0.25f, warmth = 0.15f),
    FADE("fade", brightness = 0.08f, contrast = -0.3f, saturation = -0.15f),
    MONO("mono", contrast = 0.1f, saturation = -1f);

    companion object {
        fun fromId(id: String?): FilterPreset = entries.firstOrNull { it.id == id } ?: NONE
    }
}

/** Global color settings. Sliders go from -1 to 1, 0 means unchanged. */
@Serializable
data class ColorAdjust(
    val filterId: String = FilterPreset.NONE.id,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val warmth: Float = 0f,
) {
    val filter: FilterPreset get() = FilterPreset.fromId(filterId)
    val isIdentity: Boolean
        get() = filter == FilterPreset.NONE && brightness == 0f && contrast == 0f &&
            saturation == 0f && warmth == 0f
}

/**
 * Affine color transform on normalized RGB (0..1): out = M * rgb + offset.
 * Stored row-major as 3 rows of [r, g, b, offset].
 */
class ColorTransform(val m: FloatArray) {
    init {
        require(m.size == 12)
    }

    operator fun get(row: Int, col: Int): Float = m[row * 4 + col]

    /** this applied after [other]. */
    fun after(other: ColorTransform): ColorTransform {
        val r = FloatArray(12)
        for (i in 0 until 3) {
            for (j in 0 until 3) {
                var s = 0f
                for (k in 0 until 3) s += this[i, k] * other[k, j]
                r[i * 4 + j] = s
            }
            var o = this[i, 3]
            for (k in 0 until 3) o += this[i, k] * other[k, 3]
            r[i * 4 + 3] = o
        }
        return ColorTransform(r)
    }

    fun apply(rgb: FloatArray): FloatArray = FloatArray(3) { i ->
        this[i, 0] * rgb[0] + this[i, 1] * rgb[1] + this[i, 2] * rgb[2] + this[i, 3]
    }

    /** Android `ColorMatrix` layout: 4x5 row-major, offsets in 0..255. */
    fun toAndroidColorMatrix(): FloatArray {
        val a = FloatArray(20)
        for (i in 0 until 3) {
            for (j in 0 until 3) a[i * 5 + j] = this[i, j]
            a[i * 5 + 4] = this[i, 3] * 255f
        }
        a[18] = 1f
        return a
    }

    /**
     * Media3 `RgbMatrix` layout: 4x4 column-major applied to (r, g, b, a). Video alpha is 1,
     * so the offsets go in the alpha column.
     */
    fun toGlMatrix4(): FloatArray {
        val g = FloatArray(16)
        for (col in 0 until 3) for (row in 0 until 3) g[col * 4 + row] = this[row, col]
        for (row in 0 until 3) g[12 + row] = this[row, 3]
        g[15] = 1f
        return g
    }

    companion object {
        val IDENTITY = ColorTransform(floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f))
    }
}

object ColorMath {
    private const val LR = 0.2126f
    private const val LG = 0.7152f
    private const val LB = 0.0722f

    fun brightness(b: Float): ColorTransform {
        val o = b * 0.25f
        return ColorTransform(floatArrayOf(1f, 0f, 0f, o, 0f, 1f, 0f, o, 0f, 0f, 1f, o))
    }

    fun contrast(c: Float): ColorTransform {
        val k = 1f + c * 0.6f
        val o = (1f - k) * 0.5f
        return ColorTransform(floatArrayOf(k, 0f, 0f, o, 0f, k, 0f, o, 0f, 0f, k, o))
    }

    fun saturation(s: Float): ColorTransform {
        val v = (1f + s).coerceAtLeast(0f)
        val iv = 1f - v
        return ColorTransform(
            floatArrayOf(
                LR * iv + v, LG * iv, LB * iv, 0f,
                LR * iv, LG * iv + v, LB * iv, 0f,
                LR * iv, LG * iv, LB * iv + v, 0f,
            ),
        )
    }

    fun warmth(w: Float): ColorTransform {
        val r = 1f + 0.12f * w
        val b = 1f - 0.12f * w
        return ColorTransform(floatArrayOf(r, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, b, 0f))
    }

    /** The whole look: preset plus sliders, applied as brightness, contrast, saturation, warmth. */
    fun transformFor(adj: ColorAdjust): ColorTransform {
        if (adj.isIdentity) return ColorTransform.IDENTITY
        val p = adj.filter
        val b = (adj.brightness + p.brightness).coerceIn(-1f, 1f)
        val c = (adj.contrast + p.contrast).coerceIn(-1f, 1f)
        val s = (adj.saturation + p.saturation).coerceIn(-1f, 1f)
        val w = (adj.warmth + p.warmth).coerceIn(-1f, 1f)
        return warmth(w).after(saturation(s)).after(contrast(c)).after(brightness(b))
    }
}
