package com.reelspro.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.effect.VideoCompositorSettings
import androidx.media3.common.util.Size
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import com.reelspro.ai.media.CompositionBuilder
import com.reelspro.core.Clip
import com.reelspro.core.TextItem
import com.reelspro.core.Drawing
import com.reelspro.core.DrawKind
import com.google.common.collect.ImmutableList
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.TextureOverlay
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.MatrixTransformation
import com.reelspro.core.SplitMath
import com.reelspro.core.Timeline
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Temporary probe: how Media3's compositor places two sequences. */
@RunWith(AndroidJUnit4::class)
class SplitProbeTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val testContext: Context = InstrumentationRegistry.getInstrumentation().context

    private fun asset(name: String): File {
        val out = File(context.filesDir, "probe-$name")
        testContext.assets.open(name).use { input -> FileOutputStream(out).use { input.copyTo(it) } }
        return out
    }

    private fun item(f: File, endMs: Long, effects: List<Effect>) = EditedMediaItem.Builder(
        MediaItem.Builder().setUri(Uri.fromFile(f)).setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder().setEndPositionMs(endMs).build()
        ).build()
    ).setEffects(Effects(emptyList(), effects)).build()

    private class Settings(val w: Int, val h: Int, val s0: OverlaySettings, val s1: OverlaySettings) : VideoCompositorSettings {
        override fun getOutputSize(inputSizes: List<Size>) = Size(w, h)
        override fun getOverlaySettings(inputId: Int, presentationTimeUs: Long) = if (inputId == 0) s0 else s1
    }

    private fun run(name: String, comp: Composition): File {
        val out = File(context.cacheDir, "probe-$name.mp4")
        out.delete()
        val latch = CountDownLatch(1)
        var error: Exception? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            Transformer.Builder(context).addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) = latch.countDown()
                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    error = exportException; latch.countDown()
                }
            }).build().start(comp, out.absolutePath)
        }
        latch.await(120, TimeUnit.SECONDS)
        error?.let { throw it }
        return out
    }

    private fun name(p: Int): String {
        val r = Color.red(p); val g = Color.green(p); val b = Color.blue(p)
        return when {
            r < 50 && g < 50 && b < 50 -> "k"
            g > 120 && r < 80 && b < 80 -> "G"
            r > 150 && g > 150 && b < 80 -> "Y"
            r > 150 && g < 80 && b > 150 -> "M"
            b > 120 && r < 80 && g < 80 -> "B"
            else -> "?"
        }
    }

    private fun profile(f: File, atMs: Long): String {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(f.absolutePath)
            val b: Bitmap = r.getFrameAtTime(atMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST) ?: return "none"
            return "${b.width}x${b.height} " + (0 until 12).joinToString("") { i -> name(b.getPixel(b.width / 2, ((i + 0.5f) / 12 * b.height).toInt())) }
        } finally { r.release() }
    }

    @Test
    fun probe() {
        val green = asset("green.mp4")
        val blue = asset("blue.mp4")
        val w = 480; val h = 854; val half = 427
        val p = Presentation.createForWidthAndHeight(w, half, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)
        val top = OverlaySettings.Builder().setOverlayFrameAnchor(0f, 1f).setBackgroundFrameAnchor(0f, 1f).build()
        val bottom = OverlaySettings.Builder().setOverlayFrameAnchor(0f, -1f).setBackgroundFrameAnchor(0f, -1f).build()
        val results = mutableListOf<String>()
        fun variant(label: String, build: () -> Composition) {
            results += try {
                val f = run(label, build())
                "$label: ${profile(f, 200)} | ${profile(f, 1000)}"
            } catch (e: Exception) {
                "$label: failed ${e.javaClass.simpleName} ${e.message} ${e.cause}"
            }
        }
        val black = File(context.cacheDir, "probe-black.mp4")
        context.assets.open("black.mp4").use { input -> FileOutputStream(black).use { input.copyTo(it) } }
        val talk = Clip("talk", Uri.fromFile(green).toString(), 3000, 640, 360)
        val match = Clip("match", Uri.fromFile(blue).toString(), 2000, 360, 640)
        val base = SplitMath.add(Timeline(clips = listOf(talk), aspectId = "9:16", modeId = "crop"), match, 500)
        val text = TextItem(id = "t", text = "XX", startMs = 500, endMs = 1500, x = 0.5f, y = 0.1f, size = 0.08f,
            color = Color.YELLOW, background = Color.YELLOW, bold = true)
        val drawing = Drawing("d", DrawKind.LINE.id, 0.05f, 0.5f, 0.95f, 0.5f, 1500, 2500, color = Color.RED)
        val bmp = Bitmap.createBitmap(100, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.YELLOW) }
        fun box(ay: Float) = OverlayEffect(ImmutableList.of<TextureOverlay>(BitmapOverlay.createStaticBitmapOverlay(
            bmp, OverlaySettings.Builder().setBackgroundFrameAnchor(0f, ay).build())))
        variant("F5 item overlay half") {
            Composition.Builder(listOf(
                EditedMediaItemSequence(item(green, 2000, listOf(p, box(0f)))),
                EditedMediaItemSequence(item(blue, 2000, listOf(p, box(0f)))),
            )).setVideoCompositorSettings(Settings(w, h, top, bottom)).build()
        }
        val shiftUp = MatrixTransformation { _ -> android.graphics.Matrix().apply { postTranslate(0f, 1f - half.toFloat() / h) } }
        val fit = Presentation.createForWidthAndHeight(w, h, Presentation.LAYOUT_SCALE_TO_FIT)
        variant("F6 full-frame upper with overlay") {
            Composition.Builder(listOf(
                EditedMediaItemSequence(item(green, 2000, listOf(p, fit, shiftUp, box(-0.5f)))),
                EditedMediaItemSequence(item(blue, 2000, listOf(p))),
            )).setVideoCompositorSettings(Settings(w, h, OverlaySettings.Builder().build(), bottom)).build()
        }
        fail("PROBE " + results.joinToString(" ## "))
    }
}
