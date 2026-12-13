package com.reelspro.ai.ui.editor

import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.transformer.EncoderUtil
import com.reelspro.ai.ReelsApp
import com.reelspro.ai.data.editState
import com.reelspro.ai.media.VideoExporter
import com.reelspro.ai.media.VideoProbe
import com.reelspro.core.AspectPreset
import com.reelspro.core.EditHistory
import com.reelspro.core.EditState
import com.reelspro.core.ExportMath
import com.reelspro.core.ExportResolution
import com.reelspro.core.FrameMode
import com.reelspro.core.Trim
import com.reelspro.core.VideoCodec
import com.reelspro.core.VideoSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

data class ExportSettings(
    val resolution: ExportResolution = ExportResolution.P1080,
    val codec: VideoCodec = VideoCodec.H264,
    val bitrateMbps: Float = 10f,
)

data class EditorUiState(
    val loading: Boolean = true,
    val loadFailed: Boolean = false,
    val projectName: String = "",
    val durationMs: Long = 0L,
    val sourceSize: VideoSize = VideoSize(16, 9),
    val edit: EditState = EditState(0L, 0L),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val toolsVisible: Boolean = true,
    val thumbnails: List<ImageBitmap> = emptyList(),
    val exportSettings: ExportSettings = ExportSettings(),
    val h265Supported: Boolean = false,
)

@OptIn(UnstableApi::class)
class EditorViewModel(
    private val app: ReelsApp,
    private val projectId: Long,
) : AndroidViewModel(app) {

    private val repository = app.repository
    private val history = EditHistory(EditState(0L, 0L))
    private val _ui = MutableStateFlow(EditorUiState())
    val ui: StateFlow<EditorUiState> = _ui.asStateFlow()

    val player: ExoPlayer = ExoPlayer.Builder(app).build()
    val exporter = VideoExporter(app, viewModelScope)

    private var sourceUri: Uri? = null
    private var ticker: Job? = null

    init {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _ui.update { it.copy(isPlaying = isPlaying) }
            }

            override fun onPlayerError(error: PlaybackException) {
                _ui.update { it.copy(loadFailed = true, isPlaying = false) }
            }
        })
        viewModelScope.launch { load() }
        viewModelScope.launch {
            val hevc = withContext(Dispatchers.Default) {
                runCatching { EncoderUtil.getSupportedEncoders(MimeTypes.VIDEO_H265).isNotEmpty() }
                    .getOrDefault(false)
            }
            _ui.update { it.copy(h265Supported = hevc) }
        }
    }

    private suspend fun load() {
        val project = repository.get(projectId)
        if (project == null) {
            _ui.update { it.copy(loading = false, loadFailed = true) }
            return
        }
        val uri = Uri.parse(project.sourceUri)
        val info = withContext(Dispatchers.IO) { VideoProbe.probe(app, uri) }
        if (info == null) {
            _ui.update { it.copy(loading = false, loadFailed = true, projectName = project.name) }
            return
        }
        sourceUri = uri
        val duration = info.durationMs
        val stored = project.editState
        val (start, end) = Trim.clamp(stored.trimStartMs, stored.trimEndMs, duration, movedStart = false)
        val edit = stored.copy(trimStartMs = start, trimEndMs = end)
        history.reset(edit)

        val resolution = ExportResolution.defaultFor(info.displaySize)
        _ui.update {
            it.copy(
                loading = false,
                projectName = project.name,
                durationMs = duration,
                sourceSize = info.displaySize,
                edit = edit,
                canUndo = false,
                canRedo = false,
                positionMs = edit.trimStartMs,
                exportSettings = ExportSettings(
                    resolution = resolution,
                    codec = VideoCodec.H264,
                    bitrateMbps = ExportMath.defaultBitrateMbps(resolution, VideoCodec.H264),
                ),
            )
        }

        player.setMediaItem(MediaItem.fromUri(uri))
        player.prepare()
        player.seekTo(edit.trimStartMs)
        startTicker()
        loadThumbnails(uri, duration, info.displaySize)
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = viewModelScope.launch {
            while (isActive) {
                val edit = _ui.value.edit
                var pos = player.currentPosition
                if (player.isPlaying && pos >= edit.trimEndMs) {
                    // Preview plays only the selected part, then loops back to its start.
                    player.seekTo(edit.trimStartMs)
                    pos = edit.trimStartMs
                }
                if (pos != _ui.value.positionMs) {
                    _ui.update { it.copy(positionMs = pos.coerceIn(0L, it.durationMs)) }
                }
                delay(if (player.isPlaying) 33L else 150L)
            }
        }
    }

    private fun loadThumbnails(uri: Uri, durationMs: Long, size: VideoSize) {
        viewModelScope.launch {
            val height = 96
            val width = (height * size.ratio).roundToInt().coerceIn(32, 400)
            val frames = withContext(Dispatchers.IO) {
                VideoProbe.stripFrames(app, uri, durationMs, count = 10, maxWidth = width, maxHeight = height)
            }
            _ui.update { it.copy(thumbnails = frames.map { bmp -> bmp.asImageBitmap() }) }
        }
    }

    // ---------- playback ----------

    fun togglePlay() {
        if (player.isPlaying) {
            player.pause()
            return
        }
        val edit = _ui.value.edit
        val pos = player.currentPosition
        if (player.playbackState == Player.STATE_ENDED || pos < edit.trimStartMs || pos >= edit.trimEndMs - 30) {
            player.seekTo(edit.trimStartMs)
        }
        player.play()
    }

    fun pause() = player.pause()

    fun seekTo(ms: Long) {
        val target = ms.coerceIn(0L, _ui.value.durationMs)
        player.seekTo(target)
        _ui.update { it.copy(positionMs = target) }
    }

    // ---------- editing ----------

    /** Live update while a trim handle is dragged; [commitEdit] records it for undo. */
    fun updateTrim(startMs: Long, endMs: Long, movedStart: Boolean) {
        val state = _ui.value
        val (s, e) = Trim.clamp(startMs, endMs, state.durationMs, movedStart)
        player.pause()
        player.seekTo(if (movedStart) s else e)
        _ui.update { it.copy(edit = it.edit.copy(trimStartMs = s, trimEndMs = e), positionMs = if (movedStart) s else e) }
    }

    fun setTrimStartAtPlayhead() {
        val state = _ui.value
        val (s, e) = Trim.clamp(state.positionMs, state.edit.trimEndMs, state.durationMs, movedStart = true)
        commit(state.edit.copy(trimStartMs = s, trimEndMs = e))
    }

    fun setTrimEndAtPlayhead() {
        val state = _ui.value
        val (s, e) = Trim.clamp(state.edit.trimStartMs, state.positionMs, state.durationMs, movedStart = false)
        commit(state.edit.copy(trimStartMs = s, trimEndMs = e))
    }

    fun setAspect(aspect: AspectPreset) = commit(_ui.value.edit.copy(aspect = aspect))

    fun setMode(mode: FrameMode) = commit(_ui.value.edit.copy(mode = mode))

    fun updatePan(pan: Float) {
        _ui.update { it.copy(edit = it.edit.copy(pan = pan.coerceIn(0f, 1f))) }
    }

    fun commitEdit() = commit(_ui.value.edit)

    fun undo() {
        history.undo()?.let { applyRestored(it) }
    }

    fun redo() {
        history.redo()?.let { applyRestored(it) }
    }

    fun toggleTools() = _ui.update { it.copy(toolsVisible = !it.toolsVisible) }

    private fun commit(edit: EditState) {
        val changed = history.push(edit)
        _ui.update { it.copy(edit = edit, canUndo = history.canUndo, canRedo = history.canRedo) }
        if (changed) persist(edit)
    }

    private fun applyRestored(edit: EditState) {
        _ui.update { it.copy(edit = edit, canUndo = history.canUndo, canRedo = history.canRedo) }
        val pos = player.currentPosition
        if (pos < edit.trimStartMs || pos > edit.trimEndMs) seekTo(edit.trimStartMs)
        persist(edit)
    }

    /** Autosave: every committed edit is written immediately, outliving this screen. */
    private fun persist(edit: EditState) {
        app.appScope.launch { repository.saveEdit(projectId, edit) }
    }

    // ---------- export ----------

    fun setExportResolution(resolution: ExportResolution) = _ui.update {
        val codec = it.exportSettings.codec
        it.copy(exportSettings = ExportSettings(resolution, codec, ExportMath.defaultBitrateMbps(resolution, codec)))
    }

    fun setExportCodec(codec: VideoCodec) = _ui.update {
        if (codec == VideoCodec.H265 && !it.h265Supported) return@update it
        val resolution = it.exportSettings.resolution
        it.copy(exportSettings = ExportSettings(resolution, codec, ExportMath.defaultBitrateMbps(resolution, codec)))
    }

    fun setExportBitrate(mbps: Float) = _ui.update {
        val clean = (mbps * 2).roundToInt() / 2f
        it.copy(exportSettings = it.exportSettings.copy(
            bitrateMbps = clean.coerceIn(ExportMath.MIN_BITRATE_MBPS, ExportMath.MAX_BITRATE_MBPS)
        ))
    }

    fun startExport() {
        val uri = sourceUri ?: return
        val state = _ui.value
        player.pause()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        exporter.start(
            VideoExporter.Request(
                sourceUri = uri,
                sourceSize = state.sourceSize,
                edit = state.edit,
                resolution = state.exportSettings.resolution,
                codec = state.exportSettings.codec,
                bitrateBps = ExportMath.mbpsToBps(state.exportSettings.bitrateMbps),
                fileName = "ReelsProAI_$stamp.mp4",
            )
        )
    }

    fun cancelExport() = exporter.cancel()

    fun closeExportResult() = exporter.reset()

    override fun onCleared() {
        exporter.release()
        ticker?.cancel()
        player.release()
        super.onCleared()
    }

    companion object {
        fun factory(projectId: Long): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as ReelsApp
                EditorViewModel(app, projectId)
            }
        }
    }
}
