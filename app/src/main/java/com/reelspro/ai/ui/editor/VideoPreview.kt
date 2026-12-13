package com.reelspro.ai.ui.editor

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import com.reelspro.ai.media.OverlayRenderer
import com.reelspro.ai.ui.theme.RpColors
import com.reelspro.core.Clip
import com.reelspro.core.ClipFx
import com.reelspro.core.ColorMath
import com.reelspro.core.DrawKind
import com.reelspro.core.EffectMath
import com.reelspro.core.FrameMath
import com.reelspro.core.FrameMode
import com.reelspro.core.LogoItem
import com.reelspro.core.OverlayMath
import com.reelspro.core.SplitMath
import com.reelspro.core.TextItem
import com.reelspro.core.Timeline
import com.reelspro.core.VideoSize
import kotlin.math.roundToInt

/**
 * Live preview of the output frame. Framing uses the same math as the exporter, texts and the logo
 * are the same bitmaps drawn at the preview size, and colors use the same matrix.
 */
@Composable
fun VideoPreview(
    player: Player,
    timeline: Timeline,
    source: VideoSize,
    clip: Clip?,
    image: ImageBitmap?,
    positionMs: Long,
    selectedTextId: String?,
    showOverlays: Boolean,
    onSelectText: (String?) -> Unit,
    onMoveText: (id: String, x: Float, y: Float) -> Unit,
    onMoveTextEnd: () -> Unit,
    modifier: Modifier = Modifier,
    lowerPlayer: Player? = null,
    lowerClip: Clip? = null,
    drawKind: DrawKind? = null,
    selectedDrawingId: String? = null,
    onDraw: (x1: Float, y1: Float, x2: Float, y2: Float) -> Unit = { _, _, _, _ -> },
) {
    val ratio = timeline.ratio
    val colorMatrix = remember(timeline.color) {
        if (timeline.color.isIdentity) null else ColorMath.transformFor(timeline.color).toAndroidColorMatrix()
    }
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val maxW = constraints.maxWidth.toFloat()
        val maxH = if (constraints.hasBoundedHeight) constraints.maxHeight.toFloat() else maxW * 16f / 9f
        val (frameW, frameH) = FrameMath.fitFrame(maxW, maxH, ratio)
        if (frameW >= 1f && frameH >= 1f) {
            val split = timeline.split
            val pan = clip?.let { c ->
                timeline.locate(positionMs)?.takeIf { timeline.clips[it.index].id == c.id }
                    ?.let { c.panAt(it.sourceMs, if (split.enabled) split.topPan else timeline.pan) }
            } ?: if (split.enabled) split.topPan else timeline.pan
            val density = LocalDensity.current
            // Same rounding as the export, scaled to the preview.
            val topH = if (split.enabled) frameH * SplitMath.topHeight(1920, split.divider) / 1920f else frameH
            val drawTop = if (split.enabled) topH else 0f
            // Pixel positions inside the frame are absolute, also in the Arabic (RTL) layout.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Box(
                Modifier
                    .size(with(density) { frameW.toDp() }, with(density) { frameH.toDp() })
                    .clipToBounds()
                    .background(Color.Black)
                    .pointerInput(Unit) { detectTapGestures { onSelectText(null) } }
            ) {
                // Transitions, Ken Burns and zoom: the same numbers the export uses.
                val fx = if (showOverlays) EffectMath.at(timeline, positionMs) else ClipFx(scale = clip?.zoom ?: 1f)
                Box(
                    Modifier
                        .size(with(density) { frameW.toDp() }, with(density) { topH.toDp() })
                        .clipToBounds()
                ) {
                    PlayerLayer(
                        player = player,
                        areaW = frameW,
                        areaH = topH,
                        source = source,
                        mode = if (split.enabled) FrameMode.CROP else timeline.mode,
                        pan = pan,
                        scale = fx.scale * (if (split.enabled) split.topZoom else 1f),
                        rotation = clip?.rotation ?: 0,
                        colorMatrix = colorMatrix,
                        image = if (clip?.isImage == true) image else null,
                    )
                    if (fx.fade > 0f) {
                        Box(
                            Modifier
                                .matchParentSize()
                                .background((if (fx.fadeWhite) Color.White else Color.Black).copy(alpha = fx.fade))
                        )
                    }
                }
                if (split.enabled) {
                    val bottomH = frameH - topH
                    Box(
                        Modifier
                            .absoluteOffset { IntOffset(0, topH.roundToInt()) }
                            .size(with(density) { frameW.toDp() }, with(density) { bottomH.toDp() })
                            .clipToBounds()
                    ) {
                        if (lowerPlayer != null && lowerClip != null) {
                            PlayerLayer(
                                player = lowerPlayer,
                                areaW = frameW,
                                areaH = bottomH,
                                source = lowerClip.source,
                                mode = FrameMode.CROP,
                                pan = split.bottomPan,
                                scale = lowerClip.zoom * split.bottomZoom,
                                rotation = lowerClip.rotation,
                                colorMatrix = colorMatrix,
                                image = null,
                            )
                        }
                    }
                }
                if (showOverlays) {
                    DrawingsLayer(timeline, positionMs, selectedDrawingId, frameW, frameH, drawTop)
                    timeline.logo?.let { LogoLayer(it, frameW, frameH) }
                    if (drawKind == null) {
                        timeline.texts.filter { it.isVisibleAt(positionMs) || it.id == selectedTextId }.forEach { item ->
                            TextLayer(
                                item = item,
                                frameW = frameW,
                                frameH = frameH,
                                selected = item.id == selectedTextId,
                                dimmed = !item.isVisibleAt(positionMs),
                                onSelect = { onSelectText(item.id) },
                                onMove = { x, y -> onMoveText(item.id, x, y) },
                                onMoveEnd = onMoveTextEnd,
                            )
                        }
                    }
                }
                if (drawKind != null) DrawPad(drawKind, frameW, frameH, drawTop, onDraw)
            }
            }
        }
    }
}

/** One video (or photo) framed inside an area of [areaW] x [areaH] preview pixels. */
@Composable
private fun PlayerLayer(
    player: Player,
    areaW: Float,
    areaH: Float,
    source: VideoSize,
    mode: FrameMode,
    pan: Float,
    scale: Float,
    rotation: Int,
    colorMatrix: FloatArray?,
    image: ImageBitmap?,
) {
    val density = LocalDensity.current
    val rect = FrameMath.contentRect(areaW, areaH, source, mode, pan)
    val swap = rotation % 180 == 90
    val viewW = (if (swap) rect.height else rect.width).roundToInt().coerceAtLeast(1)
    val viewH = (if (swap) rect.width else rect.height).roundToInt().coerceAtLeast(1)
    val left = (rect.x + rect.width / 2f - viewW / 2f).roundToInt()
    val top = (rect.y + rect.height / 2f - viewH / 2f).roundToInt()
    val place = Modifier
        .layout { measurable, _ ->
            val placeable = measurable.measure(Constraints.fixed(viewW, viewH))
            layout(areaW.roundToInt(), areaH.roundToInt()) {
                // Absolute placement (not mirrored in RTL): x is in video pixels.
                placeable.place(left, top)
            }
        }
        .graphicsLayer { rotationZ = rotation.toFloat() }
    Box(
        Modifier
            .size(with(density) { areaW.toDp() }, with(density) { areaH.toDp() })
            .graphicsLayer { scaleX = scale; scaleY = scale }
    ) {
        AndroidView(
            factory = { ctx -> TextureView(ctx).also { player.setVideoTextureView(it) } },
            update = { view ->
                // Same color matrix as the export, applied by the GPU when the frame is drawn.
                view.setLayerPaint(colorMatrix?.let { m -> Paint().apply { colorFilter = ColorMatrixColorFilter(ColorMatrix(m)) } })
            },
            onRelease = { view -> player.clearVideoTextureView(view) },
            modifier = place,
        )
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                colorFilter = colorMatrix?.let { ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix(it)) },
                modifier = place,
            )
        }
    }
}

/** Tactics drawings, drawn with the same code as the export at the preview size. */
@Composable
private fun DrawingsLayer(timeline: Timeline, positionMs: Long, selectedId: String?, frameW: Float, frameH: Float, areaTop: Float) {
    val shown = timeline.drawings.filter { it.isVisibleAt(positionMs) || it.id == selectedId }
    if (shown.isEmpty()) return
    val stroke = OverlayRenderer.strokeFor(frameW.roundToInt())
    val areaH = frameH - areaTop
    Canvas(Modifier.fillMaxSize()) {
        drawIntoCanvas { c ->
            shown.forEach { d ->
                val n = c.nativeCanvas
                val dim = !d.isVisibleAt(positionMs)
                if (dim) n.saveLayerAlpha(0f, 0f, size.width, size.height, 110)
                OverlayRenderer.drawShape(
                    n, d.kind,
                    d.x1 * frameW, areaTop + d.y1 * areaH, d.x2 * frameW, areaTop + d.y2 * areaH,
                    stroke, d.color,
                )
                if (dim) n.restore()
            }
        }
    }
}

/** While a drawing tool is picked: a drag on the drawing area draws the shape. */
@Composable
private fun DrawPad(kind: DrawKind, frameW: Float, frameH: Float, areaTop: Float, onDraw: (Float, Float, Float, Float) -> Unit) {
    val density = LocalDensity.current
    val areaH = frameH - areaTop
    var start by remember { mutableStateOf<Offset?>(null) }
    var end by remember { mutableStateOf<Offset?>(null) }
    val draw by rememberUpdatedState(onDraw)
    val stroke = OverlayRenderer.strokeFor(frameW.roundToInt())
    Box(
        Modifier
            .absoluteOffset { IntOffset(0, areaTop.roundToInt()) }
            .size(with(density) { frameW.toDp() }, with(density) { areaH.toDp() })
            .border(1.dp, RpColors.Electric.copy(alpha = 0.6f))
            .pointerInput(kind) {
                detectDragGestures(
                    onDragStart = { p -> start = p; end = p },
                    onDragEnd = {
                        val s = start; val e = end
                        if (s != null && e != null) draw(s.x / frameW, s.y / areaH, e.x / frameW, e.y / areaH)
                        start = null; end = null
                    },
                    onDragCancel = { start = null; end = null },
                ) { change, drag ->
                    change.consume()
                    end = (end ?: change.position) + drag
                }
            }
    ) {
        val s = start; val e = end
        if (s != null && e != null) {
            Canvas(Modifier.fillMaxSize()) {
                drawIntoCanvas { c -> OverlayRenderer.drawShape(c.nativeCanvas, kind, s.x, s.y, e.x, e.y, stroke, com.reelspro.core.Drawing.YELLOW) }
            }
        }
    }
}

@Composable
private fun TextLayer(
    item: TextItem,
    frameW: Float,
    frameH: Float,
    selected: Boolean,
    dimmed: Boolean,
    onSelect: () -> Unit,
    onMove: (Float, Float) -> Unit,
    onMoveEnd: () -> Unit,
) {
    val w = frameW.roundToInt()
    val h = frameH.roundToInt()
    val bitmap = remember(item.text, item.size, item.color, item.background, item.bold, w, h) {
        OverlayRenderer.renderText(item, w, h).asImageBitmap()
    }
    val current by rememberUpdatedState(item)
    val move by rememberUpdatedState(onMove)
    val density = LocalDensity.current
    val left = (item.x * frameW - bitmap.width / 2f).roundToInt()
    val top = (item.y * frameH - bitmap.height / 2f).roundToInt()
    Image(
        bitmap = bitmap,
        contentDescription = item.text,
        modifier = Modifier
            .absoluteOffset { IntOffset(left, top) }
            .size(with(density) { bitmap.width.toDp() }, with(density) { bitmap.height.toDp() })
            .alpha(if (dimmed) 0.45f else 1f)
            .then(if (selected) Modifier.border(1.5.dp, RpColors.Electric) else Modifier)
            .pointerInput(item.id) { detectTapGestures { onSelect() } }
            .pointerInput(item.id) {
                detectDragGestures(
                    onDragStart = { onSelect() },
                    onDragEnd = onMoveEnd,
                    onDragCancel = onMoveEnd,
                ) { change, drag ->
                    change.consume()
                    val nx = (current.x + drag.x / frameW).coerceIn(0f, 1f)
                    val ny = (current.y + drag.y / frameH).coerceIn(0f, 1f)
                    move(nx, ny)
                }
            },
    )
}

@Composable
private fun LogoLayer(logo: LogoItem, frameW: Float, frameH: Float) {
    val (lw, lh) = OverlayMath.logoSizePx(logo, frameW)
    val bitmap = remember(logo.path, lw.roundToInt(), lh.roundToInt()) {
        OverlayRenderer.loadLogo(logo.path, lw.roundToInt(), lh.roundToInt())?.asImageBitmap()
    } ?: return
    val (cx, cy) = OverlayMath.logoCenter(logo, frameW, frameH)
    val density = LocalDensity.current
    Image(
        bitmap = bitmap,
        contentDescription = null,
        modifier = Modifier
            .absoluteOffset { IntOffset((cx * frameW - lw / 2f).roundToInt(), (cy * frameH - lh / 2f).roundToInt()) }
            .size(with(density) { lw.toDp() }, with(density) { lh.toDp() })
            .alpha(logo.opacity.coerceIn(0f, 1f)),
    )
}
