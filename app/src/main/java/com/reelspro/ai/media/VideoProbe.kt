package com.reelspro.ai.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.reelspro.core.VideoSize
import java.io.File
import kotlin.math.roundToInt

data class VideoInfo(val durationMs: Long, val displaySize: VideoSize, val hasAudio: Boolean = true)

/** Reads metadata and frames with the platform retriever; nothing is loaded fully into memory. */
object VideoProbe {

    fun probe(context: Context, uri: Uri): VideoInfo? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            if (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != "yes") return null
            val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rotation = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val audio = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
            if (w <= 0 || h <= 0 || duration <= 0L) null
            else VideoInfo(duration, VideoSize.displayed(w, h, rotation), audio)
        } catch (e: Exception) {
            null
        } finally {
            runCatching { r.release() }
        }
    }

    /** Length of an audio (or video) file that has sound, or null. */
    fun audioDurationMs(context: Context, uri: Uri): Long? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            if (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != "yes") return null
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 }
        } catch (e: Exception) {
            null
        } finally {
            runCatching { r.release() }
        }
    }

    /** [count] evenly spaced frames, each at most [maxWidth] x [maxHeight]. */
    fun stripFrames(
        context: Context,
        uri: Uri,
        durationMs: Long,
        count: Int,
        maxWidth: Int,
        maxHeight: Int,
    ): List<Bitmap> {
        if (count <= 0 || durationMs <= 0) return emptyList()
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            (0 until count).mapNotNull { i ->
                val timeUs = ((durationMs * (i + 0.5)) / count * 1000).toLong()
                runCatching {
                    r.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, maxWidth, maxHeight)
                }.getOrNull()
            }
        } catch (e: Exception) {
            emptyList()
        } finally {
            runCatching { r.release() }
        }
    }

    /** Saves a small JPEG cover used in the projects list. */
    fun saveCover(context: Context, uri: Uri, info: VideoInfo, target: File): File? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(context, uri)
            val maxSide = 480
            val (w, h) = if (info.displaySize.ratio >= 1f) {
                maxSide to (maxSide / info.displaySize.ratio).roundToInt()
            } else {
                (maxSide * info.displaySize.ratio).roundToInt() to maxSide
            }
            val timeUs = minOf(1_000L, info.durationMs / 3) * 1000
            val bitmap = r.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, w.coerceAtLeast(16), h.coerceAtLeast(16))
                ?: return null
            target.parentFile?.mkdirs()
            target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            bitmap.recycle()
            target
        } catch (e: Exception) {
            null
        } finally {
            runCatching { r.release() }
        }
    }
}
