package com.reelspro.ai.media

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.resume

/** Turns a piece of 16 kHz mono speech into text. Another engine (such as Whisper) can be added behind this. */
interface SpeechEngine {
    /** Text heard in [samples], "" when nothing was heard; throws [SpeechException] when it can't work. */
    suspend fun transcribe(samples: ShortArray, language: String): String
}

class SpeechException(val reason: Reason, message: String) : Exception(message) {
    enum class Reason { NOT_AVAILABLE, LANGUAGE_MISSING, BUSY, FAILED }
}

/**
 * The phone's own speech recognition, fed from our decoded sound (Android 13 and newer).
 * [onDevice] true keeps the sound on the phone; false uses the phone's speech service, which
 * may send the sound to its maker's servers, so the app asks the user first.
 */
@RequiresApi(33)
class AndroidSpeechEngine(private val context: Context, private val onDevice: Boolean) : SpeechEngine {

    override suspend fun transcribe(samples: ShortArray, language: String): String {
        val file = withContext(Dispatchers.IO) {
            File.createTempFile("speech", ".pcm", context.cacheDir).also { f ->
                val buf = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                buf.asShortBuffer().put(samples)
                f.writeBytes(buf.array())
            }
        }
        try {
            val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            try {
                // Give the recognizer about twice the sound's length, at least 20 s.
                val timeout = maxOf(20_000L, samples.size / 16L * 2)
                return withTimeoutOrNull(timeout) { recognize(pfd, language) }
                    ?: throw SpeechException(SpeechException.Reason.FAILED, "timed out")
            } finally {
                runCatching { pfd.close() }
            }
        } finally {
            file.delete()
        }
    }

    private suspend fun recognize(pfd: ParcelFileDescriptor, language: String): String = withContext(Dispatchers.Main) {
        val recognizer = if (onDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        else SpeechRecognizer.createSpeechRecognizer(context)
        try {
            suspendCancellableCoroutine { cont ->
                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onResults(results: Bundle?) {
                        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                        if (cont.isActive) cont.resume(text)
                    }

                    override fun onError(error: Int) {
                        if (!cont.isActive) return
                        when (error) {
                            // Nothing that sounded like words.
                            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> cont.resume("")
                            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                                cont.resumeWith(Result.failure(SpeechException(SpeechException.Reason.LANGUAGE_MISSING, "language $error")))
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_TOO_MANY_REQUESTS ->
                                cont.resumeWith(Result.failure(SpeechException(SpeechException.Reason.BUSY, "busy $error")))
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS, SpeechRecognizer.ERROR_CLIENT ->
                                cont.resumeWith(Result.failure(SpeechException(SpeechException.Reason.NOT_AVAILABLE, "error $error")))
                            else -> cont.resumeWith(Result.failure(SpeechException(SpeechException.Reason.FAILED, "error $error")))
                        }
                    }

                    override fun onReadyForSpeech(params: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
                    .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, onDevice)
                    .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pfd)
                    .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                    .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                    .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, AudioDecoder.RATE)
                    .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                recognizer.startListening(intent)
                cont.invokeOnCancellation { runCatching { recognizer.cancel() } }
            }
        } finally {
            recognizer.destroy()
        }
    }
}

/** What speech recognition this phone offers. */
object SpeechSupport {
    /** Feeding recorded sound to the phone's recognizer needs Android 13. */
    fun supported(): Boolean = Build.VERSION.SDK_INT >= 33

    fun onDeviceAvailable(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    fun serviceAvailable(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isRecognitionAvailable(context)

    /** Asks the phone to download its offline speech model for [language]. */
    suspend fun requestModel(context: Context, language: String) = withContext(Dispatchers.Main) {
        if (Build.VERSION.SDK_INT < 33 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) return@withContext
        runCatching {
            val r = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            r.triggerModelDownload(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE, language))
            r.destroy()
        }
    }

    /** The engine to use, or null below Android 13. */
    fun engine(context: Context, onDevice: Boolean): SpeechEngine? =
        if (Build.VERSION.SDK_INT >= 33) AndroidSpeechEngine(context, onDevice) else null
}
