package com.reelspro.ai.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reelspro.ai.R
import com.reelspro.ai.ui.theme.RpColors
import com.reelspro.core.Formatting
import com.reelspro.core.RazorMath
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

private fun secs(ms: Long): String = String.format(Locale.US, "%.2f", ms / 1000f)

/** Steps between the time marks so a few fit across the view. */
private fun tickStep(spanMs: Long): Long =
    listOf(100L, 250L, 500L, 1_000L, 2_000L, 5_000L, 10_000L, 15_000L).firstOrNull { spanMs / it <= 7 } ?: 30_000L

/**
 * The razor view: the sound wave around the playhead, zoomed in so single frames can be picked.
 * Drag to move through the video, pinch to zoom, drag a red edge to move it, tap to jump.
 */
@Composable
fun CutScrubber(vm: EditorViewModel, ui: EditorUiState, wave: Map<String, FloatArray>, modifier: Modifier = Modifier) {
    val state by rememberUpdatedState(ui)
    val density = LocalDensity.current
    val handleReach = with(density) { 28.dp.toPx() }
    val slop = LocalViewConfiguration.current.touchSlop
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = Color.White.copy(alpha = 0.7f), fontSize = 10.sp)
    val edgeStyle = TextStyle(color = Color.White, fontSize = 10.sp)
    LaunchedEffect(ui.timeline.clips.map { it.uri }) { vm.loadWave() }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Canvas(
            modifier
                .fillMaxWidth()
                .height(124.dp)
                .background(Color(0xFF101218), RoundedCornerShape(10.dp))
                .testTag("cutScrubber")
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val s0 = state
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val msPerPx = s0.cutSpanMs / w
                        val from0 = s0.positionMs - s0.cutSpanMs / 2
                        fun xOf(ms: Long) = (ms - from0) / msPerPx
                        // Which red edge (if any) is under the finger: true = start, false = end.
                        val edge: Boolean? = listOfNotNull(
                            s0.rangeStartMs?.let { true to abs(xOf(it) - down.position.x) },
                            s0.rangeEndMs?.let { false to abs(xOf(it) - down.position.x) },
                        ).filter { it.second < handleReach }.minByOrNull { it.second }?.first
                        var moved = false
                        var pinched = false
                        var edgeAt: Long? = null
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.size >= 2) {
                                pinched = true
                                val zoom = event.calculateZoom()
                                if (zoom != 1f && zoom > 0f) vm.zoomCut(1f / zoom)
                                event.changes.forEach { it.consume() }
                                continue
                            }
                            val ch = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) break
                            if (pinched) { ch.consume(); continue }
                            val dx = ch.position.x - down.position.x
                            if (!moved && abs(dx) > slop) moved = true
                            if (moved) {
                                if (edge != null) {
                                    val at = (from0 + ch.position.x * msPerPx).roundToLong().coerceIn(0L, s0.durationMs)
                                    vm.setCutEdge(edge, at)
                                    edgeAt = at
                                } else {
                                    vm.scrubCut((s0.positionMs - dx * msPerPx).roundToLong())
                                }
                                ch.consume()
                            }
                            if (ch.positionChange() != Offset.Zero) ch.consume()
                        }
                        when {
                            pinched -> Unit
                            edgeAt != null -> vm.scrubCut(state.let { if (edge == true) it.rangeStartMs else it.rangeEndMs } ?: edgeAt)
                            !moved -> vm.scrubCut((from0 + down.position.x * msPerPx).roundToLong())
                        }
                    }
                },
        ) {
            val w = size.width
            val h = size.height
            val span = ui.cutSpanMs.coerceAtLeast(1L)
            val from = ui.positionMs - span / 2
            val to = from + span
            val msPerPx = span / w
            fun x(ms: Long) = (ms - from) / msPerPx
            val labelBand = 14.dp.toPx()
            val waveTop = labelBand + 4.dp.toPx()
            val waveBottom = h - 6.dp.toPx()
            val mid = (waveTop + waveBottom) / 2
            val half = (waveBottom - waveTop) / 2

            // Outside the video: darker.
            if (from < 0) drawRect(Color.Black.copy(alpha = 0.55f), Offset.Zero, Size(x(0).coerceIn(0f, w), h))
            if (to > ui.durationMs) {
                val ex = x(ui.durationMs).coerceIn(0f, w)
                drawRect(Color.Black.copy(alpha = 0.55f), Offset(ex, 0f), Size(w - ex, h))
            }

            // Time marks.
            val step = tickStep(span)
            var tick = (maxOf(0L, from) / step) * step
            while (tick <= minOf(to, ui.durationMs)) {
                if (tick >= from) {
                    val tx = x(tick)
                    drawLine(Color.White.copy(alpha = 0.18f), Offset(tx, labelBand), Offset(tx, h), strokeWidth = 1f)
                    val label = if (step < 1_000L) Formatting.precise(tick) else Formatting.time(tick)
                    // Measured first: drawing text that starts past the right edge throws.
                    val layout = measurer.measure(label, labelStyle)
                    val lx = tx + 3f
                    if (lx >= 0f && lx + layout.size.width <= w) drawText(layout, topLeft = Offset(lx, 0f))
                }
                tick += step
            }

            // The sound wave.
            val buckets = (w / 3f).toInt().coerceAtLeast(1)
            val levels = RazorMath.wave(ui.timeline, wave, EditorViewModel.WAVE_WINDOW_MS, from, to, buckets)
            val bw = w / buckets
            levels.forEachIndexed { k, v ->
                val bh = (v * half).coerceAtLeast(1f)
                drawLine(
                    RpColors.Electric.copy(alpha = 0.85f),
                    Offset(k * bw + bw / 2, mid - bh),
                    Offset(k * bw + bw / 2, mid + bh),
                    strokeWidth = (bw * 0.7f).coerceAtLeast(1f),
                )
            }

            // Where one clip ends and the next starts.
            var start = 0L
            ui.timeline.clips.forEach { c ->
                start += c.outputMs
                if (start in from..to && start < ui.durationMs) {
                    drawLine(Color(0xFFFFC94D), Offset(x(start), labelBand), Offset(x(start), h), strokeWidth = 2f)
                }
            }

            // The part to delete, with its two edges.
            val a = ui.rangeStartMs
            val b = ui.rangeEndMs
            if (a != null && b != null) {
                val l = x(minOf(a, b)).coerceIn(-2f, w + 2f)
                val r = x(maxOf(a, b)).coerceIn(-2f, w + 2f)
                drawRect(RpColors.Magenta.copy(alpha = 0.30f), Offset(l, labelBand), Size(r - l, h - labelBand))
            }
            listOfNotNull(a?.let { it to true }, b?.let { it to false }).forEach { (ms, isStart) ->
                val ex = x(ms)
                if (ex in -20f..w + 20f) {
                    drawLine(RpColors.Magenta, Offset(ex, labelBand), Offset(ex, h), strokeWidth = 3f)
                    // A knob to grab, pointing into the part.
                    val k = 9.dp.toPx()
                    val p = Path().apply {
                        moveTo(ex, h - 2 * k)
                        lineTo(if (isStart) ex + k else ex - k, h - k)
                        lineTo(ex, h)
                        close()
                    }
                    drawPath(p, RpColors.Magenta)
                    val mark = measurer.measure(if (isStart) "[" else "]", edgeStyle)
                    val mx = if (isStart) ex + 3f else ex - 3f - mark.size.width
                    if (mx >= 0f && mx + mark.size.width <= w) drawText(mark, topLeft = Offset(mx, labelBand))
                }
            }

            // The playhead, always in the middle.
            drawLine(Color.White, Offset(w / 2, 0f), Offset(w / 2, h), strokeWidth = 2.5f)
            drawRoundRect(Color.White, Offset(w / 2 - 5f, 0f), Size(10f, 8f), CornerRadius(2f))
        }
    }
}

/** Controls of the razor: frame steps, the two edges, delete with ripple, listen first. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CutPanel(vm: EditorViewModel, ui: EditorUiState) {
    val fps = remember(ui.positionMs, ui.timeline) { vm.fpsAt(ui.positionMs) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.cut_title), style = MaterialTheme.typography.titleSmall, color = RpColors.Magenta)
        Hint(stringResource(R.string.cut_hint))
        Text(
            stringResource(R.string.cut_now, Formatting.precise(ui.positionMs), String.format(Locale.US, "%.0f", fps)),
            style = MaterialTheme.typography.bodyMedium,
        )
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { vm.scrubCut(ui.positionMs - 1_000) }) { Text(stringResource(R.string.cut_back_sec)) }
                OutlinedButton(onClick = { vm.stepFrames(-1) }, modifier = Modifier.testTag("cutFrameBack")) { Text(stringResource(R.string.cut_back_frame)) }
                OutlinedButton(onClick = { vm.stepFrames(1) }, modifier = Modifier.testTag("cutFrameFwd")) { Text(stringResource(R.string.cut_fwd_frame)) }
                OutlinedButton(onClick = { vm.scrubCut(ui.positionMs + 1_000) }, modifier = Modifier.testTag("cutFwdSec")) { Text(stringResource(R.string.cut_fwd_sec)) }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Button(
                onClick = { vm.setCutEdge(true, ui.positionMs) },
                colors = ButtonDefaults.buttonColors(containerColor = RpColors.Magenta),
                modifier = Modifier.testTag("cutStartHere"),
            ) { Text(stringResource(R.string.cut_start_here)) }
            Button(
                onClick = { vm.setCutEdge(false, ui.positionMs) },
                colors = ButtonDefaults.buttonColors(containerColor = RpColors.Magenta),
                modifier = Modifier.testTag("cutEndHere"),
            ) { Text(stringResource(R.string.cut_end_here)) }
        }
        ui.rangeStartMs?.let { EdgeRow(vm, true, stringResource(R.string.cut_start, Formatting.precise(it)), it) }
        ui.rangeEndMs?.let { EdgeRow(vm, false, stringResource(R.string.cut_end, Formatting.precise(it)), it) }
        val a = ui.rangeStartMs
        val b = ui.rangeEndMs
        if (a != null && b != null) {
            val len = abs(b - a)
            Text(stringResource(R.string.cut_length, secs(len)), style = MaterialTheme.typography.bodyMedium, color = RpColors.Magenta)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(onClick = vm::deleteRange, enabled = len >= RazorMath.MIN_CUT_MS, modifier = Modifier.testTag("cutDelete")) {
                    Text(stringResource(R.string.cut_delete))
                }
                if (ui.cutPreview != null) {
                    OutlinedButton(onClick = { vm.pause(); vm.stopCutPreview() }) { Text(stringResource(R.string.cut_stop)) }
                } else {
                    OutlinedButton(onClick = vm::previewCut, enabled = len >= RazorMath.MIN_CUT_MS) { Text(stringResource(R.string.cut_listen)) }
                }
                TextButton(onClick = vm::clearRange) { Text(stringResource(R.string.range_clear)) }
            }
        } else if (a != null || b != null) {
            Hint(stringResource(R.string.cut_need_other))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(onClick = vm::splitAtPlayhead) { Text(stringResource(R.string.cut_split)) }
            IconButton(onClick = { vm.zoomCut(2f) }) { Icon(Icons.Filled.ZoomOut, contentDescription = stringResource(R.string.cut_zoom_out)) }
            Text(stringResource(R.string.cut_zoom, secs(ui.cutSpanMs).trimEnd('0').trimEnd('.')), style = MaterialTheme.typography.bodySmall)
            IconButton(onClick = { vm.zoomCut(0.5f) }) { Icon(Icons.Filled.ZoomIn, contentDescription = stringResource(R.string.cut_zoom_in)) }
        }
        Hint(stringResource(R.string.cut_undo_hint))
    }
}

@Composable
private fun EdgeRow(vm: EditorViewModel, start: Boolean, label: String, ms: Long) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(RpColors.Magenta.copy(alpha = 0.08f), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row {
                TextButton(onClick = { vm.nudgeCutEdge(start, -1) }) { Text(stringResource(R.string.cut_back_frame)) }
                TextButton(onClick = { vm.nudgeCutEdge(start, 1) }) { Text(stringResource(R.string.cut_fwd_frame)) }
            }
        }
        TextButton(onClick = { vm.scrubCut(ms) }) { Text(stringResource(R.string.cut_go)) }
    }
}
