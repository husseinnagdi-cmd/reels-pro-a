package com.reelspro.ai.media

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.reelspro.core.ExportMath
import com.reelspro.core.ExportResolution
import com.reelspro.core.Timeline
import com.reelspro.core.VideoCodec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Real export with Media3 Transformer (hardware encoders through MediaCodec, effects on the GPU).
 * The source is read in a stream from its original file; nothing is loaded fully into memory.
 *
 * Must be used from the main thread: [scope] should run on Dispatchers.Main.
 */
@OptIn(UnstableApi::class)
class VideoExporter(private val context: Context, private val scope: CoroutineScope) {

    sealed interface State {
        data object Idle : State
        data class Running(val progress: Int?, val etaMs: Long?) : State
        data class Success(val uri: Uri, val sizeBytes: Long, val fileName: String) : State
        data class Failed(val detail: String) : State
        data object Cancelled : State
    }

    data class Request(
        val timeline: Timeline,
        val resolution: ExportResolution,
        val codec: VideoCodec,
        val bitrateBps: Int,
        val fileName: String,
        /** When set, the MP4 is kept at this path instead of going to the gallery (used by tests). */
        val keepFile: File? = null,
    )

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private var transformer: Transformer? = null
    private var pollJob: Job? = null
    private var outputFile: File? = null

    val isRunning: Boolean get() = transformer != null

    fun start(request: Request) {
        if (transformer != null) return
        val dir = File(context.cacheDir, EXPORT_DIR).apply { mkdirs() }
        val file = request.keepFile ?: File(dir, request.fileName)
        if (file.exists()) file.delete()
        outputFile = file

        val composition = try {
            CompositionBuilder.build(context, request.timeline, request.resolution.shortSide)
        } catch (e: Exception) {
            _state.value = State.Failed(e.message ?: e.javaClass.simpleName)
            return
        }
        val encoderFactory = DefaultEncoderFactory.Builder(context.applicationContext)
            .setRequestedVideoEncoderSettings(
                VideoEncoderSettings.Builder().setBitrate(request.bitrateBps).build()
            )
            .setEnableFallback(true)
            .build()
        val mimeType = if (request.codec == VideoCodec.H265) MimeTypes.VIDEO_H265 else MimeTypes.VIDEO_H264
        val startedAt = SystemClock.elapsedRealtime()

        val t = Transformer.Builder(context.applicationContext)
            .setVideoMimeType(mimeType)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .setEncoderFactory(encoderFactory)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    onExportCompleted(request)
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException,
                ) {
                    onExportFailed(exportException)
                }
            })
            .build()

        transformer = t
        _state.value = State.Running(progress = null, etaMs = null)
        try {
            t.start(composition, file.absolutePath)
        } catch (e: Exception) {
            transformer = null
            file.delete()
            _state.value = State.Failed(e.message ?: e.javaClass.simpleName)
            return
        }

        pollJob = scope.launch {
            val holder = ProgressHolder()
            while (isActive && transformer === t) {
                if (t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                    val p = holder.progress
                    _state.value = State.Running(p, ExportMath.etaMs(SystemClock.elapsedRealtime() - startedAt, p))
                }
                delay(250)
            }
        }
    }

    fun cancel() {
        val t = transformer ?: return
        transformer = null
        pollJob?.cancel()
        t.cancel()
        outputFile?.delete()
        _state.value = State.Cancelled
    }

    /** Back to the settings form after a result was shown. */
    fun reset() {
        if (transformer == null) _state.value = State.Idle
    }

    fun release() {
        cancel()
    }

    private fun onExportCompleted(request: Request) {
        val file = outputFile
        transformer = null
        pollJob?.cancel()
        _state.value = State.Running(progress = 100, etaMs = 0L)
        scope.launch {
            if (request.keepFile != null && file != null) {
                _state.value = State.Success(Uri.fromFile(file), file.length(), file.name)
                return@launch
            }
            _state.value = try {
                requireNotNull(file) { "Missing output file" }
                val size = file.length()
                val uri = withContext(Dispatchers.IO) { GallerySaver.saveVideo(context, file, request.fileName) }
                State.Success(uri, size, request.fileName)
            } catch (e: Exception) {
                State.Failed(e.message ?: e.javaClass.simpleName)
            } finally {
                withContext(Dispatchers.IO) { file?.delete() }
            }
        }
    }

    private fun onExportFailed(e: ExportException) {
        transformer = null
        pollJob?.cancel()
        outputFile?.delete()
        android.util.Log.e("VideoExporter", "export failed", e)
        // Where it broke (first lines of the cause), so a failed export can be diagnosed.
        val cause = e.cause?.let { c ->
            val at = c.stackTrace.take(3).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
            " / ${c.javaClass.simpleName}: ${c.message ?: ""} @ $at"
        } ?: ""
        _state.value = State.Failed("${e.errorCode}: ${e.message ?: ""}$cause")
    }

    companion object {
        const val EXPORT_DIR = "export"
    }
}
