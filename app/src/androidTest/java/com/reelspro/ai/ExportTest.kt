package com.reelspro.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.reelspro.ai.media.CompositionBuilder
import com.reelspro.ai.media.VideoExporter
import com.reelspro.core.Clip
import com.reelspro.core.ColorAdjust
import com.reelspro.core.ExportResolution
import com.reelspro.core.FilterPreset
import com.reelspro.core.LogoCorner
import com.reelspro.core.LogoItem
import com.reelspro.core.OverlayMath
import com.reelspro.core.TextItem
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

    private companion object { const val TAG = "ExportTest" }
}
