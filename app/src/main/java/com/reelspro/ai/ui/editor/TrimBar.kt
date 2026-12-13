package com.reelspro.ai.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.reelspro.ai.ui.theme.RpColors
import kotlin.math.abs

private enum class DragTarget { SEEK, START, END }

/**
 * Filmstrip trim bar: purple handles set the start/end, anywhere else moves the playhead.
 * Always laid out left-to-right (time flows left to right even in Arabic UI).
 */
@Composable
fun TrimBar(
    durationMs: Long,
    startMs: Long,
    endMs: Long,
    positionMs: Long,
    thumbnails: List<ImageBitmap>,
    onTrimChange: (start: Long, end: Long, movedStart: Boolean) -> Unit,
    onTrimCommit: () -> Unit,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val start by rememberUpdatedState(startMs)
    val end by rememberUpdatedState(endMs)
    val duration by rememberUpdatedState(durationMs)
    val trimChange by rememberUpdatedState(onTrimChange)
    val trimCommit by rememberUpdatedState(onTrimCommit)
    val seek by rememberUpdatedState(onSeek)
    val handleTouchPx = with(LocalDensity.current) { 28.dp.toPx() }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(
            modifier
                .fillMaxWidth()
                .height(64.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(RpColors.SurfaceHighest)
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        seek((offset.x / w * duration).toLong())
                    }
                }
                .pointerInput(Unit) {
                    var target = DragTarget.SEEK
                    fun xToMs(x: Float): Long {
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        return (x.coerceIn(0f, w) / w * duration).toLong()
                    }
                    detectDragGestures(
                        onDragStart = { offset ->
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val d = duration.coerceAtLeast(1L).toFloat()
                            val sx = start / d * w
                            val ex = end / d * w
                            val ds = abs(offset.x - sx)
                            val de = abs(offset.x - ex)
                            target = when {
                                ds <= handleTouchPx && ds <= de -> DragTarget.START
                                de <= handleTouchPx -> DragTarget.END
                                else -> DragTarget.SEEK
                            }
                            if (target == DragTarget.SEEK) seek(xToMs(offset.x))
                        },
                        onDragEnd = { if (target != DragTarget.SEEK) trimCommit() },
                        onDragCancel = { if (target != DragTarget.SEEK) trimCommit() },
                        onDrag = { change, _ ->
                            change.consume()
                            val ms = xToMs(change.position.x)
                            when (target) {
                                DragTarget.START -> trimChange(ms, end, true)
                                DragTarget.END -> trimChange(start, ms, false)
                                DragTarget.SEEK -> seek(ms)
                            }
                        },
                    )
                }
        ) {
            Row(Modifier.fillMaxSize()) {
                thumbnails.forEach { frame ->
                    Image(
                        bitmap = frame,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }
            }
            Canvas(Modifier.fillMaxSize()) {
                val d = durationMs.coerceAtLeast(1L).toFloat()
                val w = size.width
                val h = size.height
                val sx = startMs / d * w
                val ex = endMs / d * w
                val px = (positionMs / d * w).coerceIn(0f, w)
                val dim = Color.Black.copy(alpha = 0.62f)
                drawRect(dim, topLeft = Offset.Zero, size = Size(sx, h))
                drawRect(dim, topLeft = Offset(ex, 0f), size = Size((w - ex).coerceAtLeast(0f), h))
                val border = 3.dp.toPx()
                drawRect(RpColors.Purple, topLeft = Offset(sx, 0f), size = Size((ex - sx).coerceAtLeast(0f), border))
                drawRect(RpColors.Purple, topLeft = Offset(sx, h - border), size = Size((ex - sx).coerceAtLeast(0f), border))
                val handleW = 10.dp.toPx()
                val radius = CornerRadius(4.dp.toPx())
                drawRoundRect(RpColors.Purple, topLeft = Offset(sx - handleW / 2f, 0f), size = Size(handleW, h), cornerRadius = radius)
                drawRoundRect(RpColors.Purple, topLeft = Offset(ex - handleW / 2f, 0f), size = Size(handleW, h), cornerRadius = radius)
                val grip = Color.White.copy(alpha = 0.9f)
                val gripH = h * 0.35f
                drawRect(grip, topLeft = Offset(sx - 1f, (h - gripH) / 2f), size = Size(2f, gripH))
                drawRect(grip, topLeft = Offset(ex - 1f, (h - gripH) / 2f), size = Size(2f, gripH))
                drawRect(RpColors.Electric, topLeft = Offset(px - 1.5f, 0f), size = Size(3f, h))
            }
        }
    }
}
