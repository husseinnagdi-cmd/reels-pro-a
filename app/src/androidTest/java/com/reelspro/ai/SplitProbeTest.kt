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
                "$label: ${profile(f, 500)} | ${profile(f, 1500)}"
            } catch (e: Exception) {
                "$label: failed ${e.javaClass.simpleName} ${e.message} ${e.cause}"
            }
        }
        variant("A green-first") {
            Composition.Builder(listOf(
                EditedMediaItemSequence(item(green, 2000, listOf(p))),
                EditedMediaItemSequence(item(blue, 2000, listOf(p))),
            )).setVideoCompositorSettings(Settings(w, h, top, bottom)).build()
        }
        variant("B blue-first") {
            Composition.Builder(listOf(
                EditedMediaItemSequence(item(blue, 2000, listOf(p))),
                EditedMediaItemSequence(item(green, 2000, listOf(p))),
            )).setVideoCompositorSettings(Settings(w, h, top, bottom)).build()
        }
        variant("C full-size default") {
            val full = Presentation.createForWidthAndHeight(w, h, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)
            Composition.Builder(listOf(
                EditedMediaItemSequence(item(green, 2000, listOf(full))),
                EditedMediaItemSequence(item(blue, 2000, listOf(full))),
            )).setVideoCompositorSettings(Settings(w, h, OverlaySettings.Builder().build(), OverlaySettings.Builder().setScale(0.5f, 0.5f).build())).build()
        }
        variant("D force-audio hdr") {
            Composition.Builder(listOf(
                EditedMediaItemSequence(item(green, 2000, listOf(p))),
                EditedMediaItemSequence(item(blue, 2000, listOf(p))),
            )).experimentalSetForceAudioTrack(true)
                .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
                .setVideoCompositorSettings(Settings(w, h, top, bottom)).build()
        }
        fail("PROBE " + results.joinToString(" ## "))
    }
}
