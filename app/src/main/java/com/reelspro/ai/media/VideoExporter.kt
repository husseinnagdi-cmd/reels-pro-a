package com.reelspro.ai.media

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Crop
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.reelspro.core.EditState
import com.reelspro.core.ExportMath
import com.reelspro.core.ExportResolution
import com.reelspro.core.FrameMath
import com.reelspro.core.FrameMode
import com.reelspro.core.VideoCodec
import com.reelspro.core.VideoSize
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
        val sourceUri: Uri,
        val sourceSize: VideoSize,
        val edit: EditState,
        val resolution: ExportResolution,
        val codec: VideoCodec,
        val bitrateBps: Int,
        val fileName: String,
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
        val file = File(dir, request.fileName)
        if (file.exists()) file.delete()
        outputFile = file

        val composition = buildComposition(request)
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

    private fun buildComposition(request: Request): Composition {
        val edit = request.edit
        val ratio = edit.aspect.ratioFor(request.sourceSize)
        val out = FrameMath.outputSize(ratio, request.resolution.shortSide)

        val videoEffects = mutableListOf<Effect>()
        if (edit.mode == FrameMode.CROP) {
            val region = FrameMath.cropRegion(request.sourceSize, ratio, edit.pan)
            if (!region.isFull) {
                val ndc = FrameMath.toNdc(region)
                videoEffects += Crop(ndc.left, ndc.right, ndc.bottom, ndc.top)
            }
        }
        videoEffects += Presentation.createForWidthAndHeight(
            out.width,
            out.height,
            if (edit.mode == FrameMode.CROP) Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
            else Presentation.LAYOUT_SCALE_TO_FIT,
        )

        val mediaItem = MediaItem.Builder()
            .setUri(request.sourceUri)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(edit.trimStartMs)
                    .setEndPositionMs(edit.trimEndMs)
                    .build()
            )
            .build()

        val edited = EditedMediaItem.Builder(mediaItem)
            .setEffects(Effects(emptyList(), videoEffects))
            .build()

        // HDR phone recordings (e.g. HDR10+) are tone-mapped to SDR so the MP4 plays correctly everywhere.
        return Composition.Builder(listOf(EditedMediaItemSequence(listOf(edited))))
            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
            .build()
    }

    private fun onExportCompleted(request: Request) {
        val file = outputFile
        transformer = null
        pollJob?.cancel()
        _state.value = State.Running(progress = 100, etaMs = 0L)
        scope.launch {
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
        val cause = e.cause?.message?.let { " / $it" } ?: ""
        _state.value = State.Failed("${e.errorCode}: ${e.message ?: ""}$cause")
    }

    companion object {
        const val EXPORT_DIR = "export"
    }
}
