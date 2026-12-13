package com.reelspro.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FrameMathTest {
    private val landscape = VideoSize(1920, 1080)
    private val eps = 1e-4f

    @Test fun displayedSizeSwapsOnRotation() {
        assertEquals(VideoSize(1080, 1920), VideoSize.displayed(1920, 1080, 90))
        assertEquals(VideoSize(1080, 1920), VideoSize.displayed(1920, 1080, 270))
        assertEquals(VideoSize(1920, 1080), VideoSize.displayed(1920, 1080, 180))
        assertEquals(VideoSize(1080, 1920), VideoSize.displayed(1920, 1080, -90))
    }

    @Test fun cropLandscapeTo916Centered() {
        val r = FrameMath.cropRegion(landscape, 9f / 16f)
        val expectedW = (9f / 16f) / (16f / 9f) // 0.3164
        assertEquals(expectedW, r.width, eps)
        assertEquals(1f, r.height, eps)
        assertEquals((1f - expectedW) / 2f, r.left, eps)
        assertEquals(0f, r.top, eps)
    }

    @Test fun cropPanMovesWindowToEdges() {
        val left = FrameMath.cropRegion(landscape, 1f, pan = 0f)
        val right = FrameMath.cropRegion(landscape, 1f, pan = 1f)
        assertEquals(0f, left.left, eps)
        assertEquals(1f, right.right, eps)
    }

    @Test fun cropPortraitTo169CutsTopAndBottom() {
        val r = FrameMath.cropRegion(VideoSize(1080, 1920), 16f / 9f)
        assertEquals(1f, r.width, eps)
        assertEquals((9f / 16f) / (16f / 9f), r.height, eps)
    }

    @Test fun sameRatioIsFullFrame() {
        assertTrue(FrameMath.cropRegion(landscape, 16f / 9f).isFull)
        assertFalse(FrameMath.hasPanRoom(landscape, landscape.ratio, FrameMode.CROP))
        assertFalse(FrameMath.hasPanRoom(landscape, 9f / 16f, FrameMode.FIT))
        assertTrue(FrameMath.hasPanRoom(landscape, 9f / 16f, FrameMode.CROP))
    }

    @Test fun ndcConversionFlipsY() {
        val ndc = FrameMath.toNdc(NormalizedRect(0.25f, 0.1f, 0.5f, 0.8f))
        assertEquals(-0.5f, ndc.left, eps)
        assertEquals(0.5f, ndc.right, eps)
        assertEquals(0.8f, ndc.top, eps)
        assertEquals(-0.8f, ndc.bottom, eps)
        val full = FrameMath.toNdc(NormalizedRect(0f, 0f, 1f, 1f))
        assertEquals(NdcCrop(-1f, 1f, -1f, 1f), full)
    }

    @Test fun outputSizes() {
        assertEquals(VideoSize(1080, 1920), FrameMath.outputSize(9f / 16f, 1080))
        assertEquals(VideoSize(1920, 1080), FrameMath.outputSize(16f / 9f, 1080))
        assertEquals(VideoSize(1080, 1080), FrameMath.outputSize(1f, 1080))
        assertEquals(VideoSize(1080, 1350), FrameMath.outputSize(4f / 5f, 1080))
        assertEquals(VideoSize(720, 1280), FrameMath.outputSize(9f / 16f, 720))
        assertEquals(VideoSize(2160, 3840), FrameMath.outputSize(9f / 16f, 2160))
        val odd = FrameMath.outputSize(1.5f, 481)
        assertEquals(0, odd.width % 2)
        assertEquals(0, odd.height % 2)
    }

    @Test fun previewCropMatchesExportCrop() {
        // The visible part of the preview must be exactly the exported crop region.
        val frameW = 300f
        val frameH = 300f * 16f / 9f
        for (pan in listOf(0f, 0.3f, 0.5f, 1f)) {
            val rect = FrameMath.contentRect(frameW, frameH, landscape, FrameMode.CROP, pan)
            val region = FrameMath.cropRegion(landscape, 9f / 16f, pan)
            assertEquals(region.left, -rect.x / rect.width, eps)
            assertEquals(region.width, frameW / rect.width, eps)
            assertEquals(frameH, rect.height, 0.01f)
        }
    }

    @Test fun previewFitLetterboxes() {
        val rect = FrameMath.contentRect(900f, 1600f, landscape, FrameMode.FIT)
        assertEquals(900f, rect.width, 0.01f)
        assertEquals(506.25f, rect.height, 0.01f)
        assertEquals(0f, rect.x, 0.01f)
        assertEquals((1600f - 506.25f) / 2f, rect.y, 0.01f)
    }

    @Test fun fitFrameKeepsRatio() {
        val (w, h) = FrameMath.fitFrame(1000f, 1000f, 9f / 16f)
        assertEquals(562.5f, w, 0.01f)
        assertEquals(1000f, h, 0.01f)
        val (w2, h2) = FrameMath.fitFrame(1000f, 1000f, 16f / 9f)
        assertEquals(1000f, w2, 0.01f)
        assertEquals(562.5f, h2, 0.01f)
    }

    @Test fun aspectPresetLookup() {
        assertEquals(AspectPreset.PORTRAIT_4_5, AspectPreset.fromId("4:5"))
        assertEquals(AspectPreset.ORIGINAL, AspectPreset.fromId("nope"))
        assertEquals(landscape.ratio, AspectPreset.ORIGINAL.ratioFor(landscape), eps)
        assertEquals(FrameMode.FIT, FrameMode.fromId("fit"))
    }
}
