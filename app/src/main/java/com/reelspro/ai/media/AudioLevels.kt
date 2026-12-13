package com.reelspro.ai.media

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlin.math.sqrt

/** Reads how loud a video's sound is, window by window, by decoding it on the phone. */
object AudioLevels {
    /**
     * Root-mean-square level (0..1) of each [windowMs] window from [fromMs] to [toMs] (source
     * time). Returns null when the file has no sound track or can't be decoded.
     */
    suspend fun read(context: Context, uri: Uri, fromMs: Long, toMs: Long, windowMs: Int): FloatArray? {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(context, uri, null)
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            ex.selectTrack(track)
            val inFormat = ex.getTrackFormat(track)
            ex.seekTo(fromMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val c = MediaCodec.createDecoderByType(inFormat.getString(MediaFormat.KEY_MIME)!!)
            codec = c
            c.configure(inFormat, null, null, 0)
            c.start()

            val windows = ((toMs - fromMs + windowMs - 1) / windowMs).toInt().coerceAtLeast(1)
            val sums = DoubleArray(windows)
            val counts = IntArray(windows)
            var rate = inFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = inFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var float = false
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            while (!outputDone) {
                coroutineContext.ensureActive()
                if (!inputDone) {
                    val i = c.dequeueInputBuffer(5_000)
                    if (i >= 0) {
                        val buf = c.getInputBuffer(i)!!
                        val size = ex.readSampleData(buf, 0)
                        if (size < 0 || ex.sampleTime > toMs * 1000 + 100_000) {
                            c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            c.queueInputBuffer(i, 0, size, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val o = c.dequeueOutputBuffer(info, 5_000)
                when {
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = c.outputFormat
                        rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        float = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    }
                    o >= 0 -> {
                        if (info.size > 0) {
                            val b = c.getOutputBuffer(o)!!.order(java.nio.ByteOrder.nativeOrder())
                            b.position(info.offset)
                            b.limit(info.offset + info.size)
                            val bytes = if (float) 4 else 2
                            val frames = info.size / (bytes * channels)
                            val startUs = info.presentationTimeUs
                            for (f in 0 until frames) {
                                var p = 0.0
                                repeat(channels) {
                                    val v = if (float) b.float.toDouble() else b.short / 32768.0
                                    p += v * v
                                }
                                val ms = startUs / 1000 + f.toLong() * 1000 / rate
                                if (ms in fromMs until toMs) {
                                    val w = ((ms - fromMs) / windowMs).toInt()
                                    if (w in 0 until windows) {
                                        sums[w] += p / channels
                                        counts[w]++
                                    }
                                }
                            }
                        }
                        c.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
            return FloatArray(windows) { if (counts[it] == 0) 0f else sqrt(sums[it] / counts[it]).toFloat() }
        } catch (e: Exception) {
            return null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            ex.release()
        }
    }
}
