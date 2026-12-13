package com.reelspro.ai.ui.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Splitscreen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import com.reelspro.core.SilenceLevel
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.reelspro.ai.R
import com.reelspro.ai.ui.common.aspectHint
import com.reelspro.ai.ui.common.aspectLabel
import com.reelspro.ai.ui.theme.RpColors
import com.reelspro.core.AspectPreset
import com.reelspro.core.AudioKind
import com.reelspro.core.Clip
import com.reelspro.core.Transition
import com.reelspro.core.TransitionKind
import com.reelspro.core.ColorAdjust
import com.reelspro.core.FilterPreset
import com.reelspro.core.Formatting
import com.reelspro.core.FrameMath
import com.reelspro.core.FrameMode
import com.reelspro.core.LogoCorner
import com.reelspro.core.TimelineOps
import java.util.Locale
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

@Composable
internal fun ToolTab(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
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
private fun ActionButton(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        Text(label, modifier = Modifier.padding(start = 6.dp))
    }
}

@Composable
private fun Label(text: String) = Text(text, style = MaterialTheme.typography.labelLarge)

@Composable
private fun Hint(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

/** Slider that keeps left-to-right direction (values grow to the right in every language). */
@Composable
private fun LtrSlider(
    value: Float,
    onChange: (Float) -> Unit,
    onDone: () -> Unit,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Slider(value = value, onValueChange = onChange, onValueChangeFinished = onDone, valueRange = range)
    }
}

private fun speedLabel(speed: Float): String =
    "×" + String.format(Locale.US, if (speed >= 1f) "%.1f" else "%.2f", speed)

// ---------------- Clip ----------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ClipPanel(vm: EditorViewModel, ui: EditorUiState) {
    val clip = ui.selected ?: return
    val index = ui.selectedClip
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.clip_title, index + 1, ui.timeline.clips.size),
            style = MaterialTheme.typography.titleSmall,
            color = RpColors.Electric,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ActionButton(Icons.Filled.Splitscreen, stringResource(R.string.clip_split), onClick = vm::splitAtPlayhead)
            ActionButton(Icons.Filled.ContentCopy, stringResource(R.string.action_duplicate), onClick = vm::duplicateClip)
            ActionButton(Icons.Filled.Delete, stringResource(R.string.action_delete), enabled = ui.timeline.clips.size > 1, onClick = vm::deleteClip)
            ActionButton(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.clip_move_earlier), enabled = index > 0) { vm.moveClip(-1) }
            ActionButton(Icons.AutoMirrored.Filled.ArrowForward, stringResource(R.string.clip_move_later), enabled = index < ui.timeline.clips.lastIndex) { vm.moveClip(1) }
            ActionButton(Icons.AutoMirrored.Filled.RotateRight, stringResource(R.string.clip_rotate), onClick = vm::rotateClip)
        }
        if (!clip.isImage && clip.hasAudio) SmartSoundSection(vm, ui, clip)

        Label(stringResource(if (clip.isImage) R.string.clip_photo_length else R.string.tool_trim))
        val strip = ui.filmstrips[clip.uri]
        val loc = ui.timeline.locate(ui.positionMs)
        val playheadSource = ui.scrubSourceMs ?: if (loc?.index == index) loc.sourceMs else -1L
        TrimBar(
            durationMs = clip.durationMs,
            startMs = clip.trimStartMs,
            endMs = clip.trimEndMs,
            positionMs = playheadSource,
            thumbnails = strip?.frames ?: emptyList(),
            onTrimChange = vm::updateTrim,
            onTrimCommit = vm::commitTrim,
            onSeek = vm::seekInSelected,
        )
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(Modifier.fillMaxWidth()) {
                Text(Formatting.time(clip.trimStartMs), style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                Text(
                    stringResource(R.string.trim_selected, Formatting.time(clip.trimmedMs)),
                    style = MaterialTheme.typography.labelMedium,
                    color = RpColors.Electric,
                )
                Text(
                    Formatting.time(clip.trimEndMs),
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = vm::setTrimStartAtPlayhead) { Text(stringResource(R.string.trim_set_start)) }
            OutlinedButton(onClick = vm::setTrimEndAtPlayhead) { Text(stringResource(R.string.trim_set_end)) }
        }

        if (!clip.isImage) {
            Label(stringResource(R.string.clip_speed, speedLabel(clip.speed)))
            // Logarithmic scale: the middle is ×1, the ends are ×0.1 and ×10.
            LtrSlider(
                value = log10(clip.speed),
                onChange = { v -> vm.previewSpeed(snapSpeed(10f.pow(v))) },
                onDone = vm::commitSpeed,
                range = -1f..1f,
            )
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0.25f, 0.5f, 1f, 1.5f, 2f, 3f, 5f).forEach { s ->
                    FilterChip(selected = clip.speed == s, onClick = { vm.setSpeed(s) }, label = { Text(speedLabel(s)) })
                }
            }

            Label(stringResource(R.string.clip_volume, (clip.volume * 100).roundToInt()))
            if (clip.hasAudio) {
                LtrSlider(
                    value = clip.volume,
                    onChange = { vm.previewVolume((it * 20).roundToInt() / 20f) },
                    onDone = vm::commitVolume,
                    range = 0f..TimelineOps.MAX_VOLUME,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = clip.volume == 0f, onClick = { vm.previewVolume(0f); vm.commitVolume() }, label = { Text(stringResource(R.string.clip_mute)) })
                    FilterChip(selected = clip.volume == 1f, onClick = { vm.previewVolume(1f); vm.commitVolume() }, label = { Text("100%") })
                }
                if (clip.volume > 1f) Hint(stringResource(R.string.clip_volume_boost_hint))
            } else {
                Hint(stringResource(R.string.clip_no_audio))
            }
        }

        Label(stringResource(R.string.clip_zoom, (clip.zoom * 100).roundToInt()))
        LtrSlider(
            value = clip.zoom,
            onChange = { vm.setZoomLive((it * 20).roundToInt() / 20f) },
            onDone = vm::commitCurrent,
            range = 1f..Clip.MAX_ZOOM,
        )
        FilterChip(
            selected = clip.kenBurns,
            onClick = { vm.setKenBurns(!clip.kenBurns) },
            label = { Text(stringResource(R.string.clip_ken_burns)) },
        )
        if (index < ui.timeline.clips.lastIndex) TransitionSection(vm, clip)
        Hint(stringResource(R.string.clip_hint))
    }
}

/** Silence removal and voice clean-up, near the top so they are easy to find. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SmartSoundSection(vm: EditorViewModel, ui: EditorUiState, clip: Clip) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(RpColors.Electric.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.smart_sound_title), style = MaterialTheme.typography.titleSmall, color = RpColors.Electric)
        Label(stringResource(R.string.silence_level))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SilenceLevel.entries.forEach { l ->
                FilterChip(
                    selected = ui.silenceLevel == l,
                    onClick = { vm.setSilenceLevel(l) },
                    label = {
                        Text(stringResource(when (l) {
                            SilenceLevel.LOW -> R.string.silence_low
                            SilenceLevel.MEDIUM -> R.string.silence_medium
                            SilenceLevel.HIGH -> R.string.silence_high
                        }))
                    },
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Button(onClick = { vm.removeSilence(allClips = false) }, enabled = !ui.silenceBusy) {
                Text(stringResource(R.string.silence_remove_clip))
            }
            if (ui.timeline.clips.size > 1) {
                OutlinedButton(onClick = { vm.removeSilence(allClips = true) }, enabled = !ui.silenceBusy) {
                    Text(stringResource(R.string.silence_remove_all))
                }
            }
        }
        FilterChip(
            selected = clip.enhanceVoice,
            onClick = { vm.setEnhanceVoice(!clip.enhanceVoice) },
            label = { Text(stringResource(R.string.enhance_voice)) },
        )
        Hint(stringResource(R.string.smart_sound_hint))
    }
}

@Composable
private fun TransitionSection(vm: EditorViewModel, clip: Clip) {
    val tr = clip.transitionOut
    Label(stringResource(R.string.transition_title))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(
            TransitionKind.NONE to R.string.transition_none,
            TransitionKind.FADE_BLACK to R.string.transition_fade_black,
            TransitionKind.FADE_WHITE to R.string.transition_fade_white,
            TransitionKind.ZOOM to R.string.transition_zoom,
        ).forEach { (kind, label) ->
            FilterChip(
                selected = tr.kind == kind,
                onClick = { vm.setTransition(tr.copy(kindId = kind.id)) },
                label = { Text(stringResource(label)) },
            )
        }
    }
    if (tr.kind != TransitionKind.NONE) {
        var ms by remember(clip.id, tr.durationMs) { mutableStateOf(tr.durationMs.toFloat()) }
        Label(stringResource(R.string.transition_length, String.format(Locale.US, "%.1f", ms / 1000f)))
        LtrSlider(
            value = ms,
            onChange = { ms = ((it / 100f).roundToInt() * 100f) },
            onDone = { vm.setTransition(tr.copy(durationMs = ms.toLong())) },
            range = Transition.MIN_MS.toFloat()..Transition.MAX_MS.toFloat(),
        )
        ActionButton(Icons.Filled.PlayArrow, stringResource(R.string.transition_preview), onClick = vm::previewTransition)
    }
}

// ---------------- Music and voice-over ----------------

@Composable
fun AudioPanel(vm: EditorViewModel, ui: EditorUiState, onPickMusic: () -> Unit, onRecord: () -> Unit) {
    val item = ui.selectedAudio
    val total = ui.durationMs
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton(Icons.Filled.LibraryMusic, stringResource(R.string.audio_add_music), enabled = !ui.recording, onClick = onPickMusic)
            ActionButton(
                if (ui.recording) Icons.Filled.Stop else Icons.Filled.Mic,
                stringResource(if (ui.recording) R.string.audio_stop else R.string.audio_record),
                onClick = onRecord,
            )
        }
        if (ui.recording) {
            Text(stringResource(R.string.audio_recording), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleSmall)
            return@Column
        }
        if (ui.timeline.audios.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ui.timeline.audios.forEachIndexed { i, a ->
                    val label = if (a.kind == AudioKind.VOICE) stringResource(R.string.audio_voice_n, i + 1)
                    else a.name.ifBlank { stringResource(R.string.audio_music) }
                    FilterChip(
                        selected = a.id == ui.selectedAudioId,
                        onClick = { vm.selectAudio(a.id); vm.seekTo(a.startMs) },
                        label = { Text(label.take(22), maxLines = 1) },
                    )
                }
            }
        }
        if (item == null) {
            Hint(stringResource(if (ui.timeline.audios.isEmpty()) R.string.audio_empty_hint else R.string.audio_select_hint))
            return@Column
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Text(
                "${Formatting.time(item.startMs)} → ${Formatting.time(item.endMs(total))}",
                style = MaterialTheme.typography.titleSmall,
                color = RpColors.Electric,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = vm::setAudioStartAtPlayhead) { Text(stringResource(R.string.audio_start_here)) }
            ActionButton(Icons.Filled.Delete, stringResource(R.string.action_delete), onClick = vm::deleteAudio)
        }
        Label(stringResource(R.string.clip_volume, (item.volume * 100).roundToInt()))
        LtrSlider(
            value = item.volume,
            onChange = { vm.updateAudioLive(item.copy(volume = (it * 20).roundToInt() / 20f)) },
            onDone = vm::commitCurrent,
            range = 0f..TimelineOps.MAX_VOLUME,
        )
        if (item.kind == AudioKind.MUSIC && item.durationMs > 2000) {
            Label(stringResource(R.string.audio_song_from, Formatting.time(item.trimStartMs)))
            LtrSlider(
                value = item.trimStartMs.toFloat(),
                onChange = { vm.updateAudioLive(item.copy(trimStartMs = (it / 500f).roundToInt() * 500L)) },
                onDone = vm::commitCurrent,
                range = 0f..(item.durationMs - 1000L).toFloat(),
            )
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(
                selected = item.loop,
                onClick = { vm.updateAudio(item.copy(loop = !item.loop)) },
                label = { Text(stringResource(R.string.audio_loop)) },
            )
            listOf(0L, 1000L, 2000L).forEach { f ->
                FilterChip(
                    selected = item.fadeMs == f,
                    onClick = { vm.updateAudio(item.copy(fadeMs = f)) },
                    label = { Text(if (f == 0L) stringResource(R.string.audio_no_fade) else stringResource(R.string.audio_fade, (f / 1000).toInt())) },
                )
            }
        }
    }
}

private fun snapSpeed(raw: Float): Float {
    val r = if (raw >= 1f) (raw * 10).roundToInt() / 10f else (raw * 100).roundToInt() / 100f
    return r.coerceIn(TimelineOps.MIN_SPEED, TimelineOps.MAX_SPEED)
}

// ---------------- Text ----------------

private val textColors = listOf(
    0xFFFFFFFF, 0xFF000000, 0xFFFFE14D, 0xFF22D3EE, 0xFF8B5CF6, 0xFFE879F9, 0xFFFF4D4D, 0xFF4ADE80,
).map { it.toInt() }

private val backgrounds = listOf(0x00000000, 0x99000000.toInt(), 0xFFFFFFFF.toInt(), 0xFF8B5CF6.toInt(), 0xFFFFE14D.toInt())

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TextPanel(vm: EditorViewModel, ui: EditorUiState) {
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    val item = ui.selectedText

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            ActionButton(Icons.Filled.Add, stringResource(R.string.text_add)) { vm.pause(); adding = true }
            if (item != null) {
                ActionButton(Icons.Filled.Edit, stringResource(R.string.text_edit)) { editing = item.text }
                ActionButton(Icons.Filled.Delete, stringResource(R.string.action_delete), onClick = vm::deleteText)
            }
        }
        if (ui.timeline.texts.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ui.timeline.texts.forEach { t ->
                    FilterChip(
                        selected = t.id == ui.selectedTextId,
                        onClick = { vm.selectText(t.id); vm.seekTo(t.startMs) },
                        label = { Text(t.text.take(18), maxLines = 1) },
                    )
                }
            }
        }
        if (item == null) {
            Hint(stringResource(if (ui.timeline.texts.isEmpty()) R.string.text_empty_hint else R.string.text_select_hint))
        } else {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Text(
                    "${Formatting.time(item.startMs)} → ${Formatting.time(item.endMs)}",
                    style = MaterialTheme.typography.titleSmall,
                    color = RpColors.Electric,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = vm::setTextStartAtPlayhead) { Text(stringResource(R.string.text_start_here)) }
                OutlinedButton(onClick = vm::setTextEndAtPlayhead) { Text(stringResource(R.string.text_end_here)) }
            }
            Label(stringResource(R.string.text_color))
            Swatches(textColors, item.color) { vm.updateText(item.copy(color = it)) }
            Label(stringResource(R.string.text_background))
            Swatches(backgrounds, item.background) { vm.updateText(item.copy(background = it)) }
            Label(stringResource(R.string.text_size))
            var size by remember(item.id) { mutableStateOf(item.size) }
            LtrSlider(
                value = size,
                onChange = { size = it },
                onDone = { vm.updateText(item.copy(size = size)) },
                range = 0.025f..0.14f,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = item.bold,
                    onClick = { vm.updateText(item.copy(bold = !item.bold)) },
                    label = { Text(stringResource(R.string.text_bold)) },
                    leadingIcon = { Icon(Icons.Filled.FormatBold, null, Modifier.size(18.dp)) },
                )
                FilterChip(selected = false, onClick = { vm.updateText(item.copy(x = 0.5f, y = 0.12f)) }, label = { Text(stringResource(R.string.text_pos_top)) })
                FilterChip(selected = false, onClick = { vm.updateText(item.copy(x = 0.5f, y = 0.5f)) }, label = { Text(stringResource(R.string.text_pos_center)) })
                FilterChip(selected = false, onClick = { vm.updateText(item.copy(x = 0.5f, y = 0.8f)) }, label = { Text(stringResource(R.string.text_pos_bottom)) })
            }
            Hint(stringResource(R.string.text_drag_hint))
        }
    }

    if (adding) {
        TextInputDialog(
            title = stringResource(R.string.text_add),
            initial = "",
            onDismiss = { adding = false },
            onConfirm = { vm.addText(it); adding = false },
        )
    }
    val editText = editing
    if (editText != null && item != null) {
        TextInputDialog(
            title = stringResource(R.string.text_edit),
            initial = editText,
            onDismiss = { editing = null },
            onConfirm = {
                if (it.isNotBlank()) vm.updateText(item.copy(text = it.trim()))
                editing = null
            },
        )
    }
}

@Composable
private fun TextInputDialog(title: String, initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var value by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                placeholder = { Text(stringResource(R.string.text_hint)) },
                minLines = 1,
                maxLines = 4,
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(value) }, enabled = value.isNotBlank()) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun Swatches(colors: List<Int>, selected: Int, onPick: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        colors.forEach { c ->
            val isSel = c == selected
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(if (android.graphics.Color.alpha(c) == 0) RpColors.SurfaceHighest else Color(c))
                    .border(if (isSel) 3.dp else 1.dp, if (isSel) RpColors.Electric else RpColors.Outline, CircleShape)
                    .clickable { onPick(c) },
                contentAlignment = Alignment.Center,
            ) {
                if (android.graphics.Color.alpha(c) == 0) Text("∅", color = RpColors.TextSecondary)
            }
        }
    }
}

// ---------------- Logo ----------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LogoPanel(vm: EditorViewModel, ui: EditorUiState, onPick: () -> Unit) {
    val logo = ui.timeline.logo
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton(Icons.Filled.Image, stringResource(if (logo == null) R.string.logo_pick else R.string.logo_change), onClick = onPick)
            if (logo != null) ActionButton(Icons.Filled.Delete, stringResource(R.string.action_delete), onClick = vm::removeLogo)
        }
        if (logo == null) {
            Hint(stringResource(R.string.logo_hint))
            return@Column
        }
        Label(stringResource(R.string.logo_corner))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                LogoCorner.TOP_LEFT to R.string.logo_top_left,
                LogoCorner.TOP_RIGHT to R.string.logo_top_right,
                LogoCorner.BOTTOM_LEFT to R.string.logo_bottom_left,
                LogoCorner.BOTTOM_RIGHT to R.string.logo_bottom_right,
            ).forEach { (corner, label) ->
                FilterChip(selected = logo.corner == corner, onClick = { vm.setLogoCorner(corner) }, label = { Text(stringResource(label)) })
            }
        }
        Label(stringResource(R.string.logo_size, (logo.size * 100).roundToInt()))
        LtrSlider(value = logo.size, onChange = { vm.updateLogoLive(logo.copy(size = it)) }, onDone = vm::commitCurrent, range = 0.05f..0.6f)
        Label(stringResource(R.string.logo_opacity, (logo.opacity * 100).roundToInt()))
        LtrSlider(value = logo.opacity, onChange = { vm.updateLogoLive(logo.copy(opacity = it)) }, onDone = vm::commitCurrent, range = 0.1f..1f)
    }
}

// ---------------- Color ----------------

@Composable
fun ColorPanel(vm: EditorViewModel, ui: EditorUiState) {
    val color = ui.timeline.color
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Label(stringResource(R.string.color_filters))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterPreset.entries.forEach { p ->
                FilterChip(
                    selected = color.filter == p,
                    onClick = { vm.setColor(color.copy(filterId = p.id)) },
                    label = { Text(stringResource(filterLabel(p))) },
                )
            }
        }
        ColorSlider(R.string.color_brightness, color.brightness, { vm.setColorLive(color.copy(brightness = it)) }, vm::commitCurrent)
        ColorSlider(R.string.color_contrast, color.contrast, { vm.setColorLive(color.copy(contrast = it)) }, vm::commitCurrent)
        ColorSlider(R.string.color_saturation, color.saturation, { vm.setColorLive(color.copy(saturation = it)) }, vm::commitCurrent)
        ColorSlider(R.string.color_warmth, color.warmth, { vm.setColorLive(color.copy(warmth = it)) }, vm::commitCurrent)
        OutlinedButton(onClick = { vm.setColor(ColorAdjust()) }, enabled = !color.isIdentity) {
            Text(stringResource(R.string.color_reset))
        }
    }
}

@Composable
private fun ColorSlider(label: Int, value: Float, onChange: (Float) -> Unit, onDone: () -> Unit) {
    Label(stringResource(label) + "  " + (value * 100).roundToInt())
    LtrSlider(value = value, onChange = { onChange((it * 50).roundToInt() / 50f) }, onDone = onDone, range = -1f..1f)
}

private fun filterLabel(p: FilterPreset): Int = when (p) {
    FilterPreset.NONE -> R.string.filter_none
    FilterPreset.VIVID -> R.string.filter_vivid
    FilterPreset.WARM -> R.string.filter_warm
    FilterPreset.COOL -> R.string.filter_cool
    FilterPreset.CINEMA -> R.string.filter_cinema
    FilterPreset.FADE -> R.string.filter_fade
    FilterPreset.MONO -> R.string.filter_mono
}

// ---------------- Canvas ----------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CanvasPanel(vm: EditorViewModel, ui: EditorUiState) {
    val t = ui.timeline
    val first = t.clips.firstOrNull() ?: return
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Label(stringResource(R.string.canvas_ratio))
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AspectPreset.entries.forEach { preset ->
                RatioCard(
                    preset = preset,
                    ratio = preset.ratioFor(first.source),
                    selected = t.aspect == preset,
                    onClick = { vm.setAspect(preset) },
                )
            }
        }
        Label(stringResource(R.string.canvas_mode))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = t.mode == FrameMode.CROP,
                onClick = { vm.setMode(FrameMode.CROP) },
                label = { Text(stringResource(R.string.canvas_fill)) },
            )
            FilterChip(
                selected = t.mode == FrameMode.FIT,
                onClick = { vm.setMode(FrameMode.FIT) },
                label = { Text(stringResource(R.string.canvas_fit)) },
            )
        }
        if (t.clips.any { FrameMath.hasPanRoom(it.source, t.ratio, t.mode) }) {
            Label(stringResource(R.string.canvas_position))
            LtrSlider(value = t.pan, onChange = vm::updatePan, onDone = vm::commitCurrent)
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
