package com.reelspro.ai.ui.cover

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.reelspro.ai.ReelsApp
import com.reelspro.ai.media.CoverRenderer
import com.reelspro.ai.media.GallerySaver
import com.reelspro.ai.media.ReframeAnalyzer
import com.reelspro.core.CoverMath
import com.reelspro.core.CoverShape
import com.reelspro.core.CoverStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.max

enum class CoverPhase { LOADING, READY, FAILED }
enum class CoverSaved { NONE, SAVED, FAILED }

data class CoverUi(
    val phase: CoverPhase = CoverPhase.LOADING,
    val durationMs: Long = 0L,
    val timeMs: Long = 0L,
    /** Suggested frames (time, thumbnail), best first. */
    val suggestions: List<Pair<Long, ImageBitmap>> = emptyList(),
    val title: String = "",
    val subtitle: String = "",
    val shape: CoverShape = CoverShape.REEL,
    val style: CoverStyle = CoverStyle.BOTTOM,
    /** Where the crop sits across the frame, 0..1 (a face moves it automatically). */
    val center: Float = 0.5f,
    val preview: ImageBitmap? = null,
    val saving: Boolean = false,
    val saved: CoverSaved = CoverSaved.NONE,
)

/** Cover maker: pick a frame of the video (or a suggested one), add a title, save it to the gallery. */
class CoverViewModel(private val app: ReelsApp, private val uri: Uri) : AndroidViewModel(app) {
    companion object {
        private const val FRAME_MAX = 1080
        private const val SAMPLES = 24

        fun factory(uri: Uri): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as ReelsApp
                CoverViewModel(app, uri)
            }
        }
    }

    private val _ui = MutableStateFlow(CoverUi())
    val ui: StateFlow<CoverUi> = _ui.asStateFlow()
    private val retriever = MediaMetadataRetriever()
    private val lock = Mutex()
    private var frame: Bitmap? = null
    private var frameJob: Job? = null
    private var renderJob: Job? = null
    private var face: Pair<Float, Float>? = null

    /** Crop center that keeps the face in, along the axis the crop moves for [shape]. */
    private fun centerFor(shape: CoverShape): Float {
        val f = frame ?: return 0.5f
        val p = face ?: return 0.5f
        return if (f.width.toFloat() / f.height > shape.ratio) p.first else p.second
    }

    init {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { retriever.setDataSource(app, uri) }.isSuccess
            }
            val duration = if (ok) withContext(Dispatchers.IO) {
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            } else 0L
            if (duration <= 0L) {
                _ui.update { it.copy(phase = CoverPhase.FAILED) }
                return@launch
            }
            _ui.update { it.copy(durationMs = duration, timeMs = duration / 3) }
            loadFrame(duration / 3, firstTime = true)
            suggest(duration)
        }
    }

    private suspend fun grab(ms: Long, maxSide: Int): Bitmap? = lock.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                retriever.getScaledFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST, maxSide, maxSide)
            }.getOrNull()
        }
    }

    /** Looks at frames across the video and keeps the sharpest, best lit ones (faces count extra). */
    private suspend fun suggest(duration: Long) {
        val found = ArrayList<Triple<Long, Float, Bitmap>>()
        for (i in 0 until SAMPLES) {
            val ms = duration * (2 * i + 1) / (2 * SAMPLES)
            val b = grab(ms, 320) ?: continue
            val score = withContext(Dispatchers.Default) {
                val g = gray(b)
                CoverMath.frameScore(g.first, g.second, g.third) + if (ReframeAnalyzer.faceCenter(b) != null) 0.3f else 0f
            }
            found += Triple(ms, score, b)
        }
        val best = CoverMath.best(found.map { it.second }, 6)
        _ui.update { u -> u.copy(suggestions = best.map { found[it].first to found[it].third.asImageBitmap() }) }
        if (best.isNotEmpty() && _ui.value.timeMs == duration / 3) pickTime(found[best[0]].first)
    }

    private fun gray(b: Bitmap): Triple<IntArray, Int, Int> {
        val w = 48
        val h = max(2, b.height * w / b.width)
        val s = Bitmap.createScaledBitmap(b, w, h, true)
        val px = IntArray(w * h)
        s.getPixels(px, 0, w, 0, 0, w, h)
        return Triple(IntArray(w * h) { i -> val c = px[i]; ((c shr 16 and 0xFF) * 3 + (c shr 8 and 0xFF) * 6 + (c and 0xFF)) / 10 }, w, h)
    }

    fun pickTime(ms: Long) {
        _ui.update { it.copy(timeMs = ms.coerceIn(0L, it.durationMs), saved = CoverSaved.NONE) }
        frameJob?.cancel()
        frameJob = viewModelScope.launch {
            delay(80)
            loadFrame(ms, firstTime = false)
        }
    }

    private suspend fun loadFrame(ms: Long, firstTime: Boolean) {
        val b = grab(ms, FRAME_MAX) ?: run {
            if (firstTime) _ui.update { it.copy(phase = CoverPhase.FAILED) }
            return
        }
        frame = b
        // Center the crop on a face when there is one.
        val face = withContext(Dispatchers.Default) { ReframeAnalyzer.faceCenter(Bitmap.createScaledBitmap(b, 320, max(2, b.height * 320 / b.width), true)) }
        this.face = face
        _ui.update { it.copy(phase = CoverPhase.READY, center = centerFor(it.shape)) }
        render()
    }

    fun setTitle(v: String) { _ui.update { it.copy(title = v.take(80), saved = CoverSaved.NONE) }; render() }
    fun setSubtitle(v: String) { _ui.update { it.copy(subtitle = v.take(60), saved = CoverSaved.NONE) }; render() }
    fun setShape(v: CoverShape) { _ui.update { it.copy(shape = v, center = centerFor(v), saved = CoverSaved.NONE) }; render() }
    fun setStyle(v: CoverStyle) { _ui.update { it.copy(style = v, saved = CoverSaved.NONE) }; render() }
    fun setCenter(v: Float) { _ui.update { it.copy(center = v.coerceIn(0f, 1f), saved = CoverSaved.NONE) }; render() }

    private fun render() {
        val f = frame ?: return
        val u = _ui.value
        renderJob?.cancel()
        renderJob = viewModelScope.launch(Dispatchers.Default) {
            delay(60)
            val bmp = CoverRenderer.render(f, u.shape, u.center, u.title, u.subtitle, u.style, scale = 0.4f)
            _ui.update { it.copy(preview = bmp.asImageBitmap()) }
        }
    }

    fun save() {
        val f = frame ?: return
        val u = _ui.value
        if (u.saving) return
        _ui.update { it.copy(saving = true) }
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val bmp = CoverRenderer.render(f, u.shape, u.center, u.title, u.subtitle, u.style)
                    GallerySaver.saveImage(app, bmp, "cover_${System.currentTimeMillis()}.jpg")
                }.isSuccess
            }
            _ui.update { it.copy(saving = false, saved = if (ok) CoverSaved.SAVED else CoverSaved.FAILED) }
        }
    }

    override fun onCleared() {
        runCatching { retriever.release() }
    }
}
