package com.reelspro.ai.media

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/** Decodes a video's sound on the phone into 16 kHz mono 16-bit samples, the format speech recognition takes. */
object AudioDecoder {
    const val RATE = 16_000

    /** Samples from [fromMs] to [toMs] (source time); null when there is no sound track. */
    suspend fun mono16k(context: Context, uri: Uri, fromMs: Long, toMs: Long): ShortArray? {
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

            val outCount = ((toMs - fromMs).coerceAtLeast(0) * RATE / 1000).toInt()
            val out = ShortArray(outCount)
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
                                var v = 0.0
                                repeat(channels) { v += if (float) b.float.toDouble() else b.short / 32768.0 }
                                v /= channels
                                // Nearest 16 kHz slot (each input frame fills the slots up to the next one).
                                val us = startUs + f.toLong() * 1_000_000 / rate - fromMs * 1000
                                if (us < 0) continue
                                val first = (us * RATE / 1_000_000).toInt()
                                val last = ((us + 1_000_000 / rate) * RATE / 1_000_000).toInt()
                                val s = (v.coerceIn(-1.0, 1.0) * 32767).toInt().toShort()
                                for (k in first until maxOf(first + 1, last)) if (k in 0 until outCount) out[k] = s
                            }
                        }
                        c.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
            return out
        } catch (e: Exception) {
            return null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            ex.release()
        }
    }
}
