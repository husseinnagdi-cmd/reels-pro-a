package com.reelspro.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.reelspro.ai.media.CompositionBuilder
import com.reelspro.ai.media.VideoExporter
import com.reelspro.ai.media.AudioLevels
import com.reelspro.ai.media.HighlightAnalyzer
import com.reelspro.ai.media.ReframeAnalyzer
import com.reelspro.ai.media.AudioDecoder
import com.reelspro.ai.media.CaptionMaker
import com.reelspro.ai.media.SpeechEngine
import com.reelspro.core.HighlightMath
import com.reelspro.core.HighlightMode
import com.reelspro.core.AudioItem
import com.reelspro.core.MsRange
import com.reelspro.core.SilenceLevel
import com.reelspro.core.SilenceMath
import com.reelspro.core.TimelineOps
import com.reelspro.core.Clip
import com.reelspro.core.Transition
import com.reelspro.core.TransitionKind
import com.reelspro.core.ColorAdjust
import com.reelspro.core.ExportResolution
import com.reelspro.core.FilterPreset
import com.reelspro.core.LogoCorner
import com.reelspro.core.LogoItem
import com.reelspro.core.OverlayMath
import com.reelspro.core.TextItem
import com.reelspro.core.SplitMath
import com.reelspro.core.RazorMath
import com.reelspro.ai.ui.editor.EditorViewModel
import com.reelspro.core.Drawing
import com.reelspro.core.DrawKind
import com.reelspro.core.Timeline
import com.reelspro.core.VideoCodec
import kotlinx.coroutines.MainScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteOrder
import kotlin.math.sqrt
import kotlin.math.abs

/**
 * Runs real exports on a device or emulator and checks the MP4 that comes out:
 * clip order, trim, speed, size, audio, a timed text, the logo and a colour filter.
 */
@RunWith(AndroidJUnit4::class)
class ExportTest {

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val testContext: Context = InstrumentationRegistry.getInstrumentation().context

    private fun asset(name: String): File {
        val out = File(context.filesDir, "test-$name")
        testContext.assets.open(name).use { input -> FileOutputStream(out).use { input.copyTo(it) } }
        return out
    }

    private fun export(timeline: Timeline, name: String): File {
        val out = File(context.cacheDir, name)
        val exporter = VideoExporter(context, MainScope())
        val request = VideoExporter.Request(
            timeline = timeline,
            resolution = ExportResolution.P480,
            codec = VideoCodec.H264,
            bitrateBps = 2_000_000,
            fileName = name,
            keepFile = out,
        )
        InstrumentationRegistry.getInstrumentation().runOnMainSync { exporter.start(request) }
        val deadline = System.currentTimeMillis() + 180_000
        while (System.currentTimeMillis() < deadline) {
            when (val s = exporter.state.value) {
                is VideoExporter.State.Success -> {
                    Log.i(TAG, "$name exported: ${s.sizeBytes} bytes")
                    return out
                }
                is VideoExporter.State.Failed -> fail("Export failed: ${s.detail}")
                VideoExporter.State.Cancelled -> fail("Export cancelled")
                else -> Thread.sleep(200)
            }
        }
        fail("Export timed out")
        error("unreachable")
    }

    private fun frame(file: File, atMs: Long): Bitmap {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(file.absolutePath)
            val b = r.getFrameAtTime(atMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
                ?: error("No frame at $atMs ms")
            Log.i(TAG, "frame @${atMs}ms is ${b.width}x${b.height}")
            return b
        } finally {
            r.release()
        }
    }

    private fun pixel(file: File, atMs: Long, fx: Float, fy: Float): Int {
        val b = frame(file, atMs)
        val p = b.getPixel((fx * (b.width - 1)).toInt(), (fy * (b.height - 1)).toInt())
        Log.i(TAG, "pixel @${atMs}ms (${fx},${fy}) = r${Color.red(p)} g${Color.green(p)} b${Color.blue(p)}")
        return p
    }

    private fun assertColor(expected: Int, actual: Int, what: String, tolerance: Int = 60) {
        val ok = abs(Color.red(expected) - Color.red(actual)) <= tolerance &&
            abs(Color.green(expected) - Color.green(actual)) <= tolerance &&
            abs(Color.blue(expected) - Color.blue(actual)) <= tolerance
        assertTrue(
            "$what: expected r${Color.red(expected)} g${Color.green(expected)} b${Color.blue(expected)}, " +
                "got r${Color.red(actual)} g${Color.green(actual)} b${Color.blue(actual)}",
            ok,
        )
    }

    private fun meta(file: File, key: Int): String? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(file.absolutePath); r.extractMetadata(key)
        } finally {
            r.release()
        }
    }

    private fun hasAudioTrack(file: File): Boolean {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(file.absolutePath)
            return (0 until ex.trackCount).any {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            }
        } finally {
            ex.release()
        }
    }

    private fun clips(): List<Clip> {
        val green = asset("green.mp4")
        val blue = asset("blue.mp4")
        return listOf(
            // 3 s green, trimmed to 0.5–2.5 s and played at ×2 → 1 s in the output.
            Clip("g", Uri.fromFile(green).toString(), 3000, 640, 360, trimStartMs = 500, trimEndMs = 2500, speed = 2f),
            // 2 s blue at normal speed.
            Clip("b", Uri.fromFile(blue).toString(), 2000, 360, 640),
        )
    }

    @Test
    fun multiClipExportWithSpeedTextAndLogo() {
        val logoFile = File(context.filesDir, "test-logo.png")
        val logoBmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.YELLOW) }
        FileOutputStream(logoFile).use { logoBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val logo = LogoItem(logoFile.absolutePath, 64, 64, corner = LogoCorner.TOP_LEFT, size = 0.3f, opacity = 1f)

        val timeline = Timeline(
            clips = clips(),
            texts = listOf(
                TextItem(
                    id = "t", text = "██████", startMs = 1500, endMs = 2500,
                    x = 0.5f, y = 0.5f, size = 0.1f, color = Color.RED, background = Color.RED, bold = true,
                )
            ),
            logo = logo,
            aspectId = "9:16",
            modeId = "fit",
        )
        assertEquals(3000L, timeline.totalMs)
        val out = export(timeline, "export-test-1.mp4")
        val expected = CompositionBuilder.outputSize(timeline, ExportResolution.P480.shortSide)

        // Some encoders only take landscape sizes, so Media3 may store a portrait video as
        // landscape plus a rotation flag. Players apply the flag; compare the displayed size.
        val codedW = meta(out, MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)!!.toInt()
        val codedH = meta(out, MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)!!.toInt()
        val rotation = meta(out, MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        Log.i(TAG, "coded ${codedW}x$codedH rotation $rotation")
        val (w, h) = if (rotation % 180 == 0) codedW to codedH else codedH to codedW
        assertEquals("width", expected.width, w)
        assertEquals("height", expected.height, h)
        val duration = meta(out, MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        assertTrue("duration $duration ms, expected about 3000", abs(duration - 3000) <= 200)
        assertTrue("output has an audio track", hasAudioTrack(out))

        // Clip order and speed: green for the first second, blue afterwards.
        assertColor(Color.rgb(0, 192, 0), pixel(out, 500, 0.5f, 0.5f), "green clip at 0.5 s")
        assertColor(Color.rgb(0, 0, 224), pixel(out, 1200, 0.5f, 0.5f), "blue clip at 1.2 s")
        // Timed text: red box only between 1.5 s and 2.5 s.
        assertColor(Color.RED, pixel(out, 2000, 0.5f, 0.5f), "text at 2.0 s")
        assertColor(Color.rgb(0, 0, 224), pixel(out, 2800, 0.5f, 0.5f), "no text at 2.8 s")
        // Logo in the top-left corner for the whole video.
        val (cx, cy) = OverlayMath.logoCenter(logo, w.toFloat(), h.toFloat()) // fractions of the frame
        assertColor(Color.YELLOW, pixel(out, 300, cx, cy), "logo at 0.3 s")
        assertColor(Color.YELLOW, pixel(out, 2800, cx, cy), "logo at 2.8 s")
    }

    @Test
    fun monoFilterRemovesColor() {
        val timeline = Timeline(
            clips = clips().take(1),
            color = ColorAdjust(filterId = FilterPreset.MONO.id),
            aspectId = "16:9",
            modeId = "crop",
        )
        val out = export(timeline, "export-test-2.mp4")
        val p = pixel(out, 500, 0.5f, 0.5f)
        val spread = maxOf(Color.red(p), Color.green(p), Color.blue(p)) - minOf(Color.red(p), Color.green(p), Color.blue(p))
        assertTrue("mono pixel should be grey, spread was $spread", spread <= 30)
        assertTrue("mono pixel should not be black", Color.green(p) > 40)
    }

    /** Root-mean-square level (0..1) of the decoded sound between two times. */
    private fun rms(file: File, fromMs: Long, toMs: Long): Double {
        val ex = MediaExtractor()
        ex.setDataSource(file.absolutePath)
        val track = (0 until ex.trackCount).first {
            ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        }
        ex.selectTrack(track)
        val fmt = ex.getTrackFormat(track)
        val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(fmt, null, null, 0)
        codec.start()
        var sum = 0.0
        var n = 0L
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        val deadline = System.currentTimeMillis() + 30_000
        while (!outputDone && System.currentTimeMillis() < deadline) {
            if (!inputDone) {
                val i = codec.dequeueInputBuffer(10_000)
                if (i >= 0) {
                    val buf = codec.getInputBuffer(i)!!
                    val size = ex.readSampleData(buf, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(i, 0, size, ex.sampleTime, 0)
                        ex.advance()
                    }
                }
            }
            val o = codec.dequeueOutputBuffer(info, 10_000)
            if (o >= 0) {
                val ms = info.presentationTimeUs / 1000
                if (ms in fromMs until toMs && info.size > 0) {
                    val b = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                    b.position(info.offset)
                    b.limit(info.offset + info.size)
                    val sb = b.asShortBuffer()
                    while (sb.hasRemaining()) {
                        val v = sb.get() / 32768.0
                        sum += v * v
                        n++
                    }
                }
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
            }
        }
        codec.stop()
        codec.release()
        ex.release()
        val r = sqrt(sum / maxOf(n, 1L))
        Log.i(TAG, "rms ${fromMs}-${toMs} ms = $r ($n samples)")
        return r
    }

    @Test
    fun photoTransitionRotationAndMusic() {
        val photo = File(context.filesDir, "test-photo.jpg")
        val bmp = Bitmap.createBitmap(320, 480, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        FileOutputStream(photo).use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        val tone = asset("tone.m4a")
        val blue = asset("blue.mp4")

        val timeline = Timeline(
            clips = listOf(
                Clip(
                    "p", Uri.fromFile(photo).toString(), Clip.IMAGE_MAX_MS, 320, 480, hasAudio = false,
                    trimEndMs = 1500, kindId = Clip.KIND_IMAGE, mimeType = "image/jpeg", kenBurns = true,
                    transitionOut = Transition(TransitionKind.FADE_BLACK.id, 1000),
                ),
                Clip("b", Uri.fromFile(blue).toString(), 2000, 360, 640, rotation = 90),
            ),
            // Music starts at 1 s and repeats to the end: silence must come before it.
            audios = listOf(AudioItem(id = "m", uri = Uri.fromFile(tone).toString(), durationMs = 2000, startMs = 1000, loop = true)),
            aspectId = "9:16",
            modeId = "crop",
        )
        assertEquals(3500L, timeline.totalMs)
        val out = export(timeline, "export-test-3.mp4")
        val duration = meta(out, MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        assertTrue("duration $duration ms, expected about 3500", abs(duration - 3500) <= 250)
        assertTrue("output has an audio track", hasAudioTrack(out))

        // Photo, then the fade to black around the cut at 1.5 s, then the (rotated) blue clip.
        assertColor(Color.RED, pixel(out, 300, 0.5f, 0.5f), "photo at 0.3 s")
        val nearCut = pixel(out, 1450, 0.5f, 0.5f)
        assertTrue("fading out at 1.45 s, red was ${Color.red(nearCut)}", Color.red(nearCut) < 90)
        val afterCut = pixel(out, 1600, 0.5f, 0.5f)
        assertTrue("fading in at 1.6 s, blue was ${Color.blue(afterCut)}", Color.blue(afterCut) < 130)
        assertColor(Color.rgb(0, 0, 224), pixel(out, 2800, 0.5f, 0.5f), "blue clip at 2.8 s")

        // Sound: silent photo before the music, music after 1 s.
        val before = rms(out, 150, 850)
        val music = rms(out, 1100, 1400)
        assertTrue("before the music the sound should be near silent, rms $before", before < 0.01)
        assertTrue("music should be audible from 1 s, rms $music", music > 0.03)
    }

    @Test
    fun silenceRemovalCutsThePause() {
        // 1 s of tone, 1.5 s of silence, 1 s of tone.
        val gap = asset("gap.mp4")
        val clip = Clip("g", Uri.fromFile(gap).toString(), 3500, 320, 240)
        val t = Timeline(clips = listOf(clip), aspectId = "16:9", modeId = "fit")
        val levels = kotlinx.coroutines.runBlocking {
            AudioLevels.read(context, Uri.fromFile(gap), 0, 3500, SilenceMath.WINDOW_MS)
        }
        assertTrue("sound levels were read", levels != null)
        val silences = SilenceMath.silences(levels!!, SilenceMath.WINDOW_MS, SilenceLevel.MEDIUM)
        Log.i(TAG, "silences $silences")
        assertEquals(1, silences.size)
        val s = silences[0]
        assertTrue("silence starts near 1.1 s: $s", abs(s.startMs - 1120) <= 80)
        assertTrue("silence ends near 2.4 s: $s", abs(s.endMs - 2380) <= 80)
        val r = TimelineOps.removeSilence(t, 0, silences, { "g2" })!!
        assertEquals(2, r.timeline.clips.size)
        val expected = r.timeline.totalMs
        val out = export(r.timeline, "export-test-silence.mp4")
        val duration = meta(out, MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        assertTrue("duration $duration ms, expected about $expected", abs(duration - expected) <= 200)
        assertTrue("about 1.26 s shorter: $expected", abs(3500 - expected - 1260) <= 160)
        // What is left still has sound right after the cut.
        val afterCut = rms(out, 1300, 1600)
        assertTrue("tone after the cut, rms $afterCut", afterCut > 0.01)
    }

    @Test
    fun voiceCleanupRaisesQuietSpeech() {
        val gap = asset("gap.mp4")
        val raw = Clip("g", Uri.fromFile(gap).toString(), 3500, 320, 240)
        val plain = export(Timeline(clips = listOf(raw), aspectId = "16:9", modeId = "fit"), "export-test-plain.mp4")
        val clean = export(Timeline(clips = listOf(raw.copy(enhanceVoice = true)), aspectId = "16:9", modeId = "fit"), "export-test-clean.mp4")
        val before = rms(plain, 600, 950)
        val after = rms(clean, 600, 950)
        assertTrue("cleaned voice should be louder: $before -> $after", after > before * 2)
        assertTrue("the pause stays quiet, rms ${rms(clean, 1400, 2200)}", rms(clean, 1400, 2200) < 0.01)
    }

    @Test
    fun highlightsFindTheCheerAndMakeAReel() {
        // 40 s of quiet pitch noise and a still picture; from 24 s to 27 s a loud cheer and a moving picture.
        val match = asset("match.mp4")
        val uri = Uri.fromFile(match)
        val sig = kotlinx.coroutines.runBlocking { HighlightAnalyzer.analyze(context, uri, 40_000) { } }
        assertTrue("signals were read", sig != null)
        for (mode in listOf(HighlightMode.GENERAL, HighlightMode.FOOTBALL)) {
            val found = HighlightMath.pick(sig!!, mode, 3)
            Log.i(TAG, "$mode highlights $found")
            assertTrue("$mode found something", found.isNotEmpty())
            val best = found.maxBy { it.score }
            assertTrue("$mode best moment covers the cheer: $best", best.startMs <= 25_000 && best.endMs >= 26_500)
        }
        val pieces = HighlightMath.forReel(HighlightMath.pick(sig!!, HighlightMode.GENERAL, 20, minRelative = 0f), 15_000)
        assertTrue("reel pieces $pieces", pieces.isNotEmpty())
        val clips = pieces.mapIndexed { i, h ->
            Clip("h$i", uri.toString(), 40_000, 160, 90, trimStartMs = h.startMs, trimEndMs = h.endMs,
                transitionOut = if (i == pieces.lastIndex) Transition() else Transition(TransitionKind.FADE_BLACK.id, 400))
        }
        val t = Timeline(clips = clips, aspectId = "9:16", modeId = "crop")
        val out = export(t, "export-test-reel.mp4")
        val duration = meta(out, MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        assertTrue("reel is about 15 s: $duration (timeline ${t.totalMs})", abs(duration - t.totalMs) <= 300 && t.totalMs in 12_000..16_000)
        val cw = meta(out, MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)!!.toInt()
        val ch = meta(out, MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)!!.toInt()
        val rot = meta(out, MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        val (w, h) = if (rot % 180 == 0) cw to ch else ch to cw
        assertTrue("portrait $w x $h", h > w)
        val loud = rms(out, 0, duration)
        assertTrue("the cheer is in the reel, rms $loud", loud > 0.05)
    }

    @Test
    fun reviewedSilenceAndDeletedPartExport() {
        // gap.mp4: tone 0-1 s, silence 1-2.5 s, tone 2.5-3.5 s. green.mp4 follows it.
        val gap = asset("gap.mp4")
        val green = asset("green.mp4")
        val a = Clip("a", Uri.fromFile(gap).toString(), 3500, 320, 240)
        val greenMs = meta(green, MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        val b = Clip("b", Uri.fromFile(green).toString(), greenMs, 320, 240)
        val t = Timeline(clips = listOf(a, b), aspectId = "16:9", modeId = "fit")
        val levels = kotlinx.coroutines.runBlocking {
            AudioLevels.read(context, Uri.fromFile(gap), 0, 3500, SilenceMath.WINDOW_MS)
        }!!
        // Longer padding than usual: 300 ms kept on each side of the pause.
        val settings = com.reelspro.core.SilenceSettings(paddingMs = 300)
        val found = TimelineOps.foundCuts(t, 0, SilenceMath.silences(levels, SilenceMath.WINDOW_MS, settings))
        assertEquals(1, found.size)
        assertTrue("about 0.9 s found: ${found[0]}", abs(found[0].timeline.lengthMs - 900) <= 120)
        val cut = TimelineOps.cut(t, found.groupBy({ it.clipIndex }, { it.source }), { "x1" })!!
        // Then delete a part that crosses from the first clip into the second.
        val from = cut.timeline.startOf(cut.timeline.clips.indexOfFirst { it.id == "b" }) - 500
        val del = TimelineOps.deleteRange(cut.timeline, from, from + 1000, { "x2" })!!
        val expected = del.timeline.totalMs
        assertTrue("total ${t.totalMs} -> $expected", abs(t.totalMs - found[0].timeline.lengthMs - 1000 - expected) <= 60)
        val out = export(del.timeline, "export-test-range.mp4")
        val duration = meta(out, MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        assertTrue("duration $duration ms, expected about $expected", abs(duration - expected) <= 200)
        // Green video right after the deleted part.
        assertColor(Color.rgb(0, 192, 0), pixel(out, from + 300, 0.5f, 0.5f), "after the deleted part")
    }

    @Test
    fun captionsAreTimedToTheSpeech() {
        // The phone's recognizer can't run on the test emulator, so a stand-in engine "hears"
        // a fixed sentence; what is checked is the sound decoding, the speech stretches and the timing.
        val gap = asset("gap.mp4")
        val pcm = kotlinx.coroutines.runBlocking { AudioDecoder.mono16k(context, Uri.fromFile(gap), 0, 3500) }!!
        assertEquals(56_000, pcm.size)
        val loud = pcm.copyOfRange(4_000, 12_000).maxOf { abs(it.toInt()) }
        val quiet = pcm.copyOfRange(20_000, 36_000).maxOf { abs(it.toInt()) }
        assertTrue("tone is loud ($loud) and the pause quiet ($quiet)", loud > 600 && quiet < 100)
        val heardLengths = mutableListOf<Int>()
        val engine = object : SpeechEngine {
            override suspend fun transcribe(samples: ShortArray, language: String): String {
                heardLengths += samples.size
                return "مرحبا بيكم في الريلز"
            }
        }
        val clip = Clip("g", Uri.fromFile(gap).toString(), 3500, 320, 240)
        val t = Timeline(clips = listOf(clip), aspectId = "9:16", modeId = "crop")
        val r = kotlinx.coroutines.runBlocking { CaptionMaker.make(context, t, engine, "ar-EG") { } }!!
        Log.i(TAG, "caption lines ${r.lines} from $heardLengths")
        assertEquals("two stretches of speech", 2, heardLengths.size)
        assertEquals(2, r.lines.size)
        assertTrue("first line during the first tone: ${r.lines[0]}", r.lines[0].startMs < 200 && r.lines[0].endMs in 900L..1_300L)
        assertTrue("second line during the second tone: ${r.lines[1]}", r.lines[1].startMs in 2_300L..2_700L)
        var n = 0
        val withCaptions = TimelineOps.setCaptions(t, r.lines, com.reelspro.core.CaptionStyle.BOX, { "c${n++}" })
        val out = export(withCaptions, "export-test-captions.mp4")
        assertTrue("exported", out.length() > 0)
    }

    private companion object { const val TAG = "ExportTest" }

    @Test
    fun smartReframeFollowsTheMovingSubject() {
        // follow.mp4: 640x360 gray, a white box circling around 78% from the left, 4 s.
        val file = asset("follow.mp4")
        val clip = Clip("f", Uri.fromFile(file).toString(), 4000, 640, 360)
        val path = kotlinx.coroutines.runBlocking { ReframeAnalyzer.follow(context, clip, 9f / 16f) { } }
        Log.i(TAG, "follow path ${path?.take(8)}")
        assertTrue("found a path", !path.isNullOrEmpty())
        val pan = clip.copy(follow = path!!).panAt(2000, 0.5f)
        assertTrue("window moved right: pan $pan", pan > 0.65f)

        fun brightShare(out: File): Float {
            val b = frame(out, 2000)
            var bright = 0
            for (x in 0 until b.width) if (Color.red(b.getPixel(x, b.height / 2)) > 200) bright++
            return bright.toFloat() / b.width
        }
        val fixed = export(Timeline(clips = listOf(clip), aspectId = "9:16", modeId = "crop"), "export-test-fixed.mp4")
        val followed = export(Timeline(clips = listOf(clip.copy(follow = path)), aspectId = "9:16", modeId = "crop"), "export-test-follow.mp4")
        val fixedShare = brightShare(fixed)
        val followShare = brightShare(followed)
        Log.i(TAG, "bright share fixed $fixedShare follow $followShare")
        assertTrue("the centered frame misses the box: $fixedShare", fixedShare < 0.15f)
        assertTrue("the following frame shows the box: $followShare", followShare > 0.3f)
    }

    @Test
    fun coverIsDrawnAndSavedAndATemplateExports() {
        val green = asset("green.mp4")
        val r = MediaMetadataRetriever()
        val frame = try { r.setDataSource(green.absolutePath); r.getScaledFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST, 1080, 1080)!! } finally { r.release() }
        val cover = com.reelspro.ai.media.CoverRenderer.render(frame, com.reelspro.core.CoverShape.REEL, 0.5f,
            "أجمل الأهداف", "Reels Pro", com.reelspro.core.CoverStyle.BOTTOM)
        assertEquals(1080, cover.width)
        assertEquals(1920, cover.height)
        assertColor(Color.rgb(0, 192, 0), cover.getPixel(540, 300), "picture at the top")
        var yellow = 0
        for (y in 1200 until 1920 step 4) for (x in 0 until 1080 step 4) {
            val p = cover.getPixel(x, y)
            if (Color.red(p) > 200 && Color.green(p) > 170 && Color.blue(p) < 80) yellow++
        }
        assertTrue("the key word is drawn in yellow: $yellow", yellow > 50)
        val uri = com.reelspro.ai.media.GallerySaver.saveImage(context, cover, "test_cover.jpg")
        context.contentResolver.openInputStream(uri)!!.use { assertTrue(it.readBytes().size > 10_000) }
        context.contentResolver.delete(uri, null, null)

        val items = clips().map { it.copy(trimStartMs = 0, trimEndMs = it.durationMs, speed = 1f) }
        val t = com.reelspro.core.TemplateMath.apply(com.reelspro.core.ReelTemplate.TOP_LIST, items,
            com.reelspro.core.TemplateWords("Top", "Before", "After")) { java.util.UUID.randomUUID().toString().take(8) }!!
        val out = export(t, "export-test-template.mp4")
        val duration = meta(out, MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        assertTrue("template length $duration vs ${t.totalMs}", abs(duration - t.totalMs) <= 300)
    }

    @Test
    fun splitScreenPutsTheMatchUnderTheTalkWithDrawings() {
        val green = asset("green.mp4")
        val blue = asset("blue.mp4")
        val talk = Clip("talk", Uri.fromFile(green).toString(), 3000, 640, 360)
        val match = Clip("match", Uri.fromFile(blue).toString(), 2000, 360, 640)
        var timeline = Timeline(clips = listOf(talk), aspectId = "9:16", modeId = "crop")
        timeline = SplitMath.add(timeline, match, 500)
        timeline = timeline.copy(
            texts = listOf(
                TextItem(
                    id = "t", text = "██", startMs = 500, endMs = 1500,
                    x = 0.5f, y = 0.1f, size = 0.08f, color = Color.YELLOW, background = Color.YELLOW, bold = true,
                )
            ),
            drawings = listOf(Drawing("d", DrawKind.LINE.id, 0.05f, 0.5f, 0.95f, 0.5f, 1500, 2500, color = Color.RED)),
        )
        assertTrue(timeline.split.enabled)
        val out = export(timeline, "export-test-split.mp4")
        val duration = meta(out, MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        assertTrue("duration $duration ms, expected about 3000", abs(duration - 3000) <= 200)
        assertTrue("output has an audio track", hasAudioTrack(out))
        val f = frame(out, 1000)
        assertTrue("portrait output, got ${f.width}x${f.height}", f.height > f.width)

        // All checks are collected first so one run shows every value.
        val problems = mutableListOf<String>()
        fun check(expected: Int, atMs: Long, fx: Float, fy: Float, what: String) {
            val p = pixel(out, atMs, fx, fy)
            val ok = abs(Color.red(expected) - Color.red(p)) <= 60 && abs(Color.green(expected) - Color.green(p)) <= 60 &&
                abs(Color.blue(expected) - Color.blue(p)) <= 60
            if (!ok) problems += "$what: got r${Color.red(p)} g${Color.green(p)} b${Color.blue(p)}"
        }
        // Talking clip on top for the whole video, match clip below only from 0.5 s to 2.5 s.
        check(Color.rgb(0, 192, 0), 1000, 0.5f, 0.3f, "talk on top at 1.0 s")
        check(Color.rgb(0, 0, 224), 1000, 0.5f, 0.85f, "match below at 1.0 s")
        check(Color.BLACK, 200, 0.5f, 0.85f, "nothing below at 0.2 s")
        check(Color.rgb(0, 192, 0), 200, 0.5f, 0.3f, "talk on top at 0.2 s")
        check(Color.BLACK, 2800, 0.5f, 0.85f, "nothing below at 2.8 s")
        check(Color.rgb(0, 192, 0), 2800, 0.5f, 0.05f, "talk at the very top at 2.8 s")
        // The text goes over the joined picture, at its own time.
        check(Color.YELLOW, 1000, 0.5f, 0.1f, "text at 1.0 s")
        check(Color.rgb(0, 192, 0), 2000, 0.5f, 0.1f, "no text at 2.0 s")
        if (problems.isNotEmpty()) {
            // A picture of where each color landed, top to bottom, to see what went wrong.
            val profile = listOf(200L, 1000L, 2800L).joinToString(" | ") { ms ->
                val b = frame(out, ms)
                "$ms ms ${b.width}x${b.height}: " + (0 until 12).joinToString(" ") { i ->
                    val p = b.getPixel(b.width / 2, ((i + 0.5f) / 12f * b.height).toInt())
                    when {
                        Color.green(p) > 120 && Color.red(p) < 100 -> "G"
                        Color.blue(p) > 120 && Color.red(p) < 100 -> "B"
                        Color.red(p) > 150 && Color.green(p) > 150 -> "Y"
                        maxOf(Color.red(p), Color.green(p), Color.blue(p)) < 40 -> "k"
                        else -> "r${Color.red(p)}g${Color.green(p)}b${Color.blue(p)}"
                    }
                }
            }
            fail(problems.joinToString("; ") + " || " + profile)
        }

        // The line is drawn across the middle of the lower half from 1.5 s to 2.5 s.
        fun redNearLine(atMs: Long): Int {
            val b = frame(out, atMs)
            val y = (0.75f * (b.height - 1)).toInt()
            val x = b.width / 2
            return (y - 6..y + 6).map { b.getPixel(x, it.coerceIn(0, b.height - 1)) }
                .count { Color.red(it) > 160 && Color.blue(it) < 110 }
        }
        val lineOn = redNearLine(2000)
        val lineOff = redNearLine(1000)
        Log.i(TAG, "red rows near the line: on $lineOn, off $lineOff")
        assertTrue("line shows at 2.0 s ($lineOn red rows)", lineOn >= 2)
        assertEquals("no line at 1.0 s", 0, lineOff)
    }

    /** Runs [block] on the main thread and returns what it gives. */
    private fun <T> onMain(block: () -> T): T {
        var r: Result<T>? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { r = runCatching(block) }
        return r!!.getOrThrow()
    }

    private fun waitFor(what: String, timeoutMs: Long = 30_000, ok: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (onMain(ok)) return
            Thread.sleep(100)
        }
        fail("Timed out waiting for $what")
    }

    @Test
    fun razorCutsARepeatedPartToTheFrameAndClosesTheGap() {
        // gap.mp4: tone 0-1 s, silence 1-2.5 s, tone 2.5-3.5 s (the "repeated sentence"). green.mp4 follows it.
        val gap = asset("gap.mp4")
        val green = asset("green.mp4")
        val greenMs = meta(green, MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        val t = Timeline(
            clips = listOf(
                Clip("a", Uri.fromFile(gap).toString(), 3500, 320, 240),
                Clip("b", Uri.fromFile(green).toString(), greenMs, 320, 240),
            ),
            aspectId = "16:9",
            modeId = "fit",
        )
        val app = context.applicationContext as ReelsApp
        val id = kotlinx.coroutines.runBlocking { app.repository.createFromTimeline(t, "razor-test") }!!
        val vm = onMain { EditorViewModel(app, id) }
        try {
            waitFor("the project to load") { !vm.ui.value.loading && vm.ui.value.timeline.clips.size == 2 }
            val total = onMain { vm.ui.value.durationMs }

            // The sound wave: loud where the tone is, flat in the pause.
            onMain { vm.loadWave() }
            waitFor("the sound wave") { vm.wave.value.containsKey(t.clips[0].uri) }
            val loud = onMain { RazorMath.wave(vm.ui.value.timeline, vm.wave.value, EditorViewModel.WAVE_WINDOW_MS, 200, 800, 6).max() }
            val quiet = onMain { RazorMath.wave(vm.ui.value.timeline, vm.wave.value, EditorViewModel.WAVE_WINDOW_MS, 1300, 2200, 6).max() }
            Log.i(TAG, "razor wave loud $loud quiet $quiet")
            assertTrue("tone shows on the wave: $loud", loud > 0.5f)
            assertTrue("the pause is flat: $quiet", quiet < 0.25f)

            // One frame forward from 1 s.
            val fps = onMain { vm.fpsAt(1000) }
            onMain { vm.seekTo(1000); vm.stepFrames(1) }
            val stepped = onMain { vm.ui.value.positionMs }
            Log.i(TAG, "razor fps $fps, one frame from 1000 -> $stepped")
            assertEquals(RazorMath.step(1000, 1, fps, total), stepped)
            assertTrue("one frame is a small step: $stepped", stepped in 1001..1100)

            // Mark the second tone and 0.3 s of the green clip, nudge the end one frame and back, delete.
            onMain {
                vm.setCutEdge(true, 2500)
                vm.setCutEdge(false, 3800)
                vm.nudgeCutEdge(false, 1)
                vm.nudgeCutEdge(false, -1)
            }
            val (a, b) = onMain { vm.ui.value.rangeStartMs!! to vm.ui.value.rangeEndMs!! }
            Log.i(TAG, "razor marks $a..$b")
            assertTrue("start on its frame: $a", abs(a - 2500) <= 40)
            assertTrue("end back on its frame: $b", abs(b - 3800) <= 40)
            onMain { vm.deleteRange() }
            val cut = onMain { vm.ui.value.timeline }
            assertEquals("the rest closes up", total - (b - a), cut.totalMs)
            assertEquals(2, cut.clips.size)
            assertEquals(null, onMain { vm.ui.value.rangeStartMs })

            // Undo brings it back, deleting again cuts it again.
            onMain { vm.undo() }
            assertEquals(total, onMain { vm.ui.value.durationMs })
            onMain { vm.setCutEdge(true, a); vm.setCutEdge(false, b); vm.deleteRange() }
            val again = onMain { vm.ui.value.timeline }
            assertEquals(cut.totalMs, again.totalMs)

            val out = export(again, "export-test-razor.mp4")
            val duration = meta(out, MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
            assertTrue("duration $duration ms, expected about ${again.totalMs}", abs(duration - again.totalMs) <= 200)
            // Green straight after the cut, and the repeated tone is gone from the sound.
            assertColor(Color.rgb(0, 192, 0), pixel(out, a + 300, 0.5f, 0.5f), "right after the cut")
            // What plays right after the cut is the green clip's own sound from where the cut ended,
            // not the repeated tone that was cut.
            val after = rms(out, a + 100, a + 600)
            val greenFrom = b - 3500
            val greenSound = rms(green, greenFrom + 100, greenFrom + 600)
            val cutTone = rms(gap, 2600, 3100)
            Log.i(TAG, "razor rms after $after green $greenSound tone $cutTone")
            assertTrue(
                "after the cut sounds like green ($greenSound), not the cut tone ($cutTone): $after",
                abs(after - greenSound) < abs(after - cutTone),
            )
        } finally {
            onMain { vm.player.release(); vm.lowerPlayer.release() }
        }
    }
}
