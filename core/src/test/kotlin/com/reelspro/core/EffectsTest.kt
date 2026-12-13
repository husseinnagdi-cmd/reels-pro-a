package com.reelspro.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EffectsTest {
    private fun clip(id: String, ms: Long, tr: TransitionKind = TransitionKind.NONE, d: Long = 1000) =
        Clip(id = id, uri = "u$id", durationMs = ms, width = 1920, height = 1080, transitionOut = Transition(tr.id, d))

    @Test
    fun rotationSwapsSourceSize() {
        val c = clip("a", 1000).copy(rotation = 90)
        assertEquals(VideoSize(1080, 1920), c.source)
        val t = TimelineOps.rotateClockwise(Timeline(listOf(c)), 0)
        assertEquals(180, t.clips[0].rotation)
        assertEquals(0, TimelineOps.rotateClockwise(TimelineOps.rotateClockwise(t, 0), 0).clips[0].rotation)
    }

    @Test
    fun fadeBlackIsSymmetricAroundTheCut() {
        val t = Timeline(listOf(clip("a", 4000, TransitionKind.FADE_BLACK, 1000), clip("b", 4000)))
        assertEquals(0f, EffectMath.clipFx(t, 0, 3000).fade)
        assertEquals(0.5f, EffectMath.clipFx(t, 0, 3750).fade, 0.01f)
        assertEquals(1f, EffectMath.clipFx(t, 0, 4000).fade, 0.01f)
        assertEquals(1f, EffectMath.clipFx(t, 1, 0).fade, 0.01f)
        assertEquals(0.5f, EffectMath.clipFx(t, 1, 250).fade, 0.01f)
        assertEquals(0f, EffectMath.clipFx(t, 1, 600).fade)
        assertEquals(0f, EffectMath.clipFx(t, 1, 0).gain, 0.01f)
        // Last clip has no outgoing transition even if one is set.
        val last = Timeline(listOf(clip("a", 4000), clip("b", 4000, TransitionKind.FADE_WHITE)))
        assertEquals(0f, EffectMath.clipFx(last, 1, 3990).fade)
        assertTrue(EffectMath.isStatic(last, 1))
    }

    @Test
    fun shortClipsLimitTheTransition() {
        val t = Timeline(listOf(clip("a", 400, TransitionKind.FADE_WHITE, 2000), clip("b", 4000)))
        // Half of the shorter clip: 200 ms on each side.
        assertEquals(0f, EffectMath.clipFx(t, 1, 200).fade)
        val fx = EffectMath.clipFx(t, 1, 100)
        assertEquals(0.5f, fx.fade, 0.01f)
        assertTrue(fx.fadeWhite)
        val m = fx.fadeTransform()!!
        val white = m.apply(floatArrayOf(0f, 0f, 0f))
        assertEquals(0.5f, white[0], 0.01f)
    }

    @Test
    fun kenBurnsAndZoomScale() {
        val c = clip("a", 2000).copy(kenBurns = true, zoom = 2f)
        val t = Timeline(listOf(c))
        assertEquals(2f, EffectMath.clipFx(t, 0, 0).scale, 0.001f)
        assertEquals(2f * (1f + EffectMath.KEN_BURNS_ZOOM), EffectMath.clipFx(t, 0, 2000).scale, 0.001f)
        assertEquals(3f, TimelineOps.setZoom(t, 0, 9f).clips[0].zoom)
    }

    @Test
    fun audioSegmentsLoopAndStopAtTheEnd() {
        val a = AudioItem(id = "m", uri = "u", durationMs = 3000, startMs = 1000, trimStartMs = 500, trimEndMs = 2500, loop = true)
        val segs = a.segments(6000)
        assertEquals(3, segs.size)
        assertEquals(AudioSegment(500, 2500, 1000), segs[0])
        assertEquals(AudioSegment(500, 2500, 3000), segs[1])
        assertEquals(AudioSegment(500, 1500, 5000), segs[2])
        assertEquals(6000, a.endMs(6000))
        assertEquals(700L, a.sourceAt(3200, 6000))
        assertNull(a.sourceAt(500, 6000))
        assertEquals(1, a.copy(loop = false).segments(6000).size)
        assertTrue(a.copy(startMs = 7000).segments(6000).isEmpty())
    }

    @Test
    fun audioFadeGain() {
        val a = AudioItem(id = "v", uri = "u", durationMs = 4000, startMs = 0, fadeMs = 1000)
        assertEquals(0f, a.fadeGainAt(0, 10_000), 0.01f)
        assertEquals(0.5f, a.fadeGainAt(500, 10_000), 0.01f)
        assertEquals(1f, a.fadeGainAt(2000, 10_000), 0.01f)
        assertEquals(0.5f, a.fadeGainAt(3500, 10_000), 0.01f)
    }

    @Test
    fun imageClipsKeepSpeedAndJsonRoundTrips() {
        val img = Clip("i", "file:///x.jpg", Clip.IMAGE_MAX_MS, 1000, 1500, hasAudio = false,
            trimEndMs = Clip.IMAGE_DEFAULT_MS, kindId = Clip.KIND_IMAGE, mimeType = "image/jpeg")
        val t = Timeline(listOf(img), audios = listOf(AudioItem(id = "m", uri = "u", durationMs = 5000)))
        assertEquals(3000, t.totalMs)
        assertEquals(1f, TimelineOps.setSpeed(t, 0, 4f).clips[0].speed)
        val back = Timeline.fromJson(t.toJson())
        assertEquals(t, back)
        // Phase 2A projects (no new fields) still load.
        val old = Timeline.fromJson("""{"clips":[{"id":"a","uri":"u","durationMs":1000,"width":10,"height":20}]}""")
        assertEquals(Clip.KIND_VIDEO, old.clips[0].kindId)
        assertTrue(old.audios.isEmpty())
    }

    @Test
    fun normalizeKeepsAudioInsideTheVideo() {
        val t = Timeline(listOf(clip("a", 3000)), audios = listOf(AudioItem(id = "v", uri = "u", durationMs = 2000, startMs = 9000, volume = 5f)))
        val n = TimelineOps.normalize(t)
        assertEquals(2900, n.audios[0].startMs)
        assertEquals(2f, n.audios[0].volume)
    }
}
