package com.reelspro.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.math.tanh

/** A time range [startMs, endMs). */
data class MsRange(val startMs: Long, val endMs: Long) {
    val lengthMs: Long get() = endMs - startMs
}

/** How eagerly quiet parts count as silence. */
enum class SilenceLevel(val id: String, val thresholdDb: Float) {
    /** Only near-total silence. */
    LOW("low", -46f),
    MEDIUM("medium", -38f),
    /** Also removes quiet breathing and room noise. */
    HIGH("high", -31f);

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: MEDIUM
    }
}

/**
 * Fine control over what counts as silence. [thresholdDb]: quieter than this is silence.
 * [minSilenceMs]: shorter pauses stay. [paddingMs]: quiet kept next to speech.
 * [minSoundMs]: sounds shorter than this between pauses (breaths, clicks, taps) are cut too.
 */
data class SilenceSettings(
    val thresholdDb: Float = SilenceLevel.MEDIUM.thresholdDb,
    val minSilenceMs: Long = SilenceMath.MIN_SILENCE_MS,
    val paddingMs: Long = SilenceMath.KEEP_MS,
    val minSoundMs: Long = SilenceMath.MIN_SOUND_MS,
) {
    fun clamped() = SilenceSettings(
        thresholdDb.coerceIn(MIN_DB, MAX_DB),
        minSilenceMs.coerceIn(MIN_SILENCE_RANGE.first, MIN_SILENCE_RANGE.last),
        paddingMs.coerceIn(PADDING_RANGE.first, PADDING_RANGE.last),
        minSoundMs.coerceIn(MIN_SOUND_RANGE.first, MIN_SOUND_RANGE.last),
    )

    companion object {
        const val MIN_DB = -60f
        const val MAX_DB = -20f
        val MIN_SILENCE_RANGE = 200L..3000L
        val PADDING_RANGE = 0L..500L
        val MIN_SOUND_RANGE = 40L..600L

        /** Breaths and short noises: sounds up to this long between pauses are cut. */
        const val BREATHS_MS = 350L

        fun of(level: SilenceLevel) = SilenceSettings(thresholdDb = level.thresholdDb)
    }
}

/**
 * Finding silence in a clip's sound. [levels] are root-mean-square levels (0..1) of
 * consecutive windows of [windowMs] each, counted from the start of the analysed range.
 */
object SilenceMath {
    const val WINDOW_MS = 20

    /** Shorter quiet stretches are natural pauses and stay. */
    const val MIN_SILENCE_MS = 500L

    /** Quiet left on each side of speech so words are not clipped. */
    const val KEEP_MS = 120L

    /** Speech shorter than this between two silences is a click, not speech. */
    const val MIN_SOUND_MS = 120L

    fun db(level: Float): Float = if (level <= 1e-6f) -120f else 20f * log10(level)

    /** Silent ranges, in ms from the start of [levels], that can be cut out. */
    fun silences(levels: FloatArray, windowMs: Int, level: SilenceLevel): List<MsRange> =
        silences(levels, windowMs, SilenceSettings.of(level))

    /** Silent ranges with [settings], in ms from the start of [levels]. */
    fun silences(levels: FloatArray, windowMs: Int, settings: SilenceSettings): List<MsRange> {
        if (levels.isEmpty()) return emptyList()
        val st = settings.clamped()
        val total = levels.size.toLong() * windowMs
        val quiet = BooleanArray(levels.size) { db(levels[it]) < st.thresholdDb }
        // Short bursts of sound inside silence (clicks, breaths) count as silence.
        val minSoundWindows = (st.minSoundMs / windowMs).toInt()
        var i = 0
        while (i < quiet.size) {
            if (quiet[i]) { i++; continue }
            var j = i
            while (j < quiet.size && !quiet[j]) j++
            if (j - i < minSoundWindows && i > 0 && j < quiet.size) {
                for (k in i until j) quiet[k] = true
            }
            i = j
        }
        val pad = st.paddingMs
        val out = mutableListOf<MsRange>()
        i = 0
        while (i < quiet.size) {
            if (!quiet[i]) { i++; continue }
            var j = i
            while (j < quiet.size && quiet[j]) j++
            val runStart = i.toLong() * windowMs
            val runEnd = j.toLong() * windowMs
            if (runEnd - runStart >= st.minSilenceMs) {
                // Keep a little quiet around speech, but not at the very start or end of the clip.
                val s = if (runStart == 0L) 0L else runStart + pad
                val e = if (runEnd >= total) total else runEnd - pad
                if (e - s >= max(MIN_CUT_MS, st.minSilenceMs - 2 * pad)) out += MsRange(s, e)
            }
            i = j
        }
        return out
    }

    /** Cuts shorter than this are not worth making. */
    const val MIN_CUT_MS = 100L

    /** Parts of [whole] left after taking out [cuts] (sorted, possibly overlapping). */
    fun keep(whole: MsRange, cuts: List<MsRange>): List<MsRange> {
        val out = mutableListOf<MsRange>()
        var at = whole.startMs
        for (c in cuts.sortedBy { it.startMs }) {
            val s = max(c.startMs, whole.startMs)
            val e = min(c.endMs, whole.endMs)
            if (e <= s) continue
            if (s > at) out += MsRange(at, s)
            at = max(at, e)
        }
        if (at < whole.endMs) out += MsRange(at, whole.endMs)
        return out
    }

    /** Where timeline time [ms] lands after [removed] (sorted, non-overlapping) is cut out. */
    fun remap(ms: Long, removed: List<MsRange>): Long {
        var shift = 0L
        for (r in removed) {
            when {
                ms >= r.endMs -> shift += r.lengthMs
                ms > r.startMs -> return r.startMs - shift
                else -> break
            }
        }
        return ms - shift
    }
}

/**
 * Voice clean-up for speech: removes rumble and hum below ~90 Hz, turns down background noise
 * between words, brings quiet or loud speakers to an even level, and keeps peaks from clipping.
 * Works on interleaved float samples (-1..1) and keeps state between calls, so feed it one
 * continuous stream and call [reset] at a seek.
 */
class VoiceEnhancer(private val sampleRate: Int, private val channels: Int) {
    private companion object {
        const val HIGH_PASS_HZ = 90.0
        const val GATE_DB = -52f
        const val GATE_FLOOR = 0.2f // about -14 dB
        const val TARGET_DB = -18f
        const val MAX_BOOST_DB = 18f
        const val MAX_CUT_DB = -8f
        const val LIMIT = 0.89f // about -1 dBFS
    }

    // High-pass biquad (Butterworth), one state per channel.
    private val b0: Double
    private val b1: Double
    private val b2: Double
    private val a1: Double
    private val a2: Double
    private val x1 = DoubleArray(channels)
    private val x2 = DoubleArray(channels)
    private val y1 = DoubleArray(channels)
    private val y2 = DoubleArray(channels)

    private fun coeff(ms: Double) = exp(-1.0 / (sampleRate * ms / 1000.0)).toFloat()
    private val fastAttack = coeff(5.0)
    private val fastRelease = coeff(120.0)
    private val slowAttack = coeff(400.0)
    private val slowRelease = coeff(1200.0)
    private val gainSmooth = coeff(60.0)

    private var fastEnv = 0f
    /** Speech loudness (power); negative until the first speech is heard. */
    private var slowPower = -1f
    private var gateGain = 1f
    private var agcGain = 1f

    init {
        val k = tan(PI * HIGH_PASS_HZ / sampleRate)
        val q = 1 / sqrt(2.0)
        val norm = 1 / (1 + k / q + k * k)
        b0 = norm
        b1 = -2 * norm
        b2 = norm
        a1 = 2 * (k * k - 1) * norm
        a2 = (1 - k / q + k * k) * norm
    }

    fun reset() {
        x1.fill(0.0); x2.fill(0.0); y1.fill(0.0); y2.fill(0.0)
        fastEnv = 0f
        slowPower = -1f
        gateGain = 1f
        agcGain = 1f
    }

    /** Processes [frames] frames of [buf] in place. */
    fun process(buf: FloatArray, frames: Int) {
        val gateLevel = 10f.pow(GATE_DB / 20f)
        val target = 10f.pow(TARGET_DB / 20f)
        val maxGain = 10f.pow(MAX_BOOST_DB / 20f)
        val minGain = 10f.pow(MAX_CUT_DB / 20f)
        for (f in 0 until frames) {
            val base = f * channels
            var peak = 0f
            var power = 0f
            for (c in 0 until channels) {
                val x = buf[base + c].toDouble()
                val y = b0 * x + b1 * x1[c] + b2 * x2[c] - a1 * y1[c] - a2 * y2[c]
                x2[c] = x1[c]; x1[c] = x
                y2[c] = y1[c]; y1[c] = y
                val v = y.toFloat()
                buf[base + c] = v
                peak = max(peak, abs(v))
                power += v * v
            }
            power /= channels
            // Fast envelope drives the noise gate.
            fastEnv = if (peak > fastEnv) fastAttack * fastEnv + (1 - fastAttack) * peak
            else fastRelease * fastEnv + (1 - fastRelease) * peak
            val gateOpen = fastEnv > gateLevel
            val gateTarget = if (gateOpen) 1f else GATE_FLOOR
            gateGain = gainSmooth * gateGain + (1 - gainSmooth) * gateTarget
            // Slow loudness follows speech only, so pauses don't pump the level up.
            if (gateOpen && slowPower < 0f) {
                slowPower = power
            } else if (gateOpen) {
                slowPower = if (power > slowPower) slowAttack * slowPower + (1 - slowAttack) * power
                else slowRelease * slowPower + (1 - slowRelease) * power
            }
            val level = if (slowPower < 0f) target else sqrt(max(slowPower, 1e-10f))
            val wanted = (target / level).coerceIn(minGain, maxGain)
            agcGain = gainSmooth * agcGain + (1 - gainSmooth) * wanted
            val g = gateGain * agcGain
            for (c in 0 until channels) {
                val v = buf[base + c] * g
                // Soft limiter: untouched below the limit, rounded off above it.
                buf[base + c] = if (abs(v) <= LIMIT) v
                else Math.copySign(LIMIT + (1 - LIMIT) * tanh(((abs(v) - LIMIT) / (1 - LIMIT)).toDouble()).toFloat(), v)
            }
        }
    }
}
