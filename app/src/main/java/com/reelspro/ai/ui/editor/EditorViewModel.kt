package com.reelspro.ai.ui.editor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaRecorder
import android.net.Uri
import android.content.Context
import android.os.Build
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
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.image.ImageOutput
import androidx.media3.transformer.EncoderUtil
import com.reelspro.ai.ReelsApp
import com.reelspro.ai.data.ProjectRepository
import com.reelspro.ai.data.timeline
import com.reelspro.ai.media.AudioLevels
import com.reelspro.ai.media.AudioPreview
import com.reelspro.ai.media.LowerPreview
import com.reelspro.ai.media.VoiceProcessor
import com.reelspro.ai.media.VideoExporter
import com.reelspro.ai.media.VideoProbe
import com.reelspro.core.AspectPreset
import com.reelspro.core.AudioItem
import com.reelspro.core.AudioKind
import com.reelspro.core.Transition
import com.reelspro.core.Clip
import com.reelspro.core.ColorAdjust
import com.reelspro.core.EditHistory
import com.reelspro.core.ExportMath
import com.reelspro.core.ExportResolution
import com.reelspro.core.FrameMode
import com.reelspro.core.LogoCorner
import com.reelspro.core.LogoItem
import com.reelspro.core.MsRange
import com.reelspro.core.RazorMath
import com.reelspro.core.SilenceLevel
import com.reelspro.core.SilenceMath
import com.reelspro.core.SilenceSettings
import com.reelspro.core.SplitLayout
import com.reelspro.core.SplitMath
import com.reelspro.core.FoundCut
import com.reelspro.core.CaptionStyle
import com.reelspro.ai.media.CaptionMaker
import com.reelspro.ai.media.ReframeAnalyzer
import com.reelspro.ai.media.SpeechException
import com.reelspro.ai.media.SpeechSupport
import com.reelspro.core.TextItem
import com.reelspro.core.Timeline
import com.reelspro.core.TimelineOps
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
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

data class ExportSettings(
    val resolution: ExportResolution = ExportResolution.P1080,
    val codec: VideoCodec = VideoCodec.H264,
    val bitrateMbps: Float = 10f,
)

/** A few frames of one source video, with the source time of each frame. */
data class Filmstrip(val timesMs: List<Long>, val frames: List<ImageBitmap>)

/** Short messages shown at the bottom of the editor. */
enum class EditorMessage { SPLIT_TOO_CLOSE, LAST_CLIP, IMPORT_FAILED, LOGO_FAILED, MUSIC_FAILED, MIC_FAILED, MIC_DENIED, RECORD_TOO_SHORT, SILENCE_REMOVED, NO_SILENCE, NO_SOUND, RANGE_DELETED, RANGE_TOO_SHORT, RANGE_ALL,
    CAPTIONS_DONE, CAPTIONS_NONE, CAPTIONS_OLD_ANDROID, CAPTIONS_UNAVAILABLE, CAPTIONS_MODEL, CAPTIONS_FAILED, CAPTIONS_BUSY, CAPTIONS_MIC,
    FOLLOW_DONE, FOLLOW_NONE }

/** Pauses found in the sound. [removed] holds the indices of [cuts] that will be taken out. */
data class SilenceReview(
    val cuts: List<FoundCut>,
    val removed: Set<Int>,
    val allClips: Boolean,
    /** Play the preview as if the chosen pauses were already gone. */
    val skipInPreview: Boolean = false,
) {
    val removedMs: Long get() = removed.sumOf { cuts.getOrNull(it)?.timeline?.lengthMs ?: 0L }
}

data class EditorUiState(
    val loading: Boolean = true,
    val loadFailed: Boolean = false,
    val projectName: String = "",
    val timeline: Timeline = Timeline(clips = emptyList()),
    val selectedClip: Int = 0,
    val selectedTextId: String? = null,
    val selectedAudioId: String? = null,
    /** Recording a voice-over right now. */
    val recording: Boolean = false,
    /** Clip under the playhead (its size drives the preview framing). */
    val playingClip: Int = 0,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val isPlaying: Boolean = false,
    /** Playhead in timeline (output) time. */
    val positionMs: Long = 0L,
    /** While a trim handle is dragged: the source time shown in the preview. */
    val scrubSourceMs: Long? = null,
    val toolsVisible: Boolean = true,
    val busy: Boolean = false,
    val filmstrips: Map<String, Filmstrip> = emptyMap(),
    val message: EditorMessage? = null,
    /** Number shown in [message] where it has one (milliseconds removed). */
    val messageArg: Long = 0L,
    val silenceLevel: SilenceLevel = SilenceLevel.MEDIUM,
    val silenceSettings: SilenceSettings = SilenceSettings(),
    /** Looking for silence right now. */
    val silenceBusy: Boolean = false,
    /** Pauses found and waiting for the user's review; null when not reviewing. */
    val silenceReview: SilenceReview? = null,
    /** Part of the timeline picked to delete: its start and end (either may be unset). */
    val rangeStartMs: Long? = null,
    val rangeEndMs: Long? = null,
    /** How much of the timeline the frame-precise cut view shows across its width. */
    val cutSpanMs: Long = RazorMath.DEFAULT_SPAN_MS,
    /** Listening to the result of a cut before making it: this part is jumped over. */
    val cutPreview: MsRange? = null,
    /** Language for auto captions, as a BCP 47 tag. */
    val captionLanguage: String = "ar-EG",
    val captionStyle: CaptionStyle = CaptionStyle.BOX,
    val captionsBusy: Boolean = false,
    val followBusy: Boolean = false,
    val reviewBusy: Boolean = false,
    val review: com.reelspro.core.ReelReview? = null,
    val titleIdeas: List<String> = emptyList(),
    val hashtagIdeas: List<String> = emptyList(),
    val followProgress: Float = 0f,
    val captionsProgress: Float = 0f,
    /** Waiting for the user to allow the phone's online speech service. */
    val captionsAskOnline: Boolean = false,
    /** Lower track clip in the split-screen preview right now (null: gap or split off). */
    val lowerShown: Int? = null,
    /** Lower track clip picked in the split-screen panel, by clip id. */
    val selectedLowerId: String? = null,
    /** Drawing tool picked: a drag on the picture adds this shape; null when not drawing. */
    val drawKind: com.reelspro.core.DrawKind? = null,
    val selectedDrawingId: String? = null,
    val exportSettings: ExportSettings = ExportSettings(),
    val h265Supported: Boolean = false,
) {
    val durationMs: Long get() = timeline.totalMs
    val selected: Clip? get() = timeline.clips.getOrNull(selectedClip)
    val selectedText: TextItem? get() = timeline.texts.firstOrNull { it.id == selectedTextId }
    val selectedAudio: AudioItem? get() = timeline.audios.firstOrNull { it.id == selectedAudioId }
    val lowerClip: Clip? get() = lowerShown?.let { timeline.lower.getOrNull(it)?.clip }
    val selectedLower: com.reelspro.core.LowerClip? get() = timeline.lower.firstOrNull { it.clip.id == selectedLowerId }
    val selectedDrawing: com.reelspro.core.Drawing? get() = timeline.drawings.firstOrNull { it.id == selectedDrawingId }
    /** Clip shown in the preview right now. */
    val previewClip: Clip? get() = timeline.clips.getOrNull(if (scrubSourceMs != null) selectedClip else playingClip)
    val previewSource: VideoSize
        get() = timeline.clips.getOrNull(if (scrubSourceMs != null) selectedClip else playingClip)?.source
            ?: timeline.clips.firstOrNull()?.source ?: VideoSize(9, 16)
}

@OptIn(UnstableApi::class)
class EditorViewModel(
    private val app: ReelsApp,
    private val projectId: Long,
) : AndroidViewModel(app) {

    private val repository = app.repository
    private val history = EditHistory(Timeline(clips = emptyList()))
    private val _ui = MutableStateFlow(EditorUiState())
    val ui: StateFlow<EditorUiState> = _ui.asStateFlow()

    /** Voice clean-up in the preview; switched on and off for the clip being played. */
    private val previewVoice = VoiceProcessor(enabled = false)
    val player: ExoPlayer = ExoPlayer.Builder(app, object : DefaultRenderersFactory(app) {
        override fun buildAudioSink(
            context: Context,
            enableFloatOutput: Boolean,
            enableAudioTrackPlaybackParams: Boolean,
        ): AudioSink = DefaultAudioSink.Builder(context)
            .setAudioProcessors(arrayOf(previewVoice))
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
            .build()
    }).build()
    val exporter = VideoExporter(app, viewModelScope)
    private val audioPreview = AudioPreview(app)
    private val lowerPreview = LowerPreview(app)
    /** Player for the lower half of a split screen. */
    val lowerPlayer: Player get() = lowerPreview.player

    /** Current photo when the player is on an image clip (ExoPlayer hands images out as bitmaps). */
    private val _previewImage = MutableStateFlow<ImageBitmap?>(null)
    val previewImage: StateFlow<ImageBitmap?> = _previewImage.asStateFlow()

    private var recorder: MediaRecorder? = null
    private var recordFile: File? = null
    private var recordStartMs = 0L
    private var recordId = ""

    private var ticker: Job? = null

    /** What the player currently holds, to avoid reloading it when only overlays change. */
    private var loadedPlaylist: List<Triple<String, Long, Long>> = emptyList()
    private var scrubbing = false

    init {
        player.setImageOutput(object : ImageOutput {
            override fun onImageAvailable(presentationTimeUs: Long, bitmap: Bitmap) {
                _previewImage.value = bitmap.asImageBitmap()
            }

            override fun onDisabled() = Unit
        })
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                // A pause by the user ends listening to a cut (a jump while playing does not pause).
                _ui.update { it.copy(isPlaying = isPlaying, cutPreview = if (isPlaying || player.playbackState == Player.STATE_BUFFERING) it.cutPreview else null) }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (!scrubbing) applyClipParams()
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
        val stored = project.timeline
        // Re-read each video: it may have been edited or replaced since the project was saved.
        val checked = withContext(Dispatchers.IO) {
            stored.clips.map { c ->
                if (c.isImage) {
                    val path = Uri.parse(c.uri).path
                    if (path == null || !File(path).exists()) return@withContext null
                    return@map c
                }
                val info = VideoProbe.probe(app, Uri.parse(c.uri)) ?: return@withContext null
                val (s, e) = Trim.clamp(c.trimStartMs, c.trimEndMs.coerceAtMost(info.durationMs), info.durationMs, false)
                c.copy(
                    durationMs = info.durationMs,
                    width = info.displaySize.width,
                    height = info.displaySize.height,
                    hasAudio = info.hasAudio,
                    trimStartMs = s,
                    trimEndMs = e,
                )
            }
        }
        if (checked == null || checked.isEmpty()) {
            _ui.update { it.copy(loading = false, loadFailed = true, projectName = project.name) }
            return
        }
        val timeline = TimelineOps.normalize(stored.copy(clips = checked))
        history.reset(timeline)
        val first = timeline.clips.first()
        val resolution = ExportResolution.defaultFor(first.source)
        _ui.update {
            it.copy(
                loading = false,
                projectName = project.name,
                timeline = timeline,
                canUndo = false,
                canRedo = false,
                positionMs = 0L,
                exportSettings = ExportSettings(
                    resolution = resolution,
                    codec = VideoCodec.H264,
                    bitrateMbps = ExportMath.defaultBitrateMbps(resolution, VideoCodec.H264),
                ),
            )
        }
        syncPlayer(timeline, keepTimeMs = 0L)
        player.prepare()
        startTicker()
        timeline.clips.forEach { loadFilmstrip(it) }
        timeline.lower.forEach { loadFilmstrip(it.clip) }
    }

    // ---------- player ----------

    private fun playlistOf(t: Timeline) = t.clips.map { Triple(it.uri, it.trimStartMs, it.trimEndMs) }

    private fun mediaItemOf(c: Clip): MediaItem = if (c.isImage) {
        MediaItem.Builder()
            .setUri(Uri.parse(c.uri))
            .setMediaId(c.id)
            .setMimeType(c.mimeType ?: MimeTypes.IMAGE_JPEG)
            .setImageDurationMs(c.trimmedMs)
            .build()
    } else MediaItem.Builder()
        .setUri(Uri.parse(c.uri))
        .setMediaId(c.id)
        .setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(c.trimStartMs)
                .setEndPositionMs(c.trimEndMs)
                .build()
        )
        .build()

    /** Puts the timeline's clips in the player (only when they changed) and seeks to [keepTimeMs]. */
    private fun syncPlayer(t: Timeline, keepTimeMs: Long) {
        val playlist = playlistOf(t)
        val loc = t.locate(keepTimeMs) ?: return
        val offset = loc.sourceMs - t.clips[loc.index].trimStartMs
        if (playlist != loadedPlaylist) {
            loadedPlaylist = playlist
            player.setMediaItems(t.clips.map(::mediaItemOf), loc.index, offset)
        } else {
            player.seekTo(loc.index, offset)
        }
        applyClipParams()
        _ui.update { it.copy(positionMs = keepTimeMs.coerceIn(0L, t.totalMs), playingClip = loc.index) }
    }

    /** Speed and volume of the clip being played (the player has one setting for both). */
    private fun applyClipParams() {
        val t = _ui.value.timeline
        val c = t.clips.getOrNull(player.currentMediaItemIndex) ?: return
        player.playbackParameters = PlaybackParameters(if (c.isImage) 1f else c.speed)
        player.volume = if (recorder != null) 0f else c.volume.coerceIn(0f, 1f)
        previewVoice.enabled = c.enhanceVoice && !c.isImage
        _ui.update { it.copy(playingClip = player.currentMediaItemIndex) }
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = viewModelScope.launch {
            while (isActive) {
                if (!scrubbing) {
                    val t = _ui.value.timeline
                    val i = player.currentMediaItemIndex
                    val c = t.clips.getOrNull(i)
                    if (c != null) {
                        val pos = t.timelineTimeOf(i, c.trimStartMs + player.currentPosition)
                        if (pos != _ui.value.positionMs || i != _ui.value.playingClip) {
                            _ui.update { it.copy(positionMs = pos, playingClip = i) }
                        }
                        // Listening to a cut before making it: jump over the part.
                        val cp = _ui.value.cutPreview
                        if (cp != null && player.isPlaying && pos >= cp.startMs && pos < cp.endMs) {
                            seekTo(cp.endMs)
                        } else if (cp != null && player.isPlaying && pos > cp.endMs + CUT_PREROLL_MS) {
                            // Heard enough of the join: stop there.
                            player.pause()
                            _ui.update { it.copy(cutPreview = null) }
                        }
                        // Listening to the review: jump over each pause that will be cut.
                        val review = _ui.value.silenceReview
                        if (review != null && review.skipInPreview && player.isPlaying) {
                            review.removed.mapNotNull { review.cuts.getOrNull(it) }
                                .firstOrNull { pos >= it.timeline.startMs && pos < it.timeline.endMs - 30 }
                                ?.let { seekTo(it.timeline.endMs) }
                        }
                    }
                    val ui = _ui.value
                    // Voice-over recording is muted in the preview and stops at the end of the video.
                    audioPreview.sync(t, ui.positionMs, player.isPlaying && recorder == null)
                    val shown = lowerPreview.sync(t, ui.positionMs, player.isPlaying, muted = recorder != null)
                    if (shown != ui.lowerShown) _ui.update { it.copy(lowerShown = shown) }
                    if (recorder != null && (player.playbackState == Player.STATE_ENDED || ui.positionMs >= t.totalMs - 40)) {
                        stopRecording()
                    }
                } else {
                    audioPreview.pauseAll()
                    lowerPreview.pause()
                }
                delay(if (player.isPlaying) 33L else 150L)
            }
        }
    }

    private fun loadFilmstrip(c: Clip) {
        if (_ui.value.filmstrips.containsKey(c.uri)) return
        if (c.isImage) {
            viewModelScope.launch {
                val frame = withContext(Dispatchers.IO) {
                    runCatching {
                        val opts = BitmapFactory.Options().apply { inSampleSize = 8 }
                        BitmapFactory.decodeFile(Uri.parse(c.uri).path, opts)
                    }.getOrNull()
                } ?: return@launch
                val img = frame.asImageBitmap()
                val count = 12
                val times = (0 until count).map { i -> ((c.durationMs * (i + 0.5)) / count).toLong() }
                _ui.update { it.copy(filmstrips = it.filmstrips + (c.uri to Filmstrip(times, List(count) { img }))) }
            }
            return
        }
        viewModelScope.launch {
            val count = 12
            val height = 72
            val width = (height * c.source.ratio).roundToInt().coerceIn(24, 256)
            val frames = withContext(Dispatchers.IO) {
                VideoProbe.stripFrames(app, Uri.parse(c.uri), c.durationMs, count, width, height)
            }
            if (frames.isEmpty()) return@launch
            val times = (0 until frames.size).map { i -> ((c.durationMs * (i + 0.5)) / frames.size).toLong() }
            _ui.update {
                it.copy(filmstrips = it.filmstrips + (c.uri to Filmstrip(times, frames.map { b -> b.asImageBitmap() })))
            }
        }
    }

    // ---------- playback ----------

    fun togglePlay() {
        if (recorder != null) {
            stopRecording()
            return
        }
        if (player.isPlaying) {
            player.pause()
            return
        }
        val ui = _ui.value
        if (player.playbackState == Player.STATE_ENDED || ui.positionMs >= ui.durationMs - 40) {
            seekTo(0L)
        }
        player.play()
    }

    fun pause() = player.pause()

    fun play() = player.play()

    fun seekTo(timeMs: Long) {
        val t = _ui.value.timeline
        val target = timeMs.coerceIn(0L, t.totalMs)
        val loc = t.locate(target) ?: return
        player.seekTo(loc.index, loc.sourceMs - t.clips[loc.index].trimStartMs)
        _ui.update { it.copy(positionMs = target, playingClip = loc.index) }
        applyClipParams()
    }

    // ---------- selection ----------

    fun selectClip(index: Int) {
        if (index !in _ui.value.timeline.clips.indices) return
        _ui.update { it.copy(selectedClip = index) }
    }

    fun selectText(id: String?) = _ui.update { it.copy(selectedTextId = id) }

    fun toggleTools() = _ui.update { it.copy(toolsVisible = !it.toolsVisible) }

    fun clearMessage() = _ui.update { it.copy(message = null) }

    fun showMessage(message: EditorMessage) = _ui.update { it.copy(message = message) }

    // ---------- clips ----------

    fun addClips(uris: List<Uri>) {
        if (uris.isEmpty()) return
        _ui.update { it.copy(busy = true) }
        viewModelScope.launch {
            val clips = uris.mapNotNull { repository.probeClip(it) }
            if (clips.isEmpty()) {
                _ui.update { it.copy(busy = false, message = EditorMessage.IMPORT_FAILED) }
                return@launch
            }
            val ui = _ui.value
            val at = (ui.selectedClip + 1).coerceIn(0, ui.timeline.clips.size)
            val t = TimelineOps.addClips(ui.timeline, clips, at)
            commit(t, keepTimeMs = t.startOf(at), select = at)
            _ui.update { it.copy(busy = false, message = if (clips.size < uris.size) EditorMessage.IMPORT_FAILED else null) }
            clips.forEach { loadFilmstrip(it) }
        }
    }

    // ---------- smart sound ----------

    fun setEnhanceVoice(on: Boolean) {
        val ui = _ui.value
        commit(TimelineOps.setEnhanceVoice(ui.timeline, ui.selectedClip, on))
        applyClipParams()
    }

    fun setSilenceLevel(level: SilenceLevel) {
        _ui.update { it.copy(silenceLevel = level, silenceSettings = it.silenceSettings.copy(thresholdDb = level.thresholdDb)) }
        redetect()
    }

    /** Changes the detection settings; an open review is found again at once. */
    fun setSilenceSettings(settings: SilenceSettings) {
        _ui.update { it.copy(silenceSettings = settings.clamped()) }
        redetect()
    }

    /** Sound levels per clip (by uri and trim), so changing a setting doesn't decode again. */
    private val levelCache = HashMap<String, FloatArray>()

    private fun cacheKey(c: Clip) = "${c.uri}|${c.trimStartMs}|${c.trimEndMs}"

    private suspend fun levelsOf(c: Clip): FloatArray? {
        levelCache[cacheKey(c)]?.let { return it }
        val levels = withContext(Dispatchers.Default) {
            AudioLevels.read(app, Uri.parse(c.uri), c.trimStartMs, c.trimEndMs, SilenceMath.WINDOW_MS)
        } ?: return null
        levelCache[cacheKey(c)] = levels
        return levels
    }

    /**
     * Finds pauses by decoding each clip's sound on the phone and shows them for review:
     * nothing is cut until [applySilenceReview]. [allClips] false looks at the selected clip only.
     */
    fun findSilence(allClips: Boolean) {
        val start = _ui.value
        if (start.silenceBusy || start.timeline.clips.isEmpty()) return
        player.pause()
        _ui.update { it.copy(silenceBusy = true) }
        viewModelScope.launch {
            val review = detect(start.timeline, allClips, if (allClips) null else start.selectedClip)
            when {
                review == null -> _ui.update { it.copy(silenceBusy = false, message = EditorMessage.NO_SOUND) }
                review.cuts.isEmpty() -> _ui.update { it.copy(silenceBusy = false, silenceReview = review, message = EditorMessage.NO_SILENCE) }
                else -> _ui.update { it.copy(silenceBusy = false, silenceReview = review) }
            }
        }
    }

    /** All pauses in the chosen clips with the current settings; null when none has sound. */
    private suspend fun detect(t: Timeline, allClips: Boolean, only: Int?): SilenceReview? {
        val settings = _ui.value.silenceSettings
        val cuts = mutableListOf<FoundCut>()
        var withSound = 0
        for (i in t.clips.indices) {
            if (only != null && i != only) continue
            val c = t.clips[i]
            if (c.isImage || !c.hasAudio) continue
            val levels = levelsOf(c) ?: continue
            withSound++
            val silences = SilenceMath.silences(levels, SilenceMath.WINDOW_MS, settings)
                .map { MsRange(it.startMs + c.trimStartMs, it.endMs + c.trimStartMs) }
            cuts += TimelineOps.foundCuts(t, i, silences)
        }
        if (withSound == 0) return null
        return SilenceReview(cuts, cuts.indices.toSet(), allClips)
    }

    private fun redetect() {
        val review = _ui.value.silenceReview ?: return
        val t = _ui.value.timeline
        viewModelScope.launch {
            val fresh = detect(t, review.allClips, if (review.allClips) null else _ui.value.selectedClip) ?: return@launch
            _ui.update { it.copy(silenceReview = fresh.copy(skipInPreview = review.skipInPreview)) }
        }
    }

    /** Keeps or restores one found pause. */
    fun toggleSilenceCut(index: Int) = _ui.update { ui ->
        val r = ui.silenceReview ?: return@update ui
        ui.copy(silenceReview = r.copy(removed = if (index in r.removed) r.removed - index else r.removed + index))
    }

    fun setAllSilenceCuts(remove: Boolean) = _ui.update { ui ->
        val r = ui.silenceReview ?: return@update ui
        ui.copy(silenceReview = r.copy(removed = if (remove) r.cuts.indices.toSet() else emptySet()))
    }

    /** Plays from a little before a pause, to hear it. */
    fun listenToSilenceCut(index: Int) {
        val cut = _ui.value.silenceReview?.cuts?.getOrNull(index) ?: return
        _ui.update { ui -> ui.copy(silenceReview = ui.silenceReview?.copy(skipInPreview = false)) }
        seekTo((cut.timeline.startMs - 1500).coerceAtLeast(0L))
        player.play()
    }

    /** Plays the whole video jumping over the pauses that will be cut. */
    fun previewWithoutSilence() {
        _ui.update { ui -> ui.copy(silenceReview = ui.silenceReview?.copy(skipInPreview = true)) }
        seekTo(0L)
        player.play()
    }

    fun closeSilenceReview() {
        _ui.update { it.copy(silenceReview = null) }
    }

    /** Cuts the chosen pauses out in one step (one undo). */
    fun applySilenceReview() {
        val ui = _ui.value
        val r = ui.silenceReview ?: return
        player.pause()
        val chosen = r.removed.mapNotNull { r.cuts.getOrNull(it) }.groupBy({ it.clipIndex }, { it.source })
        val result = TimelineOps.cut(ui.timeline, chosen, ProjectRepository::newId)
        if (result == null) {
            _ui.update { it.copy(silenceReview = null, message = EditorMessage.NO_SILENCE) }
            return
        }
        commit(result.timeline, keepTimeMs = 0L, select = 0)
        _ui.update { it.copy(silenceReview = null, message = EditorMessage.SILENCE_REMOVED, messageArg = result.removedMs) }
    }

    /** Quick path: find and cut with the current settings, no review. */
    fun removeSilence(allClips: Boolean) {
        val start = _ui.value
        if (start.silenceBusy || start.timeline.clips.isEmpty()) return
        player.pause()
        _ui.update { it.copy(silenceBusy = true) }
        viewModelScope.launch {
            val review = detect(start.timeline, allClips, if (allClips) null else start.selectedClip)
            val result = review?.let { r ->
                TimelineOps.cut(start.timeline, r.cuts.groupBy({ it.clipIndex }, { it.source }), ProjectRepository::newId)
            }
            when {
                result != null -> {
                    commit(result.timeline, keepTimeMs = 0L, select = if (allClips) 0 else start.selectedClip)
                    _ui.update { it.copy(silenceBusy = false, message = EditorMessage.SILENCE_REMOVED, messageArg = result.removedMs) }
                }
                review == null -> _ui.update { it.copy(silenceBusy = false, message = EditorMessage.NO_SOUND) }
                else -> _ui.update { it.copy(silenceBusy = false, message = EditorMessage.NO_SILENCE) }
            }
        }
    }

    // ---------- auto captions ----------

    /** The user allowed the phone's online speech service for this session. */
    private var onlineSpeechAllowed = false

    fun setCaptionLanguage(tag: String) = _ui.update { it.copy(captionLanguage = tag) }

    fun setCaptionStyle(style: CaptionStyle) {
        _ui.update { it.copy(captionStyle = style) }
        val t = _ui.value.timeline
        if (t.texts.any { it.caption }) commit(TimelineOps.setCaptionStyle(t, style))
    }

    fun clearCaptions() = commit(TimelineOps.clearCaptions(_ui.value.timeline))

    fun dismissOnlineSpeech() = _ui.update { it.copy(captionsAskOnline = false) }

    fun allowOnlineSpeech() {
        onlineSpeechAllowed = true
        _ui.update { it.copy(captionsAskOnline = false) }
        makeCaptions()
    }

    /**
     * Hears the words in every clip and puts them on the video as timed captions (one undo).
     * Uses the phone's offline speech recognition when it has one; otherwise asks before using
     * the phone's online speech service.
     */
    fun makeCaptions() {
        val start = _ui.value
        if (start.captionsBusy || start.timeline.clips.isEmpty()) return
        if (!SpeechSupport.supported()) {
            _ui.update { it.copy(message = EditorMessage.CAPTIONS_OLD_ANDROID) }
            return
        }
        val onDevice = SpeechSupport.onDeviceAvailable(app)
        if (!onDevice) {
            if (!SpeechSupport.serviceAvailable(app)) {
                _ui.update { it.copy(message = EditorMessage.CAPTIONS_UNAVAILABLE) }
                return
            }
            if (!onlineSpeechAllowed) {
                _ui.update { it.copy(captionsAskOnline = true) }
                return
            }
        }
        val engine = SpeechSupport.engine(app, onDevice) ?: return
        player.pause()
        _ui.update { it.copy(captionsBusy = true, captionsProgress = 0f) }
        viewModelScope.launch {
            val t = start.timeline
            val result = try {
                CaptionMaker.make(app, t, engine, start.captionLanguage) { p -> _ui.update { it.copy(captionsProgress = p) } }
            } catch (e: SpeechException) {
                android.util.Log.w("Captions", "speech failed: ${e.reason} ${e.message}")
                val msg = when (e.reason) {
                    SpeechException.Reason.LANGUAGE_MISSING -> {
                        SpeechSupport.requestModel(app, start.captionLanguage)
                        EditorMessage.CAPTIONS_MODEL
                    }
                    SpeechException.Reason.BUSY -> EditorMessage.CAPTIONS_BUSY
                    SpeechException.Reason.NOT_AVAILABLE -> EditorMessage.CAPTIONS_MIC
                    SpeechException.Reason.FAILED -> EditorMessage.CAPTIONS_FAILED
                }
                // Offline speech for this language may be missing: the online service can still do it.
                val askOnline = onDevice && e.reason == SpeechException.Reason.LANGUAGE_MISSING &&
                    SpeechSupport.serviceAvailable(app) && !onlineSpeechAllowed
                _ui.update { it.copy(captionsBusy = false, message = msg, captionsAskOnline = askOnline) }
                return@launch
            } catch (e: Exception) {
                android.util.Log.w("Captions", "captions failed", e)
                _ui.update { it.copy(captionsBusy = false, message = EditorMessage.CAPTIONS_FAILED) }
                return@launch
            }
            when {
                result == null -> _ui.update { it.copy(captionsBusy = false, message = EditorMessage.NO_SOUND) }
                result.lines.isEmpty() -> _ui.update { it.copy(captionsBusy = false, message = EditorMessage.CAPTIONS_NONE) }
                else -> {
                    // The timeline may have changed meanwhile only through undo; captions go on the one they were made for.
                    commit(TimelineOps.setCaptions(t, result.lines, _ui.value.captionStyle, ProjectRepository::newId))
                    _ui.update { it.copy(captionsBusy = false, message = EditorMessage.CAPTIONS_DONE, messageArg = result.lines.size.toLong()) }
                }
            }
        }
    }

    // ---------- delete any part ----------

    fun markRangeStart() = _ui.update { it.copy(rangeStartMs = it.positionMs) }

    fun markRangeEnd() = _ui.update { it.copy(rangeEndMs = it.positionMs) }

    fun clearRange() = _ui.update { it.copy(rangeStartMs = null, rangeEndMs = null) }

    /** Deletes the marked part of the timeline, across clips (one undo). */
    fun deleteRange() {
        val ui = _ui.value
        val a = ui.rangeStartMs ?: return
        val b = ui.rangeEndMs ?: return
        if (kotlin.math.abs(b - a) < RazorMath.MIN_CUT_MS) {
            _ui.update { it.copy(message = EditorMessage.RANGE_TOO_SHORT) }
            return
        }
        val r = TimelineOps.deleteRange(ui.timeline, a, b, ProjectRepository::newId)
        if (r == null) {
            _ui.update { it.copy(message = EditorMessage.RANGE_ALL) }
            return
        }
        player.pause()
        val at = minOf(a, b).coerceAtMost(r.timeline.totalMs)
        commit(r.timeline, keepTimeMs = at, select = r.timeline.locate(at)?.index ?: 0)
        _ui.update {
            it.copy(rangeStartMs = null, rangeEndMs = null, cutPreview = null, message = EditorMessage.RANGE_DELETED, messageArg = r.removedMs)
        }
    }

    // ---------- frame-precise cut (razor) ----------

    private val _wave = MutableStateFlow<Map<String, FloatArray>>(emptyMap())
    /** Sound level of each source file, one value per [WAVE_WINDOW_MS], scaled so its loudest part is 1. */
    val wave: StateFlow<Map<String, FloatArray>> = _wave.asStateFlow()
    private val frameRates = mutableMapOf<String, Float>()
    private var waveJob: Job? = null

    /** Reads the sound wave (and frame rate) of every clip's file not read yet. */
    fun loadWave() {
        if (waveJob?.isActive == true) return
        waveJob = viewModelScope.launch {
            val todo = _ui.value.timeline.clips.filter { !it.isImage && it.uri !in _wave.value }.distinctBy { it.uri }
            for (c in todo) {
                val uri = Uri.parse(c.uri)
                frameRates[c.uri] = withContext(Dispatchers.IO) { readFrameRate(uri) }
                val levels = if (!c.hasAudio) null else withContext(Dispatchers.IO) {
                    runCatching { AudioLevels.read(app, uri, 0L, c.durationMs, WAVE_WINDOW_MS) }.getOrNull()
                }
                val lv = levels ?: FloatArray(0)
                val peak = (lv.maxOrNull() ?: 0f).coerceAtLeast(0.01f)
                // Square root so quiet speech still shows, as editors draw it.
                _wave.update { it + (c.uri to FloatArray(lv.size) { i -> kotlin.math.sqrt((lv[i] / peak).coerceIn(0f, 1f)) }) }
            }
        }
    }

    private fun readFrameRate(uri: Uri): Float {
        val ex = android.media.MediaExtractor()
        return try {
            ex.setDataSource(app, uri, null)
            (0 until ex.trackCount).map { ex.getTrackFormat(it) }
                .firstOrNull { it.getString(android.media.MediaFormat.KEY_MIME)?.startsWith("video/") == true }
                ?.let { f -> if (f.containsKey(android.media.MediaFormat.KEY_FRAME_RATE)) f.getNumber(android.media.MediaFormat.KEY_FRAME_RATE)?.toFloat() else null }
                ?: RazorMath.DEFAULT_FPS
        } catch (e: Exception) {
            RazorMath.DEFAULT_FPS
        } finally {
            ex.release()
        }
    }

    /** Frame rate of the clip at [timeMs] on the timeline. */
    fun fpsAt(timeMs: Long): Float {
        val t = _ui.value.timeline
        val c = t.locate(timeMs)?.let { t.clips[it.index] } ?: return RazorMath.DEFAULT_FPS
        return frameRates[c.uri] ?: RazorMath.DEFAULT_FPS
    }

    fun zoomCut(factor: Float) = _ui.update { it.copy(cutSpanMs = RazorMath.zoom(it.cutSpanMs, factor, it.durationMs)) }

    fun setCutSpan(spanMs: Long) = _ui.update { it.copy(cutSpanMs = RazorMath.clampSpan(spanMs, it.durationMs)) }

    /** Drag on the cut view: the picture follows, paused. */
    fun scrubCut(timeMs: Long) {
        if (player.isPlaying) player.pause()
        _ui.update { it.copy(cutPreview = null) }
        seekTo(timeMs.coerceIn(0L, _ui.value.durationMs))
    }

    /** One frame (or more) forward or back. */
    fun stepFrames(frames: Int) {
        val ui = _ui.value
        scrubCut(RazorMath.step(ui.positionMs, frames, fpsAt(ui.positionMs), ui.durationMs))
    }

    /** Puts the start or the end of the part to delete at [timeMs] (on a frame). */
    fun setCutEdge(start: Boolean, timeMs: Long) {
        val ui = _ui.value
        val ms = RazorMath.snap(timeMs, fpsAt(timeMs)).coerceIn(0L, ui.durationMs)
        _ui.update { if (start) it.copy(rangeStartMs = ms, cutPreview = null) else it.copy(rangeEndMs = ms, cutPreview = null) }
    }

    /** Moves an edge by [frames] and shows that frame. */
    fun nudgeCutEdge(start: Boolean, frames: Int) {
        val ui = _ui.value
        val from = (if (start) ui.rangeStartMs else ui.rangeEndMs) ?: ui.positionMs
        val ms = RazorMath.step(from, frames, fpsAt(from), ui.durationMs)
        setCutEdge(start, ms)
        scrubCut(ms)
    }

    /** Plays from a little before the part, jumping over it, to hear the cut before making it. */
    fun previewCut() {
        val ui = _ui.value
        val a = ui.rangeStartMs ?: return
        val b = ui.rangeEndMs ?: return
        val from = minOf(a, b)
        val to = maxOf(a, b)
        seekTo((from - CUT_PREROLL_MS).coerceAtLeast(0L))
        _ui.update { it.copy(cutPreview = MsRange(from, to)) }
        player.play()
    }

    fun stopCutPreview() = _ui.update { it.copy(cutPreview = null) }

    fun splitAtPlayhead() {
        val ui = _ui.value
        val r = TimelineOps.split(ui.timeline, ui.positionMs, ProjectRepository::newId)
        if (r == null) {
            _ui.update { it.copy(message = EditorMessage.SPLIT_TOO_CLOSE) }
            return
        }
        commit(r.timeline, keepTimeMs = ui.positionMs, select = r.secondIndex)
    }

    fun deleteClip() {
        val ui = _ui.value
        val t = TimelineOps.delete(ui.timeline, ui.selectedClip)
        if (t == null) {
            _ui.update { it.copy(message = EditorMessage.LAST_CLIP) }
            return
        }
        val select = ui.selectedClip.coerceAtMost(t.clips.lastIndex)
        commit(t, keepTimeMs = t.startOf(select), select = select)
    }

    fun duplicateClip() {
        val ui = _ui.value
        val t = TimelineOps.duplicate(ui.timeline, ui.selectedClip, ProjectRepository::newId)
        commit(t, keepTimeMs = t.startOf(ui.selectedClip + 1), select = ui.selectedClip + 1)
    }

    fun moveClip(delta: Int) {
        val ui = _ui.value
        val (t, index) = TimelineOps.move(ui.timeline, ui.selectedClip, delta)
        commit(t, keepTimeMs = t.startOf(index), select = index)
    }

    /** Live speed while the slider moves; [commitSpeed] records it. */
    fun previewSpeed(speed: Float) {
        val ui = _ui.value
        val t = TimelineOps.setSpeed(ui.timeline, ui.selectedClip, speed)
        _ui.update { it.copy(timeline = t) }
        applyClipParams()
    }

    fun commitSpeed() {
        val ui = _ui.value
        val loc = ui.timeline.startOf(ui.selectedClip)
        commit(ui.timeline, keepTimeMs = loc)
    }

    fun setSpeed(speed: Float) {
        val ui = _ui.value
        val t = TimelineOps.setSpeed(ui.timeline, ui.selectedClip, speed)
        commit(t, keepTimeMs = t.startOf(ui.selectedClip))
    }

    fun previewVolume(volume: Float) {
        val ui = _ui.value
        _ui.update { it.copy(timeline = TimelineOps.setVolume(ui.timeline, ui.selectedClip, volume)) }
        applyClipParams()
    }

    fun commitVolume() = commit(_ui.value.timeline)

    // ---------- trim (source time of the selected clip) ----------

    /** Live update while a trim handle is dragged; the preview shows the handle's frame. */
    fun updateTrim(startMs: Long, endMs: Long, movedStart: Boolean) {
        val ui = _ui.value
        val c = ui.selected ?: return
        if (c.isImage) {
            // A photo looks the same at every moment: only the length changes.
            _ui.update { it.copy(timeline = TimelineOps.setTrim(ui.timeline, ui.selectedClip, startMs, endMs, movedStart)) }
            return
        }
        if (!scrubbing) {
            scrubbing = true
            player.pause()
            loadedPlaylist = emptyList()
            player.setMediaItem(MediaItem.fromUri(Uri.parse(c.uri)))
            player.prepare()
        }
        val t = TimelineOps.setTrim(ui.timeline, ui.selectedClip, startMs, endMs, movedStart)
        val nc = t.clips[ui.selectedClip]
        val shown = if (movedStart) nc.trimStartMs else nc.trimEndMs
        player.seekTo(shown)
        _ui.update { it.copy(timeline = t, scrubSourceMs = shown) }
    }

    fun commitTrim() {
        val ui = _ui.value
        val shown = ui.scrubSourceMs
        scrubbing = false
        _ui.update { it.copy(scrubSourceMs = null) }
        val c = ui.selected ?: return
        val time = ui.timeline.timelineTimeOf(ui.selectedClip, (shown ?: c.trimStartMs).coerceIn(c.trimStartMs, c.trimEndMs))
        commit(ui.timeline, keepTimeMs = time)
    }

    /** Tap / drag on the trim bar outside the handles: move the playhead inside the selected clip. */
    fun seekInSelected(sourceMs: Long) {
        val ui = _ui.value
        val c = ui.selected ?: return
        seekTo(ui.timeline.timelineTimeOf(ui.selectedClip, sourceMs.coerceIn(c.trimStartMs, c.trimEndMs)))
    }

    fun setTrimStartAtPlayhead() = trimAtPlayhead(start = true)
    fun setTrimEndAtPlayhead() = trimAtPlayhead(start = false)

    private fun trimAtPlayhead(start: Boolean) {
        val ui = _ui.value
        val loc = ui.timeline.locate(ui.positionMs) ?: return
        if (loc.index != ui.selectedClip) return
        val c = ui.timeline.clips[loc.index]
        val t = if (start) TimelineOps.setTrim(ui.timeline, loc.index, loc.sourceMs, c.trimEndMs, true)
        else TimelineOps.setTrim(ui.timeline, loc.index, c.trimStartMs, loc.sourceMs, false)
        commit(t, keepTimeMs = t.startOf(loc.index) + if (start) 0 else t.clips[loc.index].outputMs - 1)
    }

    // ---------- rotation, zoom, transitions ----------

    fun rotateClip() {
        val ui = _ui.value
        commit(TimelineOps.rotateClockwise(ui.timeline, ui.selectedClip))
    }

    fun setZoomLive(zoom: Float) {
        val ui = _ui.value
        _ui.update { it.copy(timeline = TimelineOps.setZoom(ui.timeline, ui.selectedClip, zoom)) }
    }

    fun setKenBurns(on: Boolean) {
        val ui = _ui.value
        commit(TimelineOps.setKenBurns(ui.timeline, ui.selectedClip, on))
    }

    fun setTransition(transition: Transition) {
        val ui = _ui.value
        commit(TimelineOps.setTransition(ui.timeline, ui.selectedClip, transition))
    }

    /** Plays the cut between the selected clip and the next one, from a little before it. */
    fun previewTransition() {
        val ui = _ui.value
        if (ui.selectedClip >= ui.timeline.clips.lastIndex) return
        val cut = ui.timeline.startOf(ui.selectedClip + 1)
        seekTo((cut - 1500L).coerceAtLeast(0L))
        player.play()
    }

    // ---------- music and voice-over ----------

    fun selectAudio(id: String?) = _ui.update { it.copy(selectedAudioId = id) }

    fun addMusic(uri: Uri) {
        _ui.update { it.copy(busy = true) }
        viewModelScope.launch {
            val item = repository.importMusic(uri, ProjectRepository.newId())
            _ui.update { it.copy(busy = false) }
            if (item == null) {
                _ui.update { it.copy(message = EditorMessage.MUSIC_FAILED) }
                return@launch
            }
            commit(TimelineOps.addAudio(_ui.value.timeline, item))
            _ui.update { it.copy(selectedAudioId = item.id) }
        }
    }

    fun updateAudioLive(item: AudioItem) = _ui.update {
        it.copy(timeline = it.timeline.copy(audios = it.timeline.audios.map { a -> if (a.id == item.id) item else a }))
    }

    fun updateAudio(item: AudioItem) = commit(TimelineOps.updateAudio(_ui.value.timeline, item))

    fun setAudioStartAtPlayhead() {
        val ui = _ui.value
        val item = ui.selectedAudio ?: return
        updateAudio(item.copy(startMs = ui.positionMs))
    }

    fun deleteAudio() {
        val ui = _ui.value
        val item = ui.selectedAudio ?: return
        commit(TimelineOps.deleteAudio(ui.timeline, item.id))
        _ui.update { it.copy(selectedAudioId = null) }
    }

    /** Starts recording from the microphone at the playhead while the video plays silently. */
    fun startRecording() {
        if (recorder != null) return
        val ui = _ui.value
        if (ui.positionMs >= ui.durationMs - 200) seekTo(0L)
        val id = ProjectRepository.newId()
        val file = repository.newVoiceFile(id)
        val rec = try {
            @Suppress("DEPRECATION")
            (if (Build.VERSION.SDK_INT >= 31) MediaRecorder(app) else MediaRecorder()).apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(44_100)
                setAudioEncodingBitRate(128_000)
                setAudioChannels(1)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }
        } catch (e: Exception) {
            file.delete()
            _ui.update { it.copy(message = EditorMessage.MIC_FAILED) }
            return
        }
        recorder = rec
        recordFile = file
        recordId = id
        recordStartMs = _ui.value.positionMs
        applyClipParams()
        player.play()
        _ui.update { it.copy(recording = true) }
    }

    fun stopRecording() {
        val rec = recorder ?: return
        recorder = null
        player.pause()
        applyClipParams()
        val ok = runCatching { rec.stop() }.isSuccess
        rec.release()
        _ui.update { it.copy(recording = false) }
        val file = recordFile ?: return
        recordFile = null
        if (!ok) {
            file.delete()
            _ui.update { it.copy(message = EditorMessage.RECORD_TOO_SHORT) }
            return
        }
        viewModelScope.launch {
            val duration = withContext(Dispatchers.IO) { VideoProbe.audioDurationMs(app, Uri.fromFile(file)) }
            if (duration == null || duration < 300) {
                file.delete()
                _ui.update { it.copy(message = EditorMessage.RECORD_TOO_SHORT) }
                return@launch
            }
            val item = AudioItem(
                id = recordId,
                uri = Uri.fromFile(file).toString(),
                kindId = AudioKind.VOICE.id,
                durationMs = duration,
                startMs = recordStartMs,
            )
            commit(TimelineOps.addAudio(_ui.value.timeline, item), keepTimeMs = recordStartMs)
            _ui.update { it.copy(selectedAudioId = item.id) }
        }
    }

    // ---------- texts ----------

    fun addText(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val ui = _ui.value
        val id = ProjectRepository.newId()
        commit(TimelineOps.addText(ui.timeline, ui.positionMs, clean, id))
        _ui.update { it.copy(selectedTextId = id) }
    }

    fun updateText(item: TextItem) = commit(TimelineOps.updateText(_ui.value.timeline, item))

    /** Live move while the text is dragged on the preview; [commitTextMove] records it. */
    fun moveTextLive(id: String, x: Float, y: Float) {
        val ui = _ui.value
        val item = ui.timeline.texts.firstOrNull { it.id == id } ?: return
        _ui.update { it.copy(timeline = TimelineOps.updateText(ui.timeline, item.copy(x = x, y = y))) }
    }

    fun commitTextMove() = commit(_ui.value.timeline)

    fun setTextStartAtPlayhead() {
        val ui = _ui.value
        val item = ui.selectedText ?: return
        val start = ui.positionMs
        val end = if (item.endMs - start >= TimelineOps.MIN_TEXT_MS) item.endMs else start + item.durationMs
        updateText(item.copy(startMs = start, endMs = end))
    }

    fun setTextEndAtPlayhead() {
        val ui = _ui.value
        val item = ui.selectedText ?: return
        val end = ui.positionMs
        if (end - item.startMs < TimelineOps.MIN_TEXT_MS) return
        updateText(item.copy(endMs = end))
    }

    fun deleteText() {
        val ui = _ui.value
        val id = ui.selectedTextId ?: return
        commit(TimelineOps.deleteText(ui.timeline, id))
        _ui.update { it.copy(selectedTextId = null) }
    }

    // ---------- logo ----------

    fun setLogoImage(uri: Uri) {
        _ui.update { it.copy(busy = true) }
        viewModelScope.launch {
            val imported = repository.importLogo(uri)
            _ui.update { it.copy(busy = false) }
            if (imported == null) {
                _ui.update { it.copy(message = EditorMessage.LOGO_FAILED) }
                return@launch
            }
            val old = _ui.value.timeline.logo
            val logo = old?.copy(path = imported.path, imageWidth = imported.imageWidth, imageHeight = imported.imageHeight)
                ?: imported
            commit(_ui.value.timeline.copy(logo = logo))
        }
    }

    fun updateLogo(logo: LogoItem) = commit(_ui.value.timeline.copy(logo = logo))

    fun updateLogoLive(logo: LogoItem) = _ui.update { it.copy(timeline = it.timeline.copy(logo = logo)) }

    fun setLogoCorner(corner: LogoCorner) {
        val logo = _ui.value.timeline.logo ?: return
        updateLogo(logo.copy(corner = corner))
    }

    fun removeLogo() = commit(_ui.value.timeline.copy(logo = null))

    // ---------- color ----------

    fun setColorLive(color: ColorAdjust) = _ui.update { it.copy(timeline = it.timeline.copy(color = color)) }

    fun setColor(color: ColorAdjust) = commit(_ui.value.timeline.copy(color = color))

    // ---------- canvas ----------

    // A follow path is made for one frame shape, so a new shape drops it.
    fun setAspect(aspect: AspectPreset) {
        val t = _ui.value.timeline
        if (t.aspectId == aspect.id) return
        commit(t.copy(aspectId = aspect.id, clips = t.clips.map { it.copy(follow = emptyList()) }))
    }

    /** Smart reframe: every video clip follows its subject (face, or else movement) inside the frame. */
    fun smartFollow() {
        val start = _ui.value
        if (start.followBusy || start.timeline.clips.isEmpty()) return
        player.pause()
        _ui.update { it.copy(followBusy = true, followProgress = 0f) }
        viewModelScope.launch {
            val t = start.timeline
            val n = t.clips.size
            val paths = t.clips.mapIndexed { i, clip ->
                ReframeAnalyzer.follow(app, clip, t.ratio) { p -> _ui.update { it.copy(followProgress = (i + p) / n) } }
            }
            val cur = _ui.value.timeline
            if (paths.all { it == null } || cur.clips.map { it.id } != t.clips.map { it.id }) {
                _ui.update { it.copy(followBusy = false, message = EditorMessage.FOLLOW_NONE) }
                return@launch
            }
            val byId = t.clips.zip(paths).associate { (c, p) -> c.id to p }
            _ui.update { it.copy(followBusy = false, message = EditorMessage.FOLLOW_DONE) }
            commit(cur.copy(modeId = FrameMode.CROP.id, clips = cur.clips.map { c -> byId[c.id]?.let { c.copy(follow = it) } ?: c }))
        }
    }

    /** Reel check and title/hashtag ideas; measures the pauses on the phone first. */
    fun reviewReel() {
        val start = _ui.value
        if (start.reviewBusy || start.timeline.clips.isEmpty()) return
        _ui.update { it.copy(reviewBusy = true) }
        viewModelScope.launch {
            val t = start.timeline
            var silent = 0L
            var measured = true
            for (c in t.clips) {
                if (c.isImage || !c.hasAudio) continue
                val levels = levelsOf(c)
                if (levels == null) { measured = false; continue }
                silent += (SilenceMath.silences(levels, SilenceMath.WINDOW_MS, SilenceSettings()).sumOf { it.endMs - it.startMs } / c.speed).toLong()
            }
            val share = if (measured && t.totalMs > 0) (silent.toFloat() / t.totalMs).coerceIn(0f, 1f) else null
            val review = com.reelspro.core.ReelReviewer.review(t, share)
            val captionLines = t.texts.filter { it.caption }.sortedBy { it.startMs }.map { it.text }
            val words = (captionLines + t.texts.filter { !it.caption }.map { it.text }).joinToString(" ")
            val keys = com.reelspro.core.ContentIdeas.keywords(words)
            _ui.update {
                it.copy(
                    reviewBusy = false,
                    review = review,
                    titleIdeas = com.reelspro.core.ContentIdeas.titles(captionLines, keys),
                    hashtagIdeas = if (keys.isEmpty()) emptyList() else com.reelspro.core.ContentIdeas.hashtags(keys.take(5), listOf("reels", "ريلز")),
                )
            }
        }
    }

    fun stopFollow() {
        val t = _ui.value.timeline
        commit(t.copy(clips = t.clips.map { it.copy(follow = emptyList()) }))
    }

    fun setMode(mode: FrameMode) = commit(_ui.value.timeline.copy(modeId = mode.id))

    fun updatePan(pan: Float) = _ui.update { it.copy(timeline = it.timeline.copy(pan = pan.coerceIn(0f, 1f))) }

    fun commitCurrent() = commit(_ui.value.timeline)

    // ---------- split screen ----------

    /** Turns split screen on (as a 9:16 reel: talking on top, match below) or off. */
    fun setSplit(on: Boolean) {
        val t = _ui.value.timeline
        if (t.split.enabled == on) return
        var n = t.copy(split = t.split.copy(enabled = on))
        if (on && t.aspect != AspectPreset.PORTRAIT_9_16) {
            n = n.copy(aspectId = AspectPreset.PORTRAIT_9_16.id, clips = n.clips.map { it.copy(follow = emptyList()) })
        }
        if (!on) _ui.update { it.copy(drawKind = null) }
        commit(n)
    }

    /** Live change while a slider moves; [commitCurrent] saves it when the finger lifts. */
    fun updateSplit(change: (SplitLayout) -> SplitLayout) = _ui.update {
        it.copy(timeline = it.timeline.copy(split = SplitMath.normalize(it.timeline.copy(split = change(it.timeline.split))).split))
    }

    /** Adds match clips to the lower track, one after the other from the playhead. */
    fun addLowerClips(uris: List<Uri>) {
        if (uris.isEmpty()) return
        _ui.update { it.copy(busy = true) }
        viewModelScope.launch {
            val clips = uris.mapNotNull { repository.probeClip(it) }.filter { !it.isImage }
            if (clips.isEmpty()) {
                _ui.update { it.copy(busy = false, message = EditorMessage.IMPORT_FAILED) }
                return@launch
            }
            val ui = _ui.value
            var t = ui.timeline
            var at = ui.positionMs
            for (c in clips) {
                t = SplitMath.add(t, c, at)
                at += c.outputMs
            }
            _ui.update { it.copy(busy = false, selectedLowerId = clips.first().id) }
            commit(t)
            clips.forEach { loadFilmstrip(it) }
        }
    }

    fun selectLower(id: String?) = _ui.update { it.copy(selectedLowerId = id) }

    /** Moves the picked lower clip so it starts at the playhead. */
    fun moveLowerToPlayhead() {
        val ui = _ui.value
        val i = ui.timeline.lower.indexOfFirst { it.clip.id == ui.selectedLowerId }
        if (i < 0) return
        commit(SplitMath.move(ui.timeline, i, ui.positionMs))
    }

    fun removeLower() {
        val ui = _ui.value
        val i = ui.timeline.lower.indexOfFirst { it.clip.id == ui.selectedLowerId }
        if (i < 0) return
        _ui.update { it.copy(selectedLowerId = null) }
        commit(SplitMath.remove(ui.timeline, i))
    }

    /** Live trim of the picked lower clip (source times); [commitCurrent] saves it. */
    fun trimLower(startMs: Long, endMs: Long) = _ui.update { ui ->
        val lower = ui.timeline.lower.map { l ->
            if (l.clip.id != ui.selectedLowerId) l else {
                val d = l.clip.durationMs
                val s = startMs.coerceIn(0L, (d - MIN_LOWER_MS).coerceAtLeast(0L))
                l.copy(clip = l.clip.copy(trimStartMs = s, trimEndMs = endMs.coerceIn(s + MIN_LOWER_MS, d)))
            }
        }
        ui.copy(timeline = ui.timeline.copy(lower = lower))
    }

    // ---------- drawings ----------

    fun setDrawKind(kind: com.reelspro.core.DrawKind?) = _ui.update { it.copy(drawKind = kind) }

    /** Adds a shape from a drag on the picture (points 0..1 of the drawing area), from the playhead. */
    fun addDrawing(x1: Float, y1: Float, x2: Float, y2: Float) {
        val ui = _ui.value
        val kind = ui.drawKind ?: return
        if (kotlin.math.hypot(x2 - x1, y2 - y1) < 0.02f) return
        val start = ui.positionMs
        val end = (start + DRAWING_MS).coerceAtMost(ui.durationMs)
        if (end - start < SplitMath.MIN_PIECE_MS) return
        val d = com.reelspro.core.Drawing(
            ProjectRepository.newId(), kind.id,
            x1.coerceIn(0f, 1f), y1.coerceIn(0f, 1f), x2.coerceIn(0f, 1f), y2.coerceIn(0f, 1f),
            start, end, color = ui.selectedDrawing?.color ?: com.reelspro.core.Drawing.YELLOW,
        )
        _ui.update { it.copy(selectedDrawingId = d.id) }
        commit(ui.timeline.copy(drawings = ui.timeline.drawings + d))
    }

    fun selectDrawing(id: String?) = _ui.update { it.copy(selectedDrawingId = id) }

    fun updateDrawing(change: (com.reelspro.core.Drawing) -> com.reelspro.core.Drawing) {
        val ui = _ui.value
        val id = ui.selectedDrawingId ?: return
        commit(SplitMath.normalize(ui.timeline.copy(drawings = ui.timeline.drawings.map { if (it.id == id) change(it) else it })))
    }

    fun removeDrawing() {
        val ui = _ui.value
        val id = ui.selectedDrawingId ?: return
        _ui.update { it.copy(selectedDrawingId = null) }
        commit(ui.timeline.copy(drawings = ui.timeline.drawings.filterNot { it.id == id }))
    }

    // ---------- history ----------

    fun undo() {
        history.undo()?.let { restored(it) }
    }

    fun redo() {
        history.redo()?.let { restored(it) }
    }

    private fun restored(t: Timeline) {
        _ui.update { it.copy(silenceReview = null, rangeStartMs = null, rangeEndMs = null) }
        val ui = _ui.value
        _ui.update {
            it.copy(
                timeline = t,
                canUndo = history.canUndo,
                canRedo = history.canRedo,
                selectedClip = ui.selectedClip.coerceIn(0, (t.clips.size - 1).coerceAtLeast(0)),
                selectedTextId = ui.selectedTextId?.takeIf { id -> t.texts.any { x -> x.id == id } },
                selectedAudioId = ui.selectedAudioId?.takeIf { id -> t.audios.any { x -> x.id == id } },
            )
        }
        syncPlayer(t, ui.positionMs.coerceAtMost(t.totalMs))
        persist(t)
    }

    /**
     * Records [t] for undo, saves it, and reloads the player when the clips changed.
     * [keepTimeMs] is where the playhead goes afterwards.
     */
    private fun commit(t: Timeline, keepTimeMs: Long = _ui.value.positionMs, select: Int? = null) {
        val changed = history.push(t)
        _ui.update {
            it.copy(
                timeline = t,
                canUndo = history.canUndo,
                canRedo = history.canRedo,
                selectedClip = (select ?: it.selectedClip).coerceIn(0, (t.clips.size - 1).coerceAtLeast(0)),
            )
        }
        syncPlayer(t, keepTimeMs.coerceIn(0L, t.totalMs))
        if (changed) persist(t)
    }

    /** Autosave: every committed edit is written immediately, outliving this screen. */
    private fun persist(t: Timeline) {
        app.appScope.launch { repository.saveTimeline(projectId, t) }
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
        it.copy(
            exportSettings = it.exportSettings.copy(
                bitrateMbps = clean.coerceIn(ExportMath.MIN_BITRATE_MBPS, ExportMath.MAX_BITRATE_MBPS)
            )
        )
    }

    fun startExport() {
        val state = _ui.value
        if (state.timeline.isEmpty) return
        player.pause()
        audioPreview.pauseAll()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        exporter.start(
            VideoExporter.Request(
                timeline = state.timeline,
                resolution = state.exportSettings.resolution,
                codec = state.exportSettings.codec,
                bitrateBps = ExportMath.mbpsToBps(state.exportSettings.bitrateMbps),
                fileName = "HusseinNagdi_$stamp.mp4",
            )
        )
    }

    fun cancelExport() = exporter.cancel()

    fun closeExportResult() = exporter.reset()

    override fun onCleared() {
        recorder?.let { r -> runCatching { r.stop() }; r.release() }
        recorder = null
        audioPreview.release()
        lowerPreview.release()
        exporter.release()
        ticker?.cancel()
        player.release()
        super.onCleared()
    }

    companion object {
        private const val MIN_LOWER_MS = 300L
        /** One wave value per this many ms of source sound. */
        const val WAVE_WINDOW_MS = 20
        /** Listening to a cut starts this long before it. */
        private const val CUT_PREROLL_MS = 2_000L
        /** How long a new drawing stays on screen (it can be changed after). */
        const val DRAWING_MS = 3_000L

        fun factory(projectId: Long): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as ReelsApp
                EditorViewModel(app, projectId)
            }
        }
    }
}
