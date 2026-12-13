package com.reelspro.ai.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reelspro.ai.R
import com.reelspro.ai.ui.theme.RpColors
import com.reelspro.core.AudioKind
import com.reelspro.core.Formatting
import com.reelspro.core.RazorMath
import com.reelspro.core.SplitMath
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** What the bottom toolbar is about: the whole project, or one picked item on a track. */
enum class Focus { NONE, CLIP, LOWER, TEXT, AUDIO, DRAWING }

private const val DEFAULT_DP_PER_SEC = 56f
private const val MAX_DP_PER_SEC = 480f

/**
 * A timeline like CapCut's and Premiere's: one track per kind of thing (video, match clip for the
 * split screen, drawings, text, music, voice) under one playhead that stays in the middle.
 * Drag anywhere to move through the video, pinch to zoom, tap an item to pick it.
 */
@Composable
fun TrackTimeline(
    vm: EditorViewModel,
    ui: EditorUiState,
    wave: Map<String, FloatArray>,
    focus: Focus,
    onFocus: (Focus) -> Unit,
    onOpen: (EditorTool) -> Unit,
    onAddClip: () -> Unit,
    onPickMusic: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = ui.timeline
    val total = t.totalMs.coerceAtLeast(1L)
    val density = LocalDensity.current
    var dpPerSec by remember { mutableFloatStateOf(DEFAULT_DP_PER_SEC) }
    val state by rememberUpdatedState(ui)
    val slop = LocalViewConfiguration.current.touchSlop
    val measurer = rememberTextMeasurer()
    val rulerStyle = TextStyle(color = Color.White.copy(alpha = 0.6f), fontSize = 9.sp)
    LaunchedEffect(t.clips.map { it.uri }) { vm.loadWave() }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(
            modifier
                .fillMaxWidth()
                .background(Color(0xFF0B0C10))
                .testTag("trackTimeline")
        ) {
            val widthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val half = widthPx / 2f
            // Zoom out at most until the whole project fits in most of the width.
            val minDpPerSec = with(density) { (widthPx * 0.8f / (total / 1000f)).toDp().value }.coerceAtMost(DEFAULT_DP_PER_SEC)
            val dps = dpPerSec.coerceIn(minDpPerSec, MAX_DP_PER_SEC)
            val pxPerMs = with(density) { dps.dp.toPx() } / 1000f
            val shift = half - ui.positionMs * pxPerMs
            fun xOf(ms: Long) = ms * pxPerMs
            fun dpOf(px: Float): Dp = with(density) { px.coerceAtLeast(1f).toDp() }

            Column(
                Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val startPos = state.positionMs
                            var moved = false
                            var pinched = false
                            var upConsumed = false
                            while (true) {
                                val event = awaitPointerEvent()
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.size >= 2) {
                                    pinched = true
                                    val z = event.calculateZoom()
                                    if (z > 0f && z != 1f) dpPerSec = (dpPerSec * z).coerceIn(4f, MAX_DP_PER_SEC)
                                    event.changes.forEach { it.consume() }
                                    continue
                                }
                                val ch = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed) { upConsumed = ch.isConsumed; break }
                                if (pinched) { ch.consume(); continue }
                                val dx = ch.position.x - down.position.x
                                if (!moved && abs(dx) > slop) moved = true
                                if (moved) {
                                    val ppm = with(density) { dpPerSec.coerceIn(minDpPerSec, MAX_DP_PER_SEC).dp.toPx() } / 1000f
                                    vm.scrubCut((startPos - dx / ppm).roundToLong().coerceIn(0L, state.durationMs))
                                    ch.consume()
                                }
                            }
                            // A tap on an empty spot drops the pick and shows the main tools.
                            if (!moved && !pinched && !upConsumed) onFocus(Focus.NONE)
                        }
                    }
            ) {
                // Ruler.
                Canvas(Modifier.fillMaxWidth().height(16.dp)) {
                    val visibleMs = (size.width / pxPerMs).toLong()
                    val step = listOf(250L, 500L, 1_000L, 2_000L, 5_000L, 10_000L, 30_000L, 60_000L)
                        .firstOrNull { visibleMs / it <= 6 } ?: 120_000L
                    val from = ((ui.positionMs - visibleMs / 2) / step).coerceAtLeast(0) * step
                    var tick = from
                    while (tick <= minOf(total, ui.positionMs + visibleMs / 2 + step)) {
                        val x = shift + xOf(tick)
                        drawLine(Color.White.copy(alpha = 0.3f), Offset(x, size.height * 0.55f), Offset(x, size.height), 1f)
                        val layout = measurer.measure(if (step < 1_000L) Formatting.precise(tick) else Formatting.time(tick), rulerStyle)
                        val lx = x + 3f
                        if (lx >= 0f && lx + layout.size.width <= size.width) drawText(layout, topLeft = Offset(lx, 0f))
                        tick += step
                    }
                }

                // Main video track, with the sound wave of the clips along its bottom.
                Lane(height = 54.dp) {
                    Box(Modifier.fillMaxSize().absoluteOffset { IntOffset(shift.roundToInt(), 0) }) {
                        var startMs = 0L
                        t.clips.forEachIndexed { index, clip ->
                            val x = xOf(startMs)
                            val w = xOf(clip.outputMs)
                            ClipBlock(
                                clip = clip,
                                strip = ui.filmstrips[clip.uri],
                                selected = focus == Focus.CLIP && index == ui.selectedClip,
                                modifier = Modifier
                                    .absoluteOffset { IntOffset(x.roundToInt(), 0) }
                                    .width(dpOf(w - 2f))
                                    .fillMaxHeight()
                                    .testTag("trackClip$index")
                                    .pointerInput(index) {
                                        detectTapGestures {
                                            vm.selectClip(index)
                                            onFocus(Focus.CLIP)
                                        }
                                    },
                            )
                            startMs += clip.outputMs
                        }
                        timelineMarks(ui).forEach { m ->
                            val color = when (m.kind) {
                                MarkKind.CUT -> Color(0xCCFF3D71)
                                MarkKind.RESTORED -> Color(0x5590A4AE)
                                MarkKind.SELECTION -> Color(0x8000E5FF)
                            }
                            Box(
                                Modifier
                                    .absoluteOffset { IntOffset(xOf(m.startMs).roundToInt(), 0) }
                                    .width(dpOf((xOf(m.endMs - m.startMs)).coerceAtLeast(3f)))
                                    .fillMaxHeight()
                                    .background(color)
                            )
                        }
                    }
                    Canvas(Modifier.fillMaxWidth().height(12.dp).align(Alignment.BottomStart)) {
                        val fromMs = (ui.positionMs - half / pxPerMs).roundToLong()
                        val toMs = (ui.positionMs + half / pxPerMs).roundToLong()
                        val buckets = (size.width / 3f).toInt().coerceAtLeast(1)
                        val levels = RazorMath.wave(t, wave, EditorViewModel.WAVE_WINDOW_MS, fromMs, toMs, buckets)
                        val bw = size.width / buckets
                        levels.forEachIndexed { k, v ->
                            if (v > 0.02f) {
                                val h = v * size.height
                                drawLine(Color.White.copy(alpha = 0.55f), Offset(k * bw + bw / 2, size.height), Offset(k * bw + bw / 2, size.height - h), (bw * 0.7f).coerceAtLeast(1f))
                            }
                        }
                    }
                    // Add more clips: always at hand on the right, as in CapCut.
                    Box(
                        Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 6.dp)
                            .size(34.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.White)
                            .clickable(onClick = onAddClip)
                            .testTag("trackAddClip"),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.timeline_add_clip), tint = Color.Black) }
                }

                // Split screen: the match clips under the talk.
                if (t.split.enabled) {
                    Lane(height = 34.dp, emptyLabel = if (t.lower.isEmpty()) stringResource(R.string.lane_add_lower) else null, onEmpty = { onOpen(EditorTool.SPLIT) }, half = half) {
                        Box(Modifier.fillMaxSize().absoluteOffset { IntOffset(shift.roundToInt(), 0) }) {
                            SplitMath.segments(t.lower, t.totalMs).filterNot { it.isGap }.forEach { seg ->
                                val l = t.lower[seg.index]
                                ClipBlock(
                                    clip = l.clip,
                                    strip = ui.filmstrips[l.clip.uri],
                                    selected = focus == Focus.LOWER && l.clip.id == ui.selectedLowerId,
                                    modifier = Modifier
                                        .absoluteOffset { IntOffset(xOf(seg.startMs).roundToInt(), 0) }
                                        .width(dpOf(xOf(seg.lengthMs) - 2f))
                                        .fillMaxHeight()
                                        .pointerInput(l.clip.id) {
                                            detectTapGestures {
                                                vm.selectLower(l.clip.id)
                                                onFocus(Focus.LOWER)
                                            }
                                        },
                                )
                            }
                        }
                    }
                }
                if (t.drawings.isNotEmpty()) {
                    Lane(height = 20.dp) {
                        Box(Modifier.fillMaxSize().absoluteOffset { IntOffset(shift.roundToInt(), 0) }) {
                            t.drawings.forEach { d ->
                                Pill(
                                    x = xOf(d.startMs), w = xOf(d.endMs - d.startMs),
                                    color = Color(d.color), selected = focus == Focus.DRAWING && d.id == ui.selectedDrawingId,
                                    label = "↗", dpOf = ::dpOf,
                                ) { vm.selectDrawing(d.id); onFocus(Focus.DRAWING) }
                            }
                        }
                    }
                }

                // Text.
                Lane(height = 26.dp, emptyLabel = if (t.texts.isEmpty()) stringResource(R.string.lane_add_text) else null, onEmpty = { onOpen(EditorTool.TEXT) }, half = half, tag = "laneText") {
                    Box(Modifier.fillMaxSize().absoluteOffset { IntOffset(shift.roundToInt(), 0) }) {
                        t.texts.forEach { item ->
                            Pill(
                                x = xOf(item.startMs), w = xOf(item.durationMs),
                                color = RpColors.Purple, selected = focus == Focus.TEXT && item.id == ui.selectedTextId,
                                label = "T  " + item.text, dpOf = ::dpOf,
                            ) { vm.selectText(item.id); onFocus(Focus.TEXT) }
                        }
                    }
                }

                // Music, then voice-over, each on its own track.
                val music = t.audios.filter { it.kind != AudioKind.VOICE }
                val voice = t.audios.filter { it.kind == AudioKind.VOICE }
                Lane(height = 26.dp, emptyLabel = if (music.isEmpty()) stringResource(R.string.lane_add_music) else null, onEmpty = onPickMusic, half = half, tag = "laneMusic") {
                    Box(Modifier.fillMaxSize().absoluteOffset { IntOffset(shift.roundToInt(), 0) }) {
                        music.forEach { a ->
                            Pill(
                                x = xOf(a.startMs), w = xOf(a.endMs(t.totalMs) - a.startMs),
                                color = RpColors.Electric, selected = focus == Focus.AUDIO && a.id == ui.selectedAudioId,
                                label = "♪  " + a.name, dpOf = ::dpOf,
                            ) { vm.selectAudio(a.id); onFocus(Focus.AUDIO) }
                        }
                    }
                }
                Lane(height = 26.dp, emptyLabel = if (voice.isEmpty()) stringResource(R.string.lane_add_voice) else null, onEmpty = { onOpen(EditorTool.AUDIO) }, half = half, tag = "laneVoice") {
                    Box(Modifier.fillMaxSize().absoluteOffset { IntOffset(shift.roundToInt(), 0) }) {
                        voice.forEachIndexed { i, a ->
                            Pill(
                                x = xOf(a.startMs), w = xOf(a.endMs(t.totalMs) - a.startMs),
                                color = RpColors.Magenta, selected = focus == Focus.AUDIO && a.id == ui.selectedAudioId,
                                label = "🎙  " + stringResource(R.string.audio_voice_n, i + 1), dpOf = ::dpOf,
                            ) { vm.selectAudio(a.id); onFocus(Focus.AUDIO) }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }

            // The playhead, fixed in the middle (drawn over the tracks, lets touches through).
            Canvas(Modifier.matchParentSize()) {
                drawLine(Color.White, Offset(half, 0f), Offset(half, size.height), 2.dp.toPx())
                drawCircle(Color.White, 5.dp.toPx(), Offset(half, 5.dp.toPx()))
            }
        }
    }
}

@Composable
private fun Lane(
    height: Dp,
    emptyLabel: String? = null,
    onEmpty: () -> Unit = {},
    half: Float = 0f,
    tag: String? = null,
    content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
    val density = LocalDensity.current
    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .height(height)
            .clipToBounds()
            .let { if (tag != null) it.testTag(tag) else it }
    ) {
        content()
        if (emptyLabel != null) {
            // An empty track says what it is for, just right of the playhead.
            Row(
                Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = with(density) { half.toDp() } + 8.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.White.copy(alpha = 0.08f))
                    .border(1.dp, Color.White.copy(alpha = 0.15f), RoundedCornerShape(6.dp))
                    .clickable(onClick = onEmpty)
                    .let { if (tag != null) it.testTag(tag + "Add") else it }
                    .padding(horizontal = 10.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(emptyLabel, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.8f), maxLines = 1)
            }
        }
    }
}

@Composable
private fun Pill(
    x: Float,
    w: Float,
    color: Color,
    selected: Boolean,
    label: String,
    dpOf: (Float) -> Dp,
    onTap: () -> Unit,
) {
    val shape = RoundedCornerShape(6.dp)
    val tap by rememberUpdatedState(onTap)
    Box(
        Modifier
            .absoluteOffset { IntOffset(x.roundToInt(), 0) }
            .width(dpOf((w - 2f).coerceAtLeast(8f)))
            .fillMaxHeight()
            .clip(shape)
            .background(if (selected) color else color.copy(alpha = 0.55f))
            .border(if (selected) 2.dp else 0.dp, if (selected) Color.White else Color.Transparent, shape)
            .pointerInput(Unit) { detectTapGestures { tap() } }
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A button of the bottom toolbar: an icon over a short label, as in CapCut. */
@Composable
fun BarItem(icon: ImageVector, label: String, tag: String, enabled: Boolean = true, highlight: Boolean = false, onClick: () -> Unit) {
    Column(
        Modifier
            .width(66.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (highlight) RpColors.Purple.copy(alpha = 0.25f) else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 6.dp)
            .testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val c = if (enabled) Color.White else Color.White.copy(alpha = 0.35f)
        Icon(icon, contentDescription = null, tint = c, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(3.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = c, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
