package com.reelspro.ai.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.BrandingWatermark
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.automirrored.filled.FirstPage
import androidx.compose.material.icons.automirrored.filled.LastPage
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Splitscreen
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.reelspro.ai.R

private data class Item(val icon: ImageVector, val label: Int, val tag: String, val enabled: Boolean = true, val on: Boolean = false, val onClick: () -> Unit)

/**
 * The CapCut-style toolbar at the bottom of the editor. With nothing picked it shows every tool;
 * once a clip, text, sound or match clip is picked on the timeline it shows what can be done to it.
 */
@Composable
fun EditorToolbar(
    vm: EditorViewModel,
    ui: EditorUiState,
    focus: Focus,
    tool: EditorTool?,
    onFocus: (Focus) -> Unit,
    onTool: (EditorTool?) -> Unit,
    onPickMusic: () -> Unit,
    onCaptions: () -> Unit,
) {
    val open: (EditorTool) -> Unit = { onTool(if (tool == it) null else it) }
    val back = Item(Icons.AutoMirrored.Filled.ArrowBack, R.string.bar_back, "barBack") { onFocus(Focus.NONE) }
    val items: List<Item> = when (focus) {
        Focus.NONE -> listOf(
            Item(Icons.Filled.ContentCut, R.string.bar_edit, "barEdit") {
                ui.timeline.locate(ui.positionMs)?.let { vm.selectClip(it.index) }
                onFocus(Focus.CLIP)
            },
            Item(Icons.Filled.GraphicEq, R.string.tool_cut, "barCut", on = tool == EditorTool.CUT) { open(EditorTool.CUT) },
            Item(Icons.Filled.ViewAgenda, R.string.tool_split, "barSplitScreen", on = tool == EditorTool.SPLIT) { open(EditorTool.SPLIT) },
            Item(Icons.Filled.TextFields, R.string.tool_text, "barText", on = tool == EditorTool.TEXT) { open(EditorTool.TEXT) },
            Item(Icons.Filled.ClosedCaption, R.string.bar_captions, "barCaptions", onClick = onCaptions),
            Item(Icons.Filled.LibraryMusic, R.string.bar_music, "barMusic", onClick = onPickMusic),
            Item(Icons.Filled.Mic, R.string.bar_voice, "barVoice", on = tool == EditorTool.AUDIO) { open(EditorTool.AUDIO) },
            Item(Icons.Filled.VolumeOff, R.string.bar_silence, "barSilence") {
                ui.timeline.locate(ui.positionMs)?.let { vm.selectClip(it.index) }
                onFocus(Focus.CLIP)
                onTool(EditorTool.CLIP)
            },
            Item(Icons.Filled.Palette, R.string.tool_color, "barColor", on = tool == EditorTool.COLOR) { open(EditorTool.COLOR) },
            Item(Icons.Filled.AspectRatio, R.string.tool_canvas, "barCanvas", on = tool == EditorTool.CANVAS) { open(EditorTool.CANVAS) },
            Item(Icons.AutoMirrored.Filled.BrandingWatermark, R.string.tool_logo, "barLogo", on = tool == EditorTool.LOGO) { open(EditorTool.LOGO) },
            Item(Icons.Filled.Insights, R.string.tool_assist, "barAssist", on = tool == EditorTool.ASSIST) { open(EditorTool.ASSIST) },
        )
        Focus.CLIP -> listOf(
            back,
            Item(Icons.Filled.Splitscreen, R.string.clip_split, "barClipSplit", onClick = vm::splitAtPlayhead),
            Item(Icons.Filled.GraphicEq, R.string.tool_cut, "barClipCut", on = tool == EditorTool.CUT) { open(EditorTool.CUT) },
            Item(Icons.Filled.Speed, R.string.bar_trim_speed, "barClipEdit", on = tool == EditorTool.CLIP) { open(EditorTool.CLIP) },
            Item(Icons.Filled.VolumeOff, R.string.bar_silence, "barClipSilence") { onTool(EditorTool.CLIP) },
            Item(Icons.Filled.Palette, R.string.tool_color, "barClipColor", on = tool == EditorTool.COLOR) { open(EditorTool.COLOR) },
            Item(Icons.Filled.ContentCopy, R.string.action_duplicate, "barClipDuplicate", onClick = vm::duplicateClip),
            Item(Icons.AutoMirrored.Filled.RotateRight, R.string.clip_rotate, "barClipRotate", onClick = vm::rotateClip),
            Item(Icons.Filled.Delete, R.string.action_delete, "barClipDelete", enabled = ui.timeline.clips.size > 1) {
                vm.deleteClip(); onFocus(Focus.NONE)
            },
        )
        Focus.TEXT -> listOf(
            back,
            Item(Icons.Filled.Edit, R.string.bar_edit, "barTextEdit", on = tool == EditorTool.TEXT) { open(EditorTool.TEXT) },
            Item(Icons.AutoMirrored.Filled.FirstPage, R.string.bar_start_here, "barTextStart", onClick = vm::setTextStartAtPlayhead),
            Item(Icons.AutoMirrored.Filled.LastPage, R.string.bar_end_here, "barTextEnd", onClick = vm::setTextEndAtPlayhead),
            Item(Icons.Filled.Delete, R.string.action_delete, "barTextDelete") { vm.deleteText(); onFocus(Focus.NONE) },
        )
        Focus.AUDIO -> listOf(
            back,
            Item(Icons.Filled.Edit, R.string.bar_edit, "barAudioEdit", on = tool == EditorTool.AUDIO) { open(EditorTool.AUDIO) },
            Item(Icons.AutoMirrored.Filled.FirstPage, R.string.bar_start_here, "barAudioStart", onClick = vm::setAudioStartAtPlayhead),
            Item(Icons.Filled.Delete, R.string.action_delete, "barAudioDelete") { vm.deleteAudio(); onFocus(Focus.NONE) },
        )
        Focus.LOWER -> listOf(
            back,
            Item(Icons.Filled.Edit, R.string.bar_edit, "barLowerEdit", on = tool == EditorTool.SPLIT) { open(EditorTool.SPLIT) },
            Item(Icons.AutoMirrored.Filled.FirstPage, R.string.bar_move_here, "barLowerMove", onClick = vm::moveLowerToPlayhead),
            Item(Icons.Filled.Delete, R.string.action_delete, "barLowerDelete") { vm.removeLower(); onFocus(Focus.NONE) },
        )
        Focus.DRAWING -> listOf(
            back,
            Item(Icons.Filled.Edit, R.string.bar_edit, "barDrawingEdit", on = tool == EditorTool.SPLIT) { open(EditorTool.SPLIT) },
            Item(Icons.Filled.Delete, R.string.action_delete, "barDrawingDelete") { vm.removeDrawing(); onFocus(Focus.NONE) },
        )
    }
    Row(
        Modifier
            .fillMaxWidth()
            .background(Color(0xFF15161C))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 4.dp, vertical = 4.dp)
            .testTag("editorToolbar"),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        items.forEach { BarItem(it.icon, stringResource(it.label), it.tag, it.enabled, it.on, it.onClick) }
    }
}
