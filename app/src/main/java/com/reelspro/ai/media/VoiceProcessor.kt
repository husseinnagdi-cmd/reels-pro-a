package com.reelspro.ai.media

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.reelspro.core.VoiceEnhancer
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Runs [VoiceEnhancer] on 16-bit or float sound. The same class is used for export (always on)
 * and in the preview player, where [enabled] follows the clip being played.
 */
@OptIn(UnstableApi::class)
class VoiceProcessor(@Volatile var enabled: Boolean = true) : BaseAudioProcessor() {
    private var enhancer: VoiceEnhancer? = null
    private var work = FloatArray(0)
    private var wasEnabled = false

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun onFlush() {
        val fmt = inputAudioFormat
        enhancer = if (fmt.sampleRate > 0 && fmt.channelCount > 0) VoiceEnhancer(fmt.sampleRate, fmt.channelCount) else null
    }

    override fun onReset() {
        enhancer = null
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        // An empty input can be the same shared empty buffer as the output: nothing to do.
        if (!inputBuffer.hasRemaining()) return
        val fmt = inputAudioFormat
        val ch = fmt.channelCount
        val pcm16 = fmt.encoding == C.ENCODING_PCM_16BIT
        val bytesPerFrame = ch * if (pcm16) 2 else 4
        val frames = inputBuffer.remaining() / bytesPerFrame
        val on = enabled
        if (on && !wasEnabled) enhancer?.reset()
        wasEnabled = on
        val out = replaceOutputBuffer(inputBuffer.remaining())
        val enh = enhancer
        if (!on || enh == null || frames == 0) {
            while (inputBuffer.hasRemaining()) out.put(inputBuffer.get())
            out.flip()
            return
        }
        val n = frames * ch
        if (work.size < n) work = FloatArray(n)
        val src = inputBuffer.order(ByteOrder.nativeOrder())
        for (i in 0 until n) work[i] = if (pcm16) src.short / 32768f else src.float
        enh.process(work, frames)
        for (i in 0 until n) {
            if (pcm16) out.putShort((work[i] * 32767f).toInt().coerceIn(-32768, 32767).toShort())
            else out.putFloat(work[i])
        }
        // Any partial frame at the end passes through as is.
        while (src.hasRemaining()) out.put(src.get())
        out.flip()
    }
}
