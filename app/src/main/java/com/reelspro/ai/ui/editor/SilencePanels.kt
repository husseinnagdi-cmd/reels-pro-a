package com.reelspro.ai.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.reelspro.ai.R
import com.reelspro.ai.ui.theme.RpColors
import com.reelspro.core.Clip
import com.reelspro.core.Formatting
import com.reelspro.core.SilenceLevel
import com.reelspro.core.SilenceSettings
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Coloured stretches drawn over the video track. */
enum class MarkKind { CUT, RESTORED, SELECTION }

data class TimelineMark(val startMs: Long, val endMs: Long, val kind: MarkKind)

/** Pauses under review and the part picked for deleting, for the timeline. */
fun timelineMarks(ui: EditorUiState): List<TimelineMark> {
    val out = mutableListOf<TimelineMark>()
    ui.silenceReview?.let { r ->
        r.cuts.forEachIndexed { i, c ->
            out += TimelineMark(c.timeline.startMs, c.timeline.endMs, if (i in r.removed) MarkKind.CUT else MarkKind.RESTORED)
        }
    }
    val a = ui.rangeStartMs
    val b = ui.rangeEndMs
    if (a != null && b != null && a != b) out += TimelineMark(minOf(a, b), maxOf(a, b), MarkKind.SELECTION)
    else if (a != null) out += TimelineMark(a, a, MarkKind.SELECTION)
    else if (b != null) out += TimelineMark(b, b, MarkKind.SELECTION)
    return out
}

private fun seconds(ms: Long): String = String.format(java.util.Locale.US, "%.1f", ms / 1000f)

/** Pick a part anywhere on the timeline (across clips) and delete it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RangeSection(vm: EditorViewModel, ui: EditorUiState) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(RpColors.Magenta.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.range_title), style = MaterialTheme.typography.titleSmall, color = RpColors.Magenta)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(onClick = vm::markRangeStart) { Text(stringResource(R.string.range_from_here)) }
            OutlinedButton(onClick = vm::markRangeEnd) { Text(stringResource(R.string.range_to_here)) }
        }
        val a = ui.rangeStartMs
        val b = ui.rangeEndMs
        when {
            a != null && b != null -> {
                val from = minOf(a, b)
                val to = maxOf(a, b)
                Text(
                    stringResource(R.string.range_picked, Formatting.time(from), Formatting.time(to), seconds(to - from)),
                    style = MaterialTheme.typography.bodyMedium,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = vm::deleteRange) { Text(stringResource(R.string.range_delete)) }
                    TextButton(onClick = { vm.seekTo(from); vm.play() }) { Text(stringResource(R.string.range_listen)) }
                    TextButton(onClick = vm::clearRange) { Text(stringResource(R.string.range_clear)) }
                }
            }
            a != null || b != null -> Hint(stringResource(R.string.range_need_other))
            else -> Hint(stringResource(R.string.range_hint))
        }
    }
}

/** Silence removal and voice clean-up, near the top so they are easy to find. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SmartSoundSection(vm: EditorViewModel, ui: EditorUiState, clip: Clip) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(RpColors.Electric.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.smart_sound_title), style = MaterialTheme.typography.titleSmall, color = RpColors.Electric)
        SilenceLevelChips(vm, ui)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Button(onClick = { vm.findSilence(allClips = ui.timeline.clips.size > 1) }, enabled = !ui.silenceBusy) {
                Text(stringResource(R.string.silence_find))
            }
            OutlinedButton(onClick = { vm.removeSilence(allClips = ui.timeline.clips.size > 1) }, enabled = !ui.silenceBusy) {
                Text(stringResource(R.string.silence_quick))
            }
        }
        FilterChip(
            selected = clip.enhanceVoice,
            onClick = { vm.setEnhanceVoice(!clip.enhanceVoice) },
            label = { Text(stringResource(R.string.enhance_voice)) },
        )
        Hint(stringResource(R.string.smart_sound_hint2))
    }
}

@Composable
private fun SilenceLevelChips(vm: EditorViewModel, ui: EditorUiState) {
    Label(stringResource(R.string.silence_level))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SilenceLevel.entries.forEach { l ->
            FilterChip(
                selected = abs(ui.silenceSettings.thresholdDb - l.thresholdDb) < 0.5f,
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
}

/** Every pause found, each one kept or restored, with fine settings and a listen-through. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SilenceReviewPanel(vm: EditorViewModel, ui: EditorUiState) {
    val r = ui.silenceReview ?: return
    val st = ui.silenceSettings
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.review_title), style = MaterialTheme.typography.titleSmall, color = RpColors.Electric)
        Text(
            stringResource(R.string.review_summary, r.removed.size, r.cuts.size, seconds(r.removedMs)),
            style = MaterialTheme.typography.bodyMedium,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Button(onClick = vm::applySilenceReview, enabled = r.removed.isNotEmpty()) {
                Text(stringResource(R.string.review_apply, r.removed.size))
            }
            OutlinedButton(onClick = vm::previewWithoutSilence, enabled = r.removed.isNotEmpty()) {
                Text(stringResource(R.string.review_preview))
            }
            TextButton(onClick = vm::closeSilenceReview) { Text(stringResource(R.string.action_cancel)) }
        }

        SilenceLevelChips(vm, ui)
        var db by remember(st.thresholdDb) { mutableFloatStateOf(st.thresholdDb) }
        Label(stringResource(R.string.review_threshold, db.roundToInt()))
        LtrSlider(db, { db = it.roundToInt().toFloat() }, { vm.setSilenceSettings(st.copy(thresholdDb = db)) },
            SilenceSettings.MIN_DB..SilenceSettings.MAX_DB)
        var minMs by remember(st.minSilenceMs) { mutableFloatStateOf(st.minSilenceMs.toFloat()) }
        Label(stringResource(R.string.review_min_silence, seconds(minMs.roundToLong())))
        LtrSlider(minMs, { minMs = (it / 50f).roundToInt() * 50f }, { vm.setSilenceSettings(st.copy(minSilenceMs = minMs.roundToLong())) },
            SilenceSettings.MIN_SILENCE_RANGE.first.toFloat()..SilenceSettings.MIN_SILENCE_RANGE.last.toFloat())
        var pad by remember(st.paddingMs) { mutableFloatStateOf(st.paddingMs.toFloat()) }
        Label(stringResource(R.string.review_padding, pad.roundToInt()))
        LtrSlider(pad, { pad = (it / 10f).roundToInt() * 10f }, { vm.setSilenceSettings(st.copy(paddingMs = pad.roundToLong())) },
            SilenceSettings.PADDING_RANGE.first.toFloat()..SilenceSettings.PADDING_RANGE.last.toFloat())
        FilterChip(
            selected = st.minSoundMs >= SilenceSettings.BREATHS_MS,
            onClick = {
                vm.setSilenceSettings(st.copy(minSoundMs = if (st.minSoundMs >= SilenceSettings.BREATHS_MS) 120L else SilenceSettings.BREATHS_MS))
            },
            label = { Text(stringResource(R.string.review_breaths)) },
        )

        if (r.cuts.isEmpty()) {
            Hint(stringResource(R.string.review_none))
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label(stringResource(R.string.review_list))
                TextButton(onClick = { vm.setAllSilenceCuts(true) }) { Text(stringResource(R.string.review_cut_all)) }
                TextButton(onClick = { vm.setAllSilenceCuts(false) }) { Text(stringResource(R.string.review_keep_all)) }
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 280.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                r.cuts.forEachIndexed { i, c ->
                    val cut = i in r.removed
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { vm.toggleSilenceCut(i) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = cut, onCheckedChange = { vm.toggleSilenceCut(i) })
                        Column(Modifier.weight(1f)) {
                            Text(
                                "${Formatting.time(c.timeline.startMs)} → ${Formatting.time(c.timeline.endMs)}",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                stringResource(if (cut) R.string.review_will_cut else R.string.review_kept, seconds(c.timeline.lengthMs)),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (cut) RpColors.Magenta else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { vm.listenToSilenceCut(i) }) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = stringResource(R.string.review_listen))
                        }
                    }
                }
            }
        }
        Hint(stringResource(R.string.review_hint))
    }
}

/** Auto captions: language, look, make or remove. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CaptionsSection(vm: EditorViewModel, ui: EditorUiState, onCaptions: () -> Unit) {
    val has = ui.timeline.texts.any { it.caption }
    Column(
        Modifier
            .fillMaxWidth()
            .background(RpColors.Purple.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.captions_title), style = MaterialTheme.typography.titleSmall, color = RpColors.Electric)
        Label(stringResource(R.string.captions_language))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                "ar-EG" to R.string.captions_lang_eg,
                "ar-SA" to R.string.captions_lang_ar,
                "en-US" to R.string.captions_lang_en,
            ).forEach { (tag, label) ->
                FilterChip(selected = ui.captionLanguage == tag, onClick = { vm.setCaptionLanguage(tag) }, label = { Text(stringResource(label)) })
            }
        }
        Label(stringResource(R.string.captions_style))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            com.reelspro.core.CaptionStyle.entries.forEach { st ->
                FilterChip(
                    selected = ui.captionStyle == st,
                    onClick = { vm.setCaptionStyle(st) },
                    label = {
                        Text(stringResource(when (st) {
                            com.reelspro.core.CaptionStyle.BOX -> R.string.captions_style_box
                            com.reelspro.core.CaptionStyle.YELLOW -> R.string.captions_style_yellow
                            com.reelspro.core.CaptionStyle.PLAIN -> R.string.captions_style_plain
                        }))
                    },
                )
            }
        }
        if (ui.captionsBusy) {
            Text(stringResource(R.string.captions_working, (ui.captionsProgress * 100).roundToInt()))
            androidx.compose.material3.LinearProgressIndicator(progress = { ui.captionsProgress }, modifier = Modifier.fillMaxWidth())
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onCaptions) { Text(stringResource(if (has) R.string.captions_redo else R.string.captions_make)) }
                if (has) TextButton(onClick = vm::clearCaptions) { Text(stringResource(R.string.captions_clear)) }
            }
        }
        Hint(stringResource(R.string.captions_hint))
    }
}
