package com.reelspro.core

import java.util.Locale
import kotlin.math.roundToLong

enum class VideoCodec(val id: String) { H264("h264"), H265("h265") }

/** Resolution choices, identified by the short side of the output. */
enum class ExportResolution(val shortSide: Int, val label: String) {
    P480(480, "480p"),
    P720(720, "720p"),
    P1080(1080, "1080p"),
    P1440(1440, "1440p"),
    P2160(2160, "4K");

    companion object {
        /** 1080p unless the source is smaller than that, then 720p (never below). */
        fun defaultFor(source: VideoSize): ExportResolution =
            if (source.shortSide >= 1080) P1080 else P720
    }
}

object ExportMath {
    const val AUDIO_BITRATE_BPS = 128_000
    const val MIN_BITRATE_MBPS = 1f
    const val MAX_BITRATE_MBPS = 80f

    /** Sensible H.264 bitrate for short-form video at ~30 fps. H.265 needs about 40% less. */
    fun defaultBitrateMbps(resolution: ExportResolution, codec: VideoCodec): Float {
        val h264 = when (resolution) {
            ExportResolution.P480 -> 2.5f
            ExportResolution.P720 -> 5f
            ExportResolution.P1080 -> 10f
            ExportResolution.P1440 -> 16f
            ExportResolution.P2160 -> 35f
        }
        return if (codec == VideoCodec.H265) (h264 * 0.6f * 2).roundToLong() / 2f else h264
    }

    fun mbpsToBps(mbps: Float): Int = (mbps * 1_000_000f).toInt()

    /** Estimated file size (bytes), including ~2% MP4 container overhead. */
    fun estimateBytes(durationMs: Long, videoBitrateBps: Int, audioBitrateBps: Int = AUDIO_BITRATE_BPS): Long {
        if (durationMs <= 0) return 0
        val bits = (videoBitrateBps.toLong() + audioBitrateBps) * durationMs / 1000.0
        return (bits / 8.0 * 1.02).roundToLong()
    }

    /** Remaining time from elapsed time and progress (0..100). Null when unknown. */
    fun etaMs(elapsedMs: Long, progressPercent: Int): Long? {
        if (progressPercent <= 0 || progressPercent > 100 || elapsedMs <= 0) return null
        return elapsedMs * (100 - progressPercent) / progressPercent
    }
}

object Formatting {
    /** 0:07.3 / 1:02.0 / 1:02:03 style time for editors. */
    fun time(ms: Long, tenths: Boolean = true): String {
        val safe = ms.coerceAtLeast(0)
        val totalSeconds = safe / 1000
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        val t = (safe % 1000) / 100
        val base = if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
        return if (tenths && h == 0L) "$base.$t" else base
    }

    /** 0:04.23 style time with hundredths, for frame-precise cutting. */
    fun precise(ms: Long): String {
        val safe = ms.coerceAtLeast(0)
        val m = safe / 60_000
        val s = (safe % 60_000) / 1000
        val c = (safe % 1000) / 10
        return String.format(Locale.US, "%d:%02d.%02d", m, s, c)
    }

    fun bytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.0f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }
}
