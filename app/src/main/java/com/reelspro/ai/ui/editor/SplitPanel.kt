package com.reelspro.ai.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.reelspro.ai.R
import com.reelspro.ai.ui.theme.RpColors
import com.reelspro.core.DrawKind
import com.reelspro.core.Drawing
import com.reelspro.core.SplitLayout
import com.reelspro.core.SplitMath
import java.util.Locale
import kotlin.math.roundToInt

private fun clock(ms: Long): String {
    val s = (ms / 1000).toInt()
    return String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}

private fun secs(ms: Long): String = String.format(Locale.US, "%.1f", ms / 1000f)

/** Split screen for tactics: you talking on top, match clips below, plus arrows and circles. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SplitPanel(vm: EditorViewModel, ui: EditorUiState, onPickLower: () -> Unit) {
    val t = ui.timeline
    val sp = t.split
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Label(stringResource(R.string.split_title))
                Hint(stringResource(R.string.split_hint))
            }
            Switch(checked = sp.enabled, onCheckedChange = vm::setSplit)
        }
        if (sp.enabled) {
            Button(onClick = onPickLower, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Spacer(Modifier.size(6.dp))
                Text(stringResource(R.string.split_add_match))
            }
            Hint(stringResource(R.string.split_add_hint))

            if (t.lower.isNotEmpty()) {
                Label(stringResource(R.string.split_match_clips))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SplitMath.segments(t.lower, t.totalMs).filterNot { it.isGap }.forEach { seg ->
                        val l = t.lower[seg.index]
                        FilterChip(
                            selected = l.clip.id == ui.selectedLowerId,
                            onClick = {
                                vm.selectLower(l.clip.id)
                                vm.seekTo(seg.startMs)
                            },
                            label = { Text(clock(seg.startMs) + " – " + clock(seg.endMs)) },
                        )
                    }
                }
            }
            ui.selectedLower?.let { l ->
                val c = l.clip
                Label(stringResource(R.string.split_selected_clip, clock(l.atMs), secs(c.outputMs)))
                Hint(stringResource(R.string.split_trim_hint))
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    RangeSlider(
                        value = c.trimStartMs.toFloat()..c.trimEndMs.toFloat(),
                        onValueChange = { r -> vm.trimLower(r.start.toLong(), r.endInclusive.toLong()) },
                        onValueChangeFinished = vm::commitCurrent,
                        valueRange = 0f..c.durationMs.toFloat().coerceAtLeast(1f),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = vm::moveLowerToPlayhead) { Text(stringResource(R.string.split_move_here)) }
                    OutlinedButton(onClick = vm::removeLower) {
                        Icon(Icons.Filled.Delete, contentDescription = null)
                        Spacer(Modifier.size(4.dp))
                        Text(stringResource(R.string.split_remove))
                    }
                }
            }

            Label(stringResource(R.string.split_divider))
            LtrSlider(
                value = sp.divider,
                onChange = { v -> vm.updateSplit { it.copy(divider = v) } },
                onDone = vm::commitCurrent,
                range = SplitLayout.MIN_DIVIDER..SplitLayout.MAX_DIVIDER,
            )
            Label(stringResource(R.string.split_top))
            Hint(stringResource(R.string.split_position))
            LtrSlider(value = sp.topPan, onChange = { v -> vm.updateSplit { it.copy(topPan = v) } }, onDone = vm::commitCurrent)
            Hint(stringResource(R.string.split_zoom, sp.topZoom))
            LtrSlider(
                value = sp.topZoom,
                onChange = { v -> vm.updateSplit { it.copy(topZoom = v) } },
                onDone = vm::commitCurrent,
                range = 1f..SplitLayout.MAX_ZOOM,
            )
            Label(stringResource(R.string.split_bottom))
            Hint(stringResource(R.string.split_position))
            LtrSlider(value = sp.bottomPan, onChange = { v -> vm.updateSplit { it.copy(bottomPan = v) } }, onDone = vm::commitCurrent)
            Hint(stringResource(R.string.split_zoom, sp.bottomZoom))
            LtrSlider(
                value = sp.bottomZoom,
                onChange = { v -> vm.updateSplit { it.copy(bottomZoom = v) } },
                onDone = vm::commitCurrent,
                range = 1f..SplitLayout.MAX_ZOOM,
            )
            Label(stringResource(R.string.split_match_sound, (sp.lowerVolume * 100).roundToInt()))
            Hint(stringResource(R.string.split_match_sound_hint))
            LtrSlider(value = sp.lowerVolume, onChange = { v -> vm.updateSplit { it.copy(lowerVolume = v) } }, onDone = vm::commitCurrent)
        }

        DrawingSection(vm, ui)
    }
}

@Composable
private fun DrawingSection(vm: EditorViewModel, ui: EditorUiState) {
    Label(stringResource(R.string.draw_title))
    Hint(stringResource(if (ui.timeline.split.enabled) R.string.draw_hint_split else R.string.draw_hint_full))
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DrawKind.entries.forEach { k ->
            FilterChip(
                selected = ui.drawKind == k,
                onClick = {
                    vm.pause()
                    vm.setDrawKind(if (ui.drawKind == k) null else k)
                },
                label = { Text(stringResource(drawLabel(k))) },
            )
        }
        if (ui.drawKind != null) {
            FilterChip(selected = false, onClick = { vm.setDrawKind(null) }, label = { Text(stringResource(R.string.draw_done)) })
        }
    }
    if (ui.timeline.drawings.isNotEmpty()) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ui.timeline.drawings.sortedBy { it.startMs }.forEach { d ->
                FilterChip(
                    selected = d.id == ui.selectedDrawingId,
                    onClick = {
                        vm.selectDrawing(d.id)
                        vm.seekTo(d.startMs)
                    },
                    label = { Text(stringResource(drawLabel(d.kind)) + " " + clock(d.startMs)) },
                )
            }
        }
    }
    ui.selectedDrawing?.let { d ->
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Drawing.COLORS.forEach { color ->
                Box(
                    Modifier
                        .size(30.dp)
                        .background(Color(color), CircleShape)
                        .border(if (d.color == color) 3.dp else 1.dp, if (d.color == color) RpColors.Electric else Color.Gray, CircleShape)
                        .clickable { vm.updateDrawing { it.copy(color = color) } }
                )
            }
        }
        Hint(stringResource(R.string.draw_length, secs(d.endMs - d.startMs)))
        LtrSlider(
            value = ((d.endMs - d.startMs) / 1000f).coerceIn(1f, 10f),
            onChange = { v ->
                val len = (v * 2).roundToInt() * 500L
                if (len != d.endMs - d.startMs) vm.updateDrawing { it.copy(endMs = it.startMs + len) }
            },
            onDone = {},
            range = 1f..10f,
        )
        OutlinedButton(onClick = vm::removeDrawing) {
            Icon(Icons.Filled.Delete, contentDescription = null)
            Spacer(Modifier.size(4.dp))
            Text(stringResource(R.string.draw_remove))
        }
    }
}

private fun drawLabel(k: DrawKind): Int = when (k) {
    DrawKind.ARROW -> R.string.draw_arrow
    DrawKind.CIRCLE -> R.string.draw_circle
    DrawKind.LINE -> R.string.draw_line
}
