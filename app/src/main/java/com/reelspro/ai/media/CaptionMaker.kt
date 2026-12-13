package com.reelspro.ai.media

import android.content.Context
import android.net.Uri
import com.reelspro.core.CaptionMath
import com.reelspro.core.SilenceMath
import com.reelspro.core.SpeechSegment
import com.reelspro.core.Timeline

/**
 * Captions for a whole timeline: finds the speech in each clip, sends each stretch to the
 * [engine], and times the words inside their stretch. Everything is decoded on the phone.
 */
object CaptionMaker {
    class Result(val lines: List<SpeechSegment>, val heardClips: Int)

    /** Null when no clip has sound. Throws [SpeechException] when the engine can't work at all. */
    suspend fun make(
        context: Context,
        t: Timeline,
        engine: SpeechEngine,
        language: String,
        progress: (Float) -> Unit,
    ): Result? {
        val jobs = t.clips.withIndex().filter { (_, c) -> !c.isImage && c.hasAudio }
        if (jobs.isEmpty()) return null
        val lines = mutableListOf<SpeechSegment>()
        var heard = 0
        jobs.forEachIndexed { n, (i, c) ->
            val uri = Uri.parse(c.uri)
            val levels = AudioLevels.read(context, uri, c.trimStartMs, c.trimEndMs, SilenceMath.WINDOW_MS) ?: return@forEachIndexed
            val pcm = AudioDecoder.mono16k(context, uri, c.trimStartMs, c.trimEndMs) ?: return@forEachIndexed
            heard++
            val spans = CaptionMath.speechSpans(levels, SilenceMath.WINDOW_MS)
            val segments = mutableListOf<SpeechSegment>()
            spans.forEachIndexed { k, s ->
                val a = (s.startMs * AudioDecoder.RATE / 1000).toInt().coerceIn(0, pcm.size)
                val b = (s.endMs * AudioDecoder.RATE / 1000).toInt().coerceIn(a, pcm.size)
                if (b > a) {
                    val text = engine.transcribe(pcm.copyOfRange(a, b), language)
                    if (text.isNotBlank()) segments += SpeechSegment(c.trimStartMs + s.startMs, c.trimStartMs + s.endMs, text)
                }
                progress((n + (k + 1f) / spans.size.coerceAtLeast(1)) / jobs.size)
            }
            lines += CaptionMath.chunk(CaptionMath.toTimeline(t, i, segments))
        }
        return Result(lines, heard)
    }
}
