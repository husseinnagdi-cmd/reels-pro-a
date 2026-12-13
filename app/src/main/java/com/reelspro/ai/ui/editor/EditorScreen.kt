package com.reelspro.ai.ui.editor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.automirrored.filled.BrandingWatermark
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.reelspro.ai.R
import com.reelspro.ai.ui.common.openVideo
import com.reelspro.ai.ui.common.shareVideo
import com.reelspro.ai.ui.theme.RpColors
import com.reelspro.core.Formatting

enum class EditorTool { CLIP, CUT, SPLIT, TEXT, AUDIO, LOGO, COLOR, CANVAS, ASSIST }

/** Home-screen shortcuts that open the editor on one tool. */
const val START_SILENCE = "silence"
const val START_MUSIC = "music"
const val START_TEXT = "text"
const val START_EFFECTS = "effects"
const val START_COLOR = "color"
const val START_CAPTIONS = "captions"
const val START_SPLIT = "split"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(projectId: Long, start: String? = null, onBack: () -> Unit) {
    val vm: EditorViewModel = viewModel(key = "editor-$projectId", factory = EditorViewModel.factory(projectId))
    val ui by vm.ui.collectAsStateWithLifecycle()
    val exportState by vm.exporter.state.collectAsStateWithLifecycle()
    var showExport by rememberSaveable { mutableStateOf(false) }
    var tool by rememberSaveable { mutableStateOf<EditorTool?>(null) }
    var focus by rememberSaveable { mutableStateOf(Focus.NONE) }
    val context = LocalContext.current
    // Opened from a home-screen tool: go straight to that tool once the project has loaded.
    var startDone by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(ui.loading, ui.loadFailed) {
        if (!startDone && !ui.loading && !ui.loadFailed) {
            startDone = true
            when (start) {
                START_SILENCE -> { focus = Focus.CLIP; tool = EditorTool.CLIP; vm.findSilence(allClips = true) }
                START_MUSIC -> tool = EditorTool.AUDIO
                START_TEXT -> tool = EditorTool.TEXT
                START_EFFECTS -> { focus = Focus.CLIP; tool = EditorTool.CLIP }
                START_COLOR -> tool = EditorTool.COLOR
                START_CAPTIONS -> tool = EditorTool.TEXT
                START_SPLIT -> { tool = EditorTool.SPLIT; vm.setSplit(true) }
            }
        }
    }
    val snackbar = remember { SnackbarHostState() }

    // System photo picker: no storage permission, only the chosen files are shared with the app.
    val clipPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        vm.addClips(uris)
    }
    val lowerPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        vm.addLowerClips(uris)
    }
    val logoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.setLogoImage(uri)
    }

    // Music comes from any audio file the user picks (Files, Downloads, Drive...).
    val musicPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.addMusic(uri)
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.startRecording() else vm.showMessage(EditorMessage.MIC_DENIED)
    }
    val captionsPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.makeCaptions() else vm.showMessage(EditorMessage.CAPTIONS_MIC)
    }
    // The phone's speech recognition only works for apps allowed to use the microphone.
    val onCaptions: () -> Unit = {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) vm.makeCaptions()
        else captionsPermission.launch(Manifest.permission.RECORD_AUDIO)
    }
    val onRecord: () -> Unit = {
        when {
            ui.recording -> vm.stopRecording()
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED ->
                vm.startRecording()
            else -> micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (ui.recording) vm.stopRecording()
        vm.pause()
    }

    val messageText = ui.message?.let {
        when (it) {
            EditorMessage.SILENCE_REMOVED -> stringResource(R.string.msg_silence_removed, Formatting.time(ui.messageArg))
            EditorMessage.RANGE_DELETED -> stringResource(R.string.msg_range_deleted, Formatting.time(ui.messageArg))
            EditorMessage.CAPTIONS_DONE -> stringResource(R.string.msg_captions_done, ui.messageArg.toInt())
            else -> stringResource(
                when (it) {
                    EditorMessage.SPLIT_TOO_CLOSE -> R.string.msg_split_too_close
                    EditorMessage.LAST_CLIP -> R.string.msg_last_clip
                    EditorMessage.IMPORT_FAILED -> R.string.error_import
                    EditorMessage.LOGO_FAILED -> R.string.msg_logo_failed
                    EditorMessage.MUSIC_FAILED -> R.string.msg_music_failed
                    EditorMessage.MIC_FAILED -> R.string.msg_mic_failed
                    EditorMessage.MIC_DENIED -> R.string.msg_mic_denied
                    EditorMessage.RECORD_TOO_SHORT -> R.string.msg_record_short
                    EditorMessage.NO_SILENCE -> R.string.msg_no_silence
                    EditorMessage.NO_SOUND -> R.string.msg_no_sound
                    EditorMessage.RANGE_TOO_SHORT -> R.string.msg_range_short
                    EditorMessage.RANGE_ALL -> R.string.msg_range_all
                    EditorMessage.CAPTIONS_NONE -> R.string.msg_captions_none
                    EditorMessage.CAPTIONS_OLD_ANDROID -> R.string.msg_captions_old
                    EditorMessage.CAPTIONS_UNAVAILABLE -> R.string.msg_captions_unavailable
                    EditorMessage.CAPTIONS_MODEL -> R.string.msg_captions_model
                    EditorMessage.CAPTIONS_FAILED -> R.string.msg_captions_failed
                    EditorMessage.CAPTIONS_BUSY -> R.string.msg_captions_busy
                    EditorMessage.CAPTIONS_MIC -> R.string.msg_captions_mic
                    EditorMessage.FOLLOW_DONE -> R.string.msg_follow_done
                    EditorMessage.FOLLOW_NONE -> R.string.msg_follow_none
                    EditorMessage.SILENCE_REMOVED, EditorMessage.RANGE_DELETED, EditorMessage.CAPTIONS_DONE -> R.string.msg_no_silence // handled above
                }
            )
        }
    }
    LaunchedEffect(messageText) {
        if (messageText != null) {
            snackbar.showSnackbar(messageText)
            vm.clearMessage()
        }
    }

    Scaffold(
        containerColor = Color.Black,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Black),
                title = { Text(ui.projectName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    val ready = !ui.loading && !ui.loadFailed
                    IconButton(onClick = vm::undo, enabled = ready && ui.canUndo) {
                        Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = stringResource(R.string.action_undo))
                    }
                    IconButton(onClick = vm::redo, enabled = ready && ui.canRedo) {
                        Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = stringResource(R.string.action_redo))
                    }
                    IconButton(onClick = vm::toggleTools, enabled = ready) {
                        Icon(
                            if (ui.toolsVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = stringResource(
                                if (ui.toolsVisible) R.string.action_hide_tools else R.string.action_show_tools
                            ),
                        )
                    }
                    Button(
                        onClick = { vm.pause(); showExport = true },
                        enabled = ready,
                        modifier = Modifier.padding(end = 8.dp),
                    ) { Text(stringResource(R.string.action_export)) }
                },
            )
        },
    ) { padding ->
        Box(
            Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            when {
                ui.loading -> Column(
                    Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.loading))
                }

                ui.loadFailed -> Column(
                    Modifier
                        .align(Alignment.Center)
                        .padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(stringResource(R.string.editor_load_error), textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                    OutlinedButton(onClick = onBack) { Text(stringResource(R.string.action_back)) }
                }

                else -> EditorContent(
                    vm = vm,
                    ui = ui,
                    tool = tool,
                    onTool = { tool = it },
                    focus = focus,
                    onFocus = { f ->
                        focus = f
                        // Picking something else on the timeline closes the open tool, like CapCut.
                        if (tool != EditorTool.CUT) tool = null
                    },
                    onAddClip = {
                        vm.pause()
                        clipPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                    },
                    onPickLogo = {
                        logoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    onPickMusic = {
                        vm.pause()
                        musicPicker.launch(arrayOf("audio/*"))
                    },
                    onRecord = onRecord,
                    onCaptions = onCaptions,
                    onPickLower = {
                        vm.pause()
                        lowerPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                    },
                )
            }
            if (ui.busy || ui.silenceBusy || ui.captionsBusy || ui.followBusy) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.6f))
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator()
                        if (ui.silenceBusy) Text(stringResource(R.string.silence_working))
                        if (ui.captionsBusy) Text(stringResource(R.string.captions_working, (ui.captionsProgress * 100).toInt()))
                        if (ui.followBusy) Text(stringResource(R.string.follow_working, (ui.followProgress * 100).toInt()))
                    }
                }
            }
        }
    }

    if (ui.captionsAskOnline) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = vm::dismissOnlineSpeech,
            title = { Text(stringResource(R.string.captions_online_title)) },
            text = { Text(stringResource(R.string.captions_online_text)) },
            confirmButton = { androidx.compose.material3.TextButton(onClick = vm::allowOnlineSpeech) { Text(stringResource(R.string.captions_online_yes)) } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = vm::dismissOnlineSpeech) { Text(stringResource(R.string.action_cancel)) } },
        )
    }

    if (showExport) {
        ExportDialog(
            ui = ui,
            state = exportState,
            onResolution = vm::setExportResolution,
            onCodec = vm::setExportCodec,
            onBitrate = vm::setExportBitrate,
            onStart = vm::startExport,
            onCancelExport = vm::cancelExport,
            onDismiss = {
                vm.closeExportResult()
                showExport = false
            },
            onShare = { shareVideo(context, it) },
            onOpen = { openVideo(context, it) },
        )
    }
}

@Composable
private fun EditorContent(
    vm: EditorViewModel,
    ui: EditorUiState,
    tool: EditorTool?,
    onTool: (EditorTool?) -> Unit,
    focus: Focus,
    onFocus: (Focus) -> Unit,
    onAddClip: () -> Unit,
    onPickLogo: () -> Unit,
    onPickMusic: () -> Unit,
    onRecord: () -> Unit,
    onCaptions: () -> Unit,
    onPickLower: () -> Unit,
) {
    val previewImage by vm.previewImage.collectAsStateWithLifecycle()
    val preview: @Composable (Modifier) -> Unit = { m ->
        VideoPreview(
            player = vm.player,
            timeline = ui.timeline,
            source = ui.previewSource,
            clip = ui.previewClip,
            image = previewImage,
            positionMs = ui.positionMs,
            selectedTextId = ui.selectedTextId,
            showOverlays = ui.scrubSourceMs == null,
            onSelectText = { id ->
                vm.selectText(id)
                if (id != null) { onFocus(Focus.TEXT); onTool(EditorTool.TEXT) }
            },
            onMoveText = vm::moveTextLive,
            onMoveTextEnd = vm::commitTextMove,
            modifier = m,
            lowerPlayer = vm.lowerPlayer,
            lowerClip = ui.lowerClip,
            drawKind = ui.drawKind,
            selectedDrawingId = ui.selectedDrawingId,
            onDraw = vm::addDrawing,
        )
    }
    val wave by vm.wave.collectAsStateWithLifecycle()
    val review = ui.silenceReview != null
    val cutting = tool == EditorTool.CUT && !review
    val panelOpen = tool != null || review
    // One timeline with a lane for every kind of thing, under a single playhead (like Premiere).
    // The precise cut swaps it for the zoomed sound wave.
    val timelineArea: @Composable () -> Unit = {
        if (cutting) {
            CutScrubber(vm, ui, wave, Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
        } else {
            TrackTimeline(
                vm = vm, ui = ui, wave = wave, focus = focus, onFocus = onFocus,
                onOpen = { onTool(it) }, onAddClip = onAddClip, onPickMusic = onPickMusic,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }
    }
    val toolbar: @Composable () -> Unit = {
        EditorToolbar(vm, ui, focus, tool, onFocus, onTool, onPickMusic, onCaptions)
    }
    val panel: @Composable (Modifier) -> Unit = { m ->
        Column(m.background(Color(0xFF101116)).testTag("toolPanel")) {
            PanelHeader(
                title = stringResource(if (review) R.string.tool_clip else toolTitle(tool ?: EditorTool.CLIP)),
                onDone = { if (review) vm.closeSilenceReview() else onTool(null) },
            )
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                ToolsPanel(vm, ui, tool ?: EditorTool.CLIP, onTool, onPickLogo, onPickMusic, onRecord, onCaptions, onPickLower)
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val landscape = maxWidth > maxHeight
        if (landscape) {
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    preview(Modifier.weight(1f).fillMaxWidth().padding(8.dp))
                    PlaybackRow(ui, vm::togglePlay)
                    if (ui.toolsVisible) {
                        timelineArea()
                        toolbar()
                    }
                }
                if (ui.toolsVisible && panelOpen) panel(Modifier.width(380.dp).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                preview(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp))
                PlaybackRow(ui, vm::togglePlay)
                if (ui.toolsVisible) {
                    // The open tool takes the timeline's place; the cut keeps its own wave above it.
                    if (cutting || !panelOpen) timelineArea()
                    if (panelOpen) panel(Modifier.fillMaxWidth().heightIn(max = if (cutting) 230.dp else 290.dp))
                    toolbar()
                }
            }
        }
    }
}

private fun toolTitle(tool: EditorTool): Int = when (tool) {
    EditorTool.CLIP -> R.string.tool_clip
    EditorTool.CUT -> R.string.tool_cut
    EditorTool.SPLIT -> R.string.tool_split
    EditorTool.TEXT -> R.string.tool_text
    EditorTool.AUDIO -> R.string.tool_audio
    EditorTool.LOGO -> R.string.tool_logo
    EditorTool.COLOR -> R.string.tool_color
    EditorTool.CANVAS -> R.string.tool_canvas
    EditorTool.ASSIST -> R.string.tool_assist
}

@Composable
private fun PanelHeader(title: String, onDone: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        androidx.compose.material3.TextButton(onClick = onDone, modifier = Modifier.testTag("panelDone")) {
            Text(stringResource(R.string.panel_done))
        }
    }
}

@Composable
private fun PlaybackRow(ui: EditorUiState, onToggle: () -> Unit) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                Formatting.time(ui.positionMs),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
            )
            FilledIconButton(
                onClick = onToggle,
                modifier = Modifier.size(48.dp),
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = RpColors.Purple),
            ) {
                Icon(
                    if (ui.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = stringResource(if (ui.isPlaying) R.string.action_pause else R.string.action_play),
                    modifier = Modifier.size(28.dp),
                )
            }
            Text(
                Formatting.time(ui.durationMs),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ToolsPanel(
    vm: EditorViewModel,
    ui: EditorUiState,
    tool: EditorTool,
    onTool: (EditorTool?) -> Unit,
    onPickLogo: () -> Unit,
    onPickMusic: () -> Unit,
    onRecord: () -> Unit,
    onCaptions: () -> Unit,
    onPickLower: () -> Unit,
) {
    if (ui.silenceReview != null) {
        SilenceReviewPanel(vm, ui)
        return
    }
    when (tool) {
        EditorTool.CLIP -> ClipPanel(vm, ui, onOpenCut = { onTool(EditorTool.CUT) })
        EditorTool.CUT -> CutPanel(vm, ui)
        EditorTool.SPLIT -> SplitPanel(vm, ui, onPickLower)
        EditorTool.TEXT -> TextPanel(vm, ui, onCaptions)
        EditorTool.AUDIO -> AudioPanel(vm, ui, onPickMusic, onRecord)
        EditorTool.LOGO -> LogoPanel(vm, ui, onPickLogo)
        EditorTool.COLOR -> ColorPanel(vm, ui)
        EditorTool.CANVAS -> CanvasPanel(vm, ui)
        EditorTool.ASSIST -> AssistPanel(vm, ui)
    }
}
