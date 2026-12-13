package com.reelspro.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ExportMathTest {
    @Test fun defaultResolution() {
        assertEquals(ExportResolution.P1080, ExportResolution.defaultFor(VideoSize(3840, 2160)))
        assertEquals(ExportResolution.P1080, ExportResolution.defaultFor(VideoSize(1080, 1920)))
        assertEquals(ExportResolution.P720, ExportResolution.defaultFor(VideoSize(640, 360)))
    }

    @Test fun bitrates() {
        assertEquals(10f, ExportMath.defaultBitrateMbps(ExportResolution.P1080, VideoCodec.H264))
        assertEquals(6f, ExportMath.defaultBitrateMbps(ExportResolution.P1080, VideoCodec.H265))
        assertEquals(1.5f, ExportMath.defaultBitrateMbps(ExportResolution.P480, VideoCodec.H265))
        assertEquals(10_000_000, ExportMath.mbpsToBps(10f))
    }

    @Test fun sizeEstimate() {
        // 30 s at 10 Mbps video + 128 kbps audio = 37.98 MB raw, +2% overhead.
        val bytes = ExportMath.estimateBytes(30_000, 10_000_000)
        assertEquals(38_739_600L, bytes)
        assertEquals(0L, ExportMath.estimateBytes(0, 10_000_000))
    }

    @Test fun eta() {
        assertEquals(30_000L, ExportMath.etaMs(10_000, 25))
        assertNull(ExportMath.etaMs(10_000, 0))
        assertEquals(0L, ExportMath.etaMs(10_000, 100))
    }

    @Test fun formatting() {
        assertEquals("0:07.3", Formatting.time(7_350))
        assertEquals("1:02.0", Formatting.time(62_000))
        assertEquals("1:02:03", Formatting.time(3_723_000))
        assertEquals("0:00.0", Formatting.time(-5))
        assertEquals("36.9 MB", Formatting.bytes(38_739_600))
        assertEquals("512 B", Formatting.bytes(512))
    }
}
