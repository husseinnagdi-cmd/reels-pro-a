package com.reelspro.ai.ui.editor

import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import com.reelspro.core.EditState
import com.reelspro.core.FrameMath
import com.reelspro.core.VideoSize
import kotlin.math.roundToInt

/**
 * Live preview of the output frame. Uses the same math as the exporter (FrameMath),
 * so what is visible here is exactly what ends up in the exported MP4.
 */
@Composable
fun VideoPreview(
    player: Player,
    sourceSize: VideoSize,
    edit: EditState,
    modifier: Modifier = Modifier,
) {
    val ratio = edit.aspect.ratioFor(sourceSize)
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val maxW = constraints.maxWidth.toFloat()
        val maxH = if (constraints.hasBoundedHeight) constraints.maxHeight.toFloat() else maxW * 16f / 9f
        val (frameW, frameH) = FrameMath.fitFrame(maxW, maxH, ratio)
        if (frameW >= 1f && frameH >= 1f) {
            val rect = FrameMath.contentRect(frameW, frameH, sourceSize, edit.mode, edit.pan)
            val density = LocalDensity.current
            Box(
                Modifier
                    .size(with(density) { frameW.toDp() }, with(density) { frameH.toDp() })
                    .clipToBounds()
                    .background(Color.Black)
            ) {
                AndroidView(
                    factory = { ctx -> TextureView(ctx).also { player.setVideoTextureView(it) } },
                    onRelease = { view -> player.clearVideoTextureView(view) },
                    modifier = Modifier.layout { measurable, _ ->
                        val placeable = measurable.measure(
                            Constraints.fixed(
                                rect.width.roundToInt().coerceAtLeast(1),
                                rect.height.roundToInt().coerceAtLeast(1),
                            )
                        )
                        layout(frameW.roundToInt(), frameH.roundToInt()) {
                            // Absolute placement (not mirrored in RTL): x is in video pixels.
                            placeable.place(rect.x.roundToInt(), rect.y.roundToInt())
                        }
                    },
                )
            }
        }
    }
}
