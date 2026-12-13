package com.reelspro.ai.ui.highlights

import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.reelspro.ai.R
import com.reelspro.ai.ReelsApp
import com.reelspro.ai.data.ProjectRepository
import com.reelspro.ai.media.HighlightAnalyzer
import com.reelspro.ai.media.ReframeAnalyzer
import com.reelspro.core.Clip
import com.reelspro.core.Highlight
import com.reelspro.core.HighlightMath
import com.reelspro.core.HighlightMode
import com.reelspro.core.MomentSignals
import com.reelspro.core.Timeline
import com.reelspro.core.Transition
import com.reelspro.core.TransitionKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class HighlightsPhase { ANALYZING, READY, FAILED }

data class HighlightsUi(
    val phase: HighlightsPhase = HighlightsPhase.ANALYZING,
    val progress: Float = 0f,
    val mode: HighlightMode = HighlightMode.GENERAL,
    val highlights: List<Highlight> = emptyList(),
    /** Frame at each highlight's peak, by peak time. */
    val thumbs: Map<Long, ImageBitmap> = emptyMap(),
    val reelMs: Long = 30_000L,
    val durationMs: Long = 0L,
    val creating: Boolean = false,
)

/** Finds the best moments of one video and turns them into projects. */
class HighlightsViewModel(
    private val app: ReelsApp,
    private val uri: Uri,
    mode: HighlightMode,
) : AndroidViewModel(app) {
    companion object {
        const val COUNT = 8
        val REEL_LENGTHS = listOf(15_000L, 30_000L, 60_000L)

        fun factory(uri: Uri, mode: HighlightMode): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as ReelsApp
                HighlightsViewModel(app, uri, mode)
            }
        }
    }

    private val repository = app.repository
    private val _ui = MutableStateFlow(HighlightsUi(mode = mode))
    val ui: StateFlow<HighlightsUi> = _ui.asStateFlow()
    private var clip: Clip? = null
    private var signals: MomentSignals? = null

    init {
        viewModelScope.launch {
            val c = repository.probeClip(uri)
            if (c == null || c.isImage) {
                _ui.update { it.copy(phase = HighlightsPhase.FAILED) }
                return@launch
            }
            clip = c
            _ui.update { it.copy(durationMs = c.durationMs) }
            val s = HighlightAnalyzer.analyze(app, uri, c.durationMs) { p -> _ui.update { it.copy(progress = p) } }
            if (s == null) {
                _ui.update { it.copy(phase = HighlightsPhase.FAILED) }
                return@launch
            }
            signals = s
            repick()
            _ui.update { it.copy(phase = HighlightsPhase.READY) }
        }
    }

    fun setMode(mode: HighlightMode) {
        _ui.update { it.copy(mode = mode) }
        repick()
    }

    fun setReelLength(ms: Long) = _ui.update { it.copy(reelMs = ms) }

    private fun repick() {
        val s = signals ?: return
        val list = HighlightMath.pick(s, _ui.value.mode, COUNT)
        _ui.update { it.copy(highlights = list) }
        loadThumbs(list)
    }

    private fun loadThumbs(list: List<Highlight>) {
        viewModelScope.launch {
            val missing = list.map { it.peakMs }.filterNot { _ui.value.thumbs.containsKey(it) }
            if (missing.isEmpty()) return@launch
            withContext(Dispatchers.IO) {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(app, uri)
                    for (ms in missing) {
                        val b = r.getScaledFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 180) ?: continue
                        val img = b.asImageBitmap()
                        _ui.update { it.copy(thumbs = it.thumbs + (ms to img)) }
                    }
                } catch (_: Exception) {
                } finally {
                    r.release()
                }
            }
        }
    }

    private fun baseName(): String = repository.nameOf(uri)?.substringBeforeLast('.') ?: app.getString(R.string.highlights_video)

    /** One project with the best moments in order, faded into each other, in 9:16. */
    fun createReel(onCreated: (Long) -> Unit) {
        val c = clip ?: return
        val s = signals ?: return
        if (_ui.value.creating) return
        _ui.update { it.copy(creating = true) }
        viewModelScope.launch {
            // More candidates than shown, so the reel can be filled.
            val candidates = HighlightMath.pick(s, _ui.value.mode, 20, minRelative = 0f)
            val pieces = HighlightMath.forReel(candidates, _ui.value.reelMs)
            val plain = pieces.mapIndexed { i, h ->
                c.copy(
                    id = ProjectRepository.newId(),
                    trimStartMs = h.startMs,
                    trimEndMs = h.endMs,
                    transitionOut = if (i == pieces.lastIndex) Transition() else Transition(TransitionKind.FADE_BLACK.id, 400),
                )
            }
            // A wide video gets smart reframe, so the action stays inside the 9:16 frame.
            val clips = plain.map { piece ->
                val path = runCatching { ReframeAnalyzer.follow(app, piece, 9f / 16f) {} }.getOrNull()
                if (path.isNullOrEmpty()) piece else piece.copy(follow = path)
            }
            val name = app.getString(R.string.highlights_reel_name, baseName(), _ui.value.reelMs / 1000)
            val id = if (clips.isEmpty()) null
            else repository.createFromTimeline(Timeline(clips = clips, aspectId = "9:16", modeId = "crop"), name)
            _ui.update { it.copy(creating = false) }
            if (id != null) onCreated(id)
        }
    }

    /** A project with just this moment, in 9:16. */
    fun createFromHighlight(h: Highlight, onCreated: (Long) -> Unit) {
        val c = clip ?: return
        if (_ui.value.creating) return
        _ui.update { it.copy(creating = true) }
        viewModelScope.launch {
            val piece = c.copy(id = ProjectRepository.newId(), trimStartMs = h.startMs, trimEndMs = h.endMs)
            val name = app.getString(R.string.highlights_clip_name, baseName(), com.reelspro.core.Formatting.time(h.startMs))
            val id = repository.createFromTimeline(Timeline(clips = listOf(piece), aspectId = "9:16", modeId = "crop"), name)
            _ui.update { it.copy(creating = false) }
            if (id != null) onCreated(id)
        }
    }
}
