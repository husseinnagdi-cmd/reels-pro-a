package com.reelspro.ai.ui.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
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
import com.reelspro.ai.ui.common.aspectHint
import com.reelspro.ai.ui.common.aspectLabel
import com.reelspro.ai.ui.common.openVideo
import com.reelspro.ai.ui.common.shareVideo
import com.reelspro.ai.ui.theme.RpColors
import com.reelspro.core.AspectPreset
import com.reelspro.core.Formatting
import com.reelspro.core.FrameMath
import com.reelspro.core.FrameMode

private enum class EditorTool { TRIM, CANVAS }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(projectId: Long, onBack: () -> Unit) {
    val vm: EditorViewModel = viewModel(key = "editor-$projectId", factory = EditorViewModel.factory(projectId))
    val ui by vm.ui.collectAsStateWithLifecycle()
    val exportState by vm.exporter.state.collectAsStateWithLifecycle()
    var showExport by rememberSaveable { mutableStateOf(false) }
    var tool by rememberSaveable { mutableStateOf(EditorTool.TRIM) }
    val context = LocalContext.current

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.pause() }

    Scaffold(
        containerColor = Color.Black,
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

                else -> EditorContent(vm = vm, ui = ui, tool = tool, onTool = { tool = it })
            }
        }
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
    tool: EditorTool,
    onTool: (EditorTool) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val landscape = maxWidth > maxHeight
        if (landscape) {
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    VideoPreview(vm.player, ui.sourceSize, ui.edit, Modifier.weight(1f).fillMaxWidth().padding(8.dp))
                    PlaybackRow(ui, vm::togglePlay)
                }
                if (ui.toolsVisible) {
                    Column(
                        Modifier
                            .width(380.dp)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp)
                    ) {
                        ToolsPanel(vm, ui, tool, onTool)
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                VideoPreview(vm.player, ui.sourceSize, ui.edit, Modifier.weight(1f).fillMaxWidth().padding(8.dp))
                PlaybackRow(ui, vm::togglePlay)
                if (ui.toolsVisible) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        ToolsPanel(vm, ui, tool, onTool)
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaybackRow(ui: EditorUiState, onToggle: () -> Unit) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                Formatting.time(ui.positionMs),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
            )
            FilledIconButton(
                onClick = onToggle,
                modifier = Modifier.size(52.dp),
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = RpColors.Purple),
            ) {
                Icon(
                    if (ui.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = stringResource(if (ui.isPlaying) R.string.action_pause else R.string.action_play),
                    modifier = Modifier.size(30.dp),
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
private fun ToolsPanel(vm: EditorViewModel, ui: EditorUiState, tool: EditorTool, onTool: (EditorTool) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 10.dp)) {
        ToolTab(Icons.Filled.ContentCut, stringResource(R.string.tool_trim), tool == EditorTool.TRIM) { onTool(EditorTool.TRIM) }
        ToolTab(Icons.Filled.AspectRatio, stringResource(R.string.tool_canvas), tool == EditorTool.CANVAS) { onTool(EditorTool.CANVAS) }
    }
    when (tool) {
        EditorTool.TRIM -> TrimPanel(vm, ui)
        EditorTool.CANVAS -> CanvasPanel(vm, ui)
    }
}

@Composable
private fun ToolTab(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier
            .clip(shape)
            .background(if (selected) RpColors.Purple.copy(alpha = 0.22f) else RpColors.SurfaceHigh)
            .border(BorderStroke(1.dp, if (selected) RpColors.Purple else RpColors.Outline), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, contentDescription = null, tint = if (selected) RpColors.Electric else RpColors.TextSecondary, modifier = Modifier.size(18.dp))
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun TrimPanel(vm: EditorViewModel, ui: EditorUiState) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TrimBar(
            durationMs = ui.durationMs,
            startMs = ui.edit.trimStartMs,
            endMs = ui.edit.trimEndMs,
            positionMs = ui.positionMs,
            thumbnails = ui.thumbnails,
            onTrimChange = vm::updateTrim,
            onTrimCommit = vm::commitEdit,
            onSeek = vm::seekTo,
        )
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(Formatting.time(ui.edit.trimStartMs), style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                Text(
                    Formatting.time(ui.edit.trimEndMs),
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Text(
            stringResource(R.string.trim_selected, Formatting.time(ui.edit.trimDurationMs)),
            style = MaterialTheme.typography.titleSmall,
            color = RpColors.Electric,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = vm::setTrimStartAtPlayhead) { Text(stringResource(R.string.trim_set_start)) }
            OutlinedButton(onClick = vm::setTrimEndAtPlayhead) { Text(stringResource(R.string.trim_set_end)) }
        }
        Text(
            stringResource(R.string.trim_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CanvasPanel(vm: EditorViewModel, ui: EditorUiState) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.canvas_ratio), style = MaterialTheme.typography.labelLarge)
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AspectPreset.entries.forEach { preset ->
                RatioCard(
                    preset = preset,
                    ratio = preset.ratioFor(ui.sourceSize),
                    selected = ui.edit.aspect == preset,
                    onClick = { vm.setAspect(preset) },
                )
            }
        }

        Text(stringResource(R.string.canvas_mode), style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = ui.edit.mode == FrameMode.CROP,
                onClick = { vm.setMode(FrameMode.CROP) },
                label = { Text(stringResource(R.string.canvas_fill)) },
            )
            FilterChip(
                selected = ui.edit.mode == FrameMode.FIT,
                onClick = { vm.setMode(FrameMode.FIT) },
                label = { Text(stringResource(R.string.canvas_fit)) },
            )
        }

        val ratio = ui.edit.aspect.ratioFor(ui.sourceSize)
        if (FrameMath.hasPanRoom(ui.sourceSize, ratio, ui.edit.mode)) {
            Text(stringResource(R.string.canvas_position), style = MaterialTheme.typography.labelLarge)
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Slider(
                    value = ui.edit.pan,
                    onValueChange = vm::updatePan,
                    onValueChangeFinished = vm::commitEdit,
                )
            }
        }
    }
}

@Composable
private fun RatioCard(preset: AspectPreset, ratio: Float, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .widthIn(min = 92.dp)
            .clip(shape)
            .background(if (selected) RpColors.Purple.copy(alpha = 0.22f) else RpColors.SurfaceHigh)
            .border(BorderStroke(if (selected) 2.dp else 1.dp, if (selected) RpColors.Purple else RpColors.Outline), shape)
            .clickable(onClick = onClick)
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .then(if (ratio >= 1f) Modifier.fillMaxWidth() else Modifier.fillMaxHeight())
                    .aspectRatio(ratio)
                    .border(2.dp, if (selected) RpColors.Electric else RpColors.TextSecondary, RoundedCornerShape(3.dp))
            )
        }
        Text(aspectLabel(preset), style = MaterialTheme.typography.labelLarge)
        Text(
            aspectHint(preset),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}
