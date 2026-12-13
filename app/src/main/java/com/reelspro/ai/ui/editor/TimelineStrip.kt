package com.reelspro.ai.ui.editor

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import com.reelspro.ai.R
import com.reelspro.ai.ui.theme.RpColors
import com.reelspro.core.AudioKind
import com.reelspro.core.Clip
import com.reelspro.core.SplitMath
import com.reelspro.core.Timeline
import kotlin.math.roundToInt

/**
 * The project timeline: the main video track (one block per clip, width = its length on screen),
 * a text track under it, and the playhead. Time always flows left to right.
 */
@Composable
fun TimelineStrip(
    timeline: Timeline,
    positionMs: Long,
    isPlaying: Boolean,
    selectedClip: Int,
    selectedTextId: String?,
    selectedAudioId: String?,
    filmstrips: Map<String, Filmstrip>,
    onSeek: (Long) -> Unit,
    onSelectClip: (Int) -> Unit,
    onSelectText: (String) -> Unit,
    onSelectAudio: (String) -> Unit,
    onAddClip: () -> Unit,
    modifier: Modifier = Modifier,
    marks: List<TimelineMark> = emptyList(),
    selectedLowerId: String? = null,
    onSelectLower: (String) -> Unit = {},
    selectedDrawingId: String? = null,
    onSelectDrawing: (String) -> Unit = {},
) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(modifier.fillMaxWidth()) {
            val total = timeline.totalMs.coerceAtLeast(1L)
            val viewport = maxWidth - 64.dp
            // Short projects fill the screen; long ones scroll at 24 dp per second.
            val trackWidth: Dp = max(viewport, (total / 1000f * 24f).dp)
            val density = LocalDensity.current
            val trackPx = with(density) { trackWidth.toPx() }
            val scroll = rememberScrollState()
            val playheadPx = positionMs.toFloat() / total * trackPx

            LaunchedEffect(positionMs, isPlaying) {
                // Keep the playhead in view while playing or after a jump.
                val viewPx = with(density) { viewport.toPx() }
                val target = (playheadPx - viewPx / 2f).roundToInt().coerceIn(0, scroll.maxValue)
                if (playheadPx < scroll.value || playheadPx > scroll.value + viewPx || isPlaying) {
                    scroll.scrollTo(target)
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .width(viewport)
                        .horizontalScroll(scroll)
                ) {
                    Column(Modifier.width(trackWidth)) {
                        // Video track.
                        Box(
                            Modifier
                                .width(trackWidth)
                                .height(56.dp)
                                .pointerInput(total, trackPx) {
                                    detectTapGestures { o -> onSeek((o.x / trackPx * total).toLong()) }
                                }
                        ) {
                            var startMs = 0L
                            timeline.clips.forEachIndexed { index, clip ->
                                val x = startMs.toFloat() / total * trackPx
                                val w = clip.outputMs.toFloat() / total * trackPx
                                ClipBlock(
                                    clip = clip,
                                    strip = filmstrips[clip.uri],
                                    selected = index == selectedClip,
                                    modifier = Modifier
                                        .absoluteOffset { IntOffset(x.roundToInt(), 0) }
                                        .width(with(density) { (w - 2f).coerceAtLeast(2f).toDp() })
                                        .fillMaxHeight()
                                        .pointerInput(index, startMs, total, trackPx) {
                                            val clipStart = startMs
                                            detectTapGestures { o ->
                                                onSelectClip(index)
                                                onSeek(clipStart + (o.x / trackPx * total).toLong())
                                            }
                                        },
                                )
                                startMs += clip.outputMs
                            }
                            // Pauses under review and the part picked for deleting (taps pass through).
                            marks.forEach { m ->
                                val x = m.startMs.toFloat() / total * trackPx
                                val w = ((m.endMs - m.startMs).toFloat() / total * trackPx).coerceAtLeast(3f)
                                val color = when (m.kind) {
                                    MarkKind.CUT -> Color(0xCCFF3D71)
                                    MarkKind.RESTORED -> Color(0x5590A4AE)
                                    MarkKind.SELECTION -> Color(0x8000E5FF)
                                }
                                Box(
                                    Modifier
                                        .absoluteOffset { IntOffset(x.roundToInt(), 0) }
                                        .width(with(density) { w.toDp() })
                                        .fillMaxHeight()
                                        .background(color)
                                )
                            }
                        }
                        val showLower = timeline.split.enabled && timeline.lower.isNotEmpty()
                        if (showLower) {
                            Spacer(Modifier.height(6.dp))
                            // Split screen: the match clips under the talking clips.
                            Box(
                                Modifier
                                    .width(trackWidth)
                                    .height(32.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(RpColors.SurfaceHigh)
                            ) {
                                SplitMath.segments(timeline.lower, timeline.totalMs).filterNot { it.isGap }.forEach { seg ->
                                    val l = timeline.lower[seg.index]
                                    val x = seg.startMs.toFloat() / total * trackPx
                                    val w = seg.lengthMs.toFloat() / total * trackPx
                                    ClipBlock(
                                        clip = l.clip,
                                        strip = filmstrips[l.clip.uri],
                                        selected = l.clip.id == selectedLowerId,
                                        modifier = Modifier
                                            .absoluteOffset { IntOffset(x.roundToInt(), 0) }
                                            .width(with(density) { (w - 2f).coerceAtLeast(2f).toDp() })
                                            .fillMaxHeight()
                                            .pointerInput(l.clip.id, seg.startMs, total, trackPx) {
                                                val segStart = seg.startMs
                                                detectTapGestures { o ->
                                                    onSelectLower(l.clip.id)
                                                    onSeek(segStart + (o.x / trackPx * total).toLong())
                                                }
                                            },
                                    )
                                }
                            }
                        }
                        val showDrawings = timeline.drawings.isNotEmpty()
                        if (showDrawings) {
                            Spacer(Modifier.height(6.dp))
                            // Arrows and circles.
                            Box(
                                Modifier
                                    .width(trackWidth)
                                    .height(16.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(RpColors.SurfaceHigh)
                            ) {
                                timeline.drawings.forEach { d ->
                                    val x = d.startMs.toFloat() / total * trackPx
                                    val w = ((d.endMs - d.startMs).toFloat() / total * trackPx).coerceAtLeast(6f)
                                    Box(
                                        Modifier
                                            .absoluteOffset { IntOffset(x.roundToInt(), 0) }
                                            .width(with(density) { w.toDp() })
                                            .fillMaxHeight()
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(Color(d.color).copy(alpha = if (d.id == selectedDrawingId) 1f else 0.5f))
                                            .pointerInput(d.id) { detectTapGestures { onSelectDrawing(d.id) } }
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        // Text track.
                        Box(
                            Modifier
                                .width(trackWidth)
                                .height(24.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(RpColors.SurfaceHigh)
                        ) {
                            timeline.texts.forEach { item ->
                                val x = item.startMs.toFloat() / total * trackPx
                                val w = (item.durationMs.toFloat() / total * trackPx).coerceAtLeast(6f)
                                val selected = item.id == selectedTextId
                                Box(
                                    Modifier
                                        .absoluteOffset { IntOffset(x.roundToInt(), 0) }
                                        .width(with(density) { w.toDp() })
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (selected) RpColors.Magenta else RpColors.Purple.copy(alpha = 0.7f))
                                        .pointerInput(item.id) { detectTapGestures { onSelectText(item.id) } }
                                        .padding(horizontal = 4.dp),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    Text(
                                        item.text,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        if (timeline.audios.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            // Music and voice-over track.
                            Box(
                                Modifier
                                    .width(trackWidth)
                                    .height(20.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(RpColors.SurfaceHigh)
                            ) {
                                timeline.audios.forEach { a ->
                                    val x = a.startMs.toFloat() / total * trackPx
                                    val w = ((a.endMs(total) - a.startMs).toFloat() / total * trackPx).coerceAtLeast(6f)
                                    val selected = a.id == selectedAudioId
                                    val base = if (a.kind == AudioKind.VOICE) RpColors.Magenta else RpColors.Electric
                                    Box(
                                        Modifier
                                            .absoluteOffset { IntOffset(x.roundToInt(), 0) }
                                            .width(with(density) { w.toDp() })
                                            .fillMaxHeight()
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(if (selected) base else base.copy(alpha = 0.45f))
                                            .pointerInput(a.id) { detectTapGestures { onSelectAudio(a.id) } }
                                            .padding(horizontal = 4.dp),
                                        contentAlignment = Alignment.CenterStart,
                                    ) {
                                        Text(
                                            if (a.kind == AudioKind.VOICE) "🎙" else "♪ " + a.name,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    // Playhead.
                    Box(
                        Modifier
                            .absoluteOffset { IntOffset((playheadPx - with(density) { 1.5.dp.toPx() }).roundToInt(), 0) }
                            .width(3.dp)
                            .height(
                                86.dp +
                                    (if (timeline.audios.isEmpty()) 0.dp else 26.dp) +
                                    (if (timeline.split.enabled && timeline.lower.isNotEmpty()) 38.dp else 0.dp) +
                                    (if (timeline.drawings.isEmpty()) 0.dp else 22.dp)
                            )
                            .background(RpColors.Electric)
                    )
                }
                FilledTonalIconButton(
                    onClick = onAddClip,
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .size(48.dp),
                ) {
                    Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.timeline_add_clip))
                }
            }
        }
    }
}

@Composable
internal fun ClipBlock(clip: Clip, strip: Filmstrip?, selected: Boolean, modifier: Modifier) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier
            .clip(shape)
            .background(RpColors.SurfaceHighest)
            .border(if (selected) 2.5.dp else 1.dp, if (selected) RpColors.Electric else RpColors.Outline, shape)
    ) {
        if (strip != null) {
            // Frames inside the trimmed part of the source, in order.
            val inside = strip.timesMs.indices.filter { strip.timesMs[it] in clip.trimStartMs..clip.trimEndMs }
                .ifEmpty {
                    val mid = (clip.trimStartMs + clip.trimEndMs) / 2
                    listOf(strip.timesMs.indices.minBy { kotlin.math.abs(strip.timesMs[it] - mid) })
                }
            Row(Modifier.fillMaxHeight()) {
                inside.forEach { i ->
                    Image(
                        bitmap = strip.frames[i],
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }
            }
        }
        if (clip.speed != 1f && !clip.isImage) {
            Text(
                "×" + (if (clip.speed >= 1f) "%.1f" else "%.2f").format(java.util.Locale.US, clip.speed),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(3.dp)
                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 3.dp),
            )
        }
    }
}
