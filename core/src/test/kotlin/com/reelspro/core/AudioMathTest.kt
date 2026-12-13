package com.reelspro.core

import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AudioMathTest {
    private val loud = 0.2f
    private val quiet = 0.0005f

    /** Levels for [pattern] of (ms, loud?) pieces, 20 ms windows. */
    private fun levels(vararg pattern: Pair<Long, Boolean>): FloatArray =
        pattern.flatMap { (ms, on) -> List((ms / 20).toInt()) { if (on) loud else quiet } }.toFloatArray()

    @Test
    fun findsLongSilenceAndKeepsPaddingAroundSpeech() {
        val l = levels(1000L to true, 1000L to false, 1000L to true)
        val s = SilenceMath.silences(l, 20, SilenceLevel.MEDIUM)
        assertEquals(listOf(MsRange(1120, 1880)), s)
    }

    @Test
    fun shortPausesStay() {
        val l = levels(1000L to true, 400L to false, 1000L to true)
        assertTrue(SilenceMath.silences(l, 20, SilenceLevel.MEDIUM).isEmpty())
    }

    @Test
    fun leadingAndTrailingSilenceKeepPaddingNextToSpeech() {
        val l = levels(800L to false, 1000L to true, 600L to false)
        assertEquals(listOf(MsRange(0, 680), MsRange(1920, 2400)), SilenceMath.silences(l, 20, SilenceLevel.MEDIUM))
    }

    @Test
    fun clickInsideSilenceCountsAsSilence() {
        val l = levels(1000L to true, 500L to false, 40L to true, 500L to false, 1000L to true)
        assertEquals(listOf(MsRange(1120, 1920)), SilenceMath.silences(l, 20, SilenceLevel.MEDIUM))
    }

    @Test
    fun sensitivityChangesWhatIsQuiet() {
        val mid = FloatArray(100) { if (it in 30 until 70) 0.01f else loud } // -40 dB in the middle
        assertTrue(SilenceMath.silences(mid, 20, SilenceLevel.LOW).isEmpty())
        assertEquals(1, SilenceMath.silences(mid, 20, SilenceLevel.MEDIUM).size)
    }

    @Test
    fun keepAndRemap() {
        val keep = SilenceMath.keep(MsRange(0, 3000), listOf(MsRange(1000, 1500), MsRange(2000, 2500)))
        assertEquals(listOf(MsRange(0, 1000), MsRange(1500, 2000), MsRange(2500, 3000)), keep)
        val removed = listOf(MsRange(1000, 1500), MsRange(2000, 2500))
        assertEquals(800L, SilenceMath.remap(800, removed))
        assertEquals(1000L, SilenceMath.remap(1200, removed)) // inside a cut: lands at the cut
        assertEquals(1300L, SilenceMath.remap(1800, removed))
        assertEquals(2000L, SilenceMath.remap(3000, removed))
    }

    @Test
    fun removeSilenceSplitsClipAndMovesTexts() {
        var n = 0
        val c = Clip("a", "u", 5000, 1920, 1080, trimStartMs = 1000, trimEndMs = 5000, speed = 2f,
            transitionOut = Transition(TransitionKind.FADE_BLACK.id, 600))
        val b = Clip("b", "u2", 2000, 1920, 1080)
        val t = Timeline(
            clips = listOf(c, b),
            texts = listOf(TextItem("t", "hi", startMs = 2100, endMs = 2900)),
            audios = listOf(AudioItem(id = "m", uri = "m", durationMs = 1000, startMs = 2500)),
        )
        // Source 2000..3000 is silent: 500 ms of output at 2x, starting at output 500.
        val r = assertNotNull(TimelineOps.removeSilence(t, 0, listOf(MsRange(2000, 3000)), { "n${n++}" }))
        assertEquals(500L, r.removedMs)
        assertEquals(2, r.pieces)
        val clips = r.timeline.clips
        assertEquals(listOf("a", "n0", "b"), clips.map { it.id })
        assertEquals(MsRange(1000, 2000), MsRange(clips[0].trimStartMs, clips[0].trimEndMs))
        assertEquals(MsRange(3000, 5000), MsRange(clips[1].trimStartMs, clips[1].trimEndMs))
        assertEquals(TransitionKind.NONE.id, clips[0].transitionOut.kindId)
        assertEquals(TransitionKind.FADE_BLACK.id, clips[1].transitionOut.kindId)
        assertEquals(t.totalMs - 500, r.timeline.totalMs)
        assertEquals(1600L, r.timeline.texts[0].startMs)
        assertEquals(2000L, r.timeline.audios[0].startMs)
    }

    @Test
    fun removeSilenceRefusesWhenNothingLeftOrNothingCut() {
        val t = Timeline(clips = listOf(Clip("a", "u", 3000, 1920, 1080)))
        assertNull(TimelineOps.removeSilence(t, 0, listOf(MsRange(0, 3000)), { "x" }))
        assertNull(TimelineOps.removeSilence(t, 0, emptyList(), { "x" }))
    }

    private fun rms(a: FloatArray, from: Int, to: Int): Float {
        var s = 0.0
        for (i in from until to) s += a[i] * a[i]
        return sqrt(s / (to - from)).toFloat()
    }

    private fun sine(hz: Double, amp: Float, seconds: Double, rate: Int = 48000) =
        FloatArray((rate * seconds).toInt()) { (amp * sin(2 * PI * hz * it / rate)).toFloat() }

    @Test
    fun enhancerBringsQuietSpeechUp() {
        val x = sine(300.0, 0.03f, 4.0) // about -33 dB RMS
        VoiceEnhancer(48000, 1).process(x, x.size)
        val level = SilenceMath.db(rms(x, 48000 * 3, x.size))
        assertTrue(level in -21f..-16f, "level $level dB")
    }

    @Test
    fun enhancerTurnsLoudSpeechDownAndNeverClips() {
        val x = sine(300.0, 0.99f, 3.0)
        VoiceEnhancer(48000, 1).process(x, x.size)
        assertTrue(x.all { it in -0.999f..0.999f })
        assertTrue(rms(x, 48000 * 2, x.size) < 0.6f)
    }

    /** Strength of [hz] in [a] (from sample [from]), by correlation with a sine and a cosine. */
    private fun tone(a: FloatArray, hz: Double, from: Int, rate: Int = 48000): Double {
        var s = 0.0
        var c = 0.0
        for (i in from until a.size) {
            s += a[i] * sin(2 * PI * hz * i / rate)
            c += a[i] * kotlin.math.cos(2 * PI * hz * i / rate)
        }
        return 2 * sqrt(s * s + c * c) / (a.size - from)
    }

    @Test
    fun enhancerRemovesHumUnderSpeech() {
        val voice = sine(300.0, 0.1f, 3.0)
        val hum = sine(40.0, 0.1f, 3.0)
        val mix = FloatArray(voice.size) { voice[it] + hum[it] }
        VoiceEnhancer(48000, 1).process(mix, mix.size)
        val v = tone(mix, 300.0, 96000)
        val h = tone(mix, 40.0, 96000)
        assertTrue(h < v * 0.3, "hum $h, voice $v")
    }

    @Test
    fun enhancerTurnsDownNoiseBetweenWords() {
        val noise = FloatArray(96000) { ((it * 7919 % 1000) / 1000f - 0.5f) * 0.002f } // about -65 dB
        val n0 = rms(noise, 48000, noise.size)
        VoiceEnhancer(48000, 1).process(noise, noise.size)
        assertTrue(rms(noise, 48000, noise.size) < n0 * 0.5f)
    }

    @Test
    fun enhancerWorksOnStereo() {
        val mono = sine(300.0, 0.03f, 3.0)
        val st = FloatArray(mono.size * 2) { mono[it / 2] }
        VoiceEnhancer(48000, 2).process(st, mono.size)
        val l = FloatArray(mono.size) { st[it * 2] }
        val r = FloatArray(mono.size) { st[it * 2 + 1] }
        assertEquals(rms(l, 96000, l.size), rms(r, 96000, r.size), 1e-4f)
        assertTrue(rms(l, 96000, l.size) > 0.06f)
    }
}
