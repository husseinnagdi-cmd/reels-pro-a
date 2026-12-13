package com.reelspro.ai.ui.editor

import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reelspro.ai.R
import com.reelspro.ai.media.VideoExporter
import com.reelspro.ai.ui.theme.RpColors
import com.reelspro.core.ExportMath
import com.reelspro.core.ExportResolution
import com.reelspro.core.Formatting
import com.reelspro.core.FrameMath
import com.reelspro.core.VideoCodec

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportDialog(
    ui: EditorUiState,
    state: VideoExporter.State,
    onResolution: (ExportResolution) -> Unit,
    onCodec: (VideoCodec) -> Unit,
    onBitrate: (Float) -> Unit,
    onStart: () -> Unit,
    onCancelExport: () -> Unit,
    onDismiss: () -> Unit,
    onShare: (Uri) -> Unit,
    onOpen: (Uri) -> Unit,
) {
    val running = state is VideoExporter.State.Running
    val view = LocalView.current
    DisposableEffect(running) {
        view.keepScreenOn = running
        onDispose { view.keepScreenOn = false }
    }

    Dialog(
        onDismissRequest = { if (!running) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = !running,
            dismissOnClickOutside = !running,
            usePlatformDefaultWidth = false,
        ),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = RpColors.SurfaceHigh,
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 560.dp),
        ) {
            Column(
                Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (state) {
                    is VideoExporter.State.Running -> RunningContent(state, onCancelExport)
                    is VideoExporter.State.Success -> SuccessContent(state, onShare, onOpen, onDismiss)
                    is VideoExporter.State.Failed -> FailedContent(state, onStart, onDismiss)
                    VideoExporter.State.Idle, VideoExporter.State.Cancelled -> SettingsContent(
                        ui = ui,
                        cancelled = state == VideoExporter.State.Cancelled,
                        onResolution = onResolution,
                        onCodec = onCodec,
                        onBitrate = onBitrate,
                        onStart = onStart,
                        onDismiss = onDismiss,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsContent(
    ui: EditorUiState,
    cancelled: Boolean,
    onResolution: (ExportResolution) -> Unit,
    onCodec: (VideoCodec) -> Unit,
    onBitrate: (Float) -> Unit,
    onStart: () -> Unit,
    onDismiss: () -> Unit,
) {
    val settings = ui.exportSettings
    val ratio = ui.edit.aspect.ratioFor(ui.sourceSize)
    val out = FrameMath.outputSize(ratio, settings.resolution.shortSide)
    val estimate = ExportMath.estimateBytes(ui.edit.trimDurationMs, ExportMath.mbpsToBps(settings.bitrateMbps))

    Text(stringResource(R.string.export_title), style = MaterialTheme.typography.titleLarge)
    if (cancelled) {
        Text(stringResource(R.string.export_cancelled), color = MaterialTheme.colorScheme.tertiary)
    }

    Text(stringResource(R.string.export_resolution), style = MaterialTheme.typography.labelLarge)
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ExportResolution.entries.forEach { r ->
                FilterChip(
                    selected = settings.resolution == r,
                    onClick = { onResolution(r) },
                    label = { Text(r.label) },
                )
            }
        }
    }
    Text(
        stringResource(R.string.export_resolution_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Text(stringResource(R.string.export_codec), style = MaterialTheme.typography.labelLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = settings.codec == VideoCodec.H264,
            onClick = { onCodec(VideoCodec.H264) },
            label = { Text("H.264") },
        )
        FilterChip(
            selected = settings.codec == VideoCodec.H265,
            onClick = { onCodec(VideoCodec.H265) },
            enabled = ui.h265Supported,
            label = { Text("H.265 (HEVC)") },
        )
    }
    if (!ui.h265Supported) {
        Text(
            stringResource(R.string.export_codec_h265_unsupported),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    Text(
        stringResource(R.string.export_bitrate, formatMbps(settings.bitrateMbps)),
        style = MaterialTheme.typography.labelLarge,
    )
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Slider(
            value = settings.bitrateMbps,
            onValueChange = onBitrate,
            valueRange = ExportMath.MIN_BITRATE_MBPS..ExportMath.MAX_BITRATE_MBPS,
        )
    }

    Surface(shape = RoundedCornerShape(12.dp), color = RpColors.SurfaceHighest) {
        Column(Modifier.padding(12.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.export_output, out.width, out.height, Formatting.time(ui.edit.trimDurationMs)))
            Text(stringResource(R.string.export_estimate, Formatting.bytes(estimate)), color = RpColors.Electric)
        }
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        Spacer(Modifier.size(8.dp))
        Button(onClick = onStart) { Text(stringResource(R.string.export_start)) }
    }
}

@Composable
private fun RunningContent(state: VideoExporter.State.Running, onCancel: () -> Unit) {
    Text(stringResource(R.string.export_running), style = MaterialTheme.typography.titleLarge)
    val progress = state.progress
    if (progress == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(stringResource(R.string.export_preparing), color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.export_progress, progress), style = MaterialTheme.typography.titleMedium)
            state.etaMs?.let { eta ->
                Text(
                    stringResource(R.string.export_eta, Formatting.time(eta, tenths = false)),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    Text(
        stringResource(R.string.export_keep_open),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.export_cancel))
    }
}

@Composable
private fun SuccessContent(
    state: VideoExporter.State.Success,
    onShare: (Uri) -> Unit,
    onOpen: (Uri) -> Unit,
    onDone: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = RpColors.Electric, modifier = Modifier.size(32.dp))
        Text(stringResource(R.string.export_done_title), style = MaterialTheme.typography.titleLarge)
    }
    Text(
        stringResource(R.string.export_done_body, Formatting.bytes(state.sizeBytes)),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(state.fileName, style = MaterialTheme.typography.bodySmall)
    Spacer(Modifier.height(4.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { onShare(state.uri) }, modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.export_share))
        }
        OutlinedButton(onClick = { onOpen(state.uri) }, modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.export_open))
        }
    }
    TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.export_close))
    }
}

@Composable
private fun FailedContent(state: VideoExporter.State.Failed, onRetry: () -> Unit, onClose: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(32.dp))
        Text(stringResource(R.string.export_failed), style = MaterialTheme.typography.titleLarge)
    }
    SelectionContainer {
        Text(state.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = onClose) { Text(stringResource(R.string.export_close)) }
        Spacer(Modifier.size(8.dp))
        Button(onClick = onRetry) { Text(stringResource(R.string.export_retry)) }
    }
}

private fun formatMbps(value: Float): String =
    if (value % 1f == 0f) value.toInt().toString() else String.format(java.util.Locale.US, "%.1f", value)
