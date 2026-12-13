package com.reelspro.ai.ui.highlights

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.reelspro.ai.R
import com.reelspro.ai.ui.theme.RpColors
import com.reelspro.core.Formatting
import com.reelspro.core.Highlight
import com.reelspro.core.HighlightMath
import com.reelspro.core.HighlightMode

/**
 * Best moments of one video. [autoReel] puts making a reel first (the "Auto reels" tool);
 * otherwise the list of moments comes first ("Extract highlights").
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HighlightsScreen(
    uri: Uri,
    autoReel: Boolean,
    mode: HighlightMode,
    onOpenProject: (Long) -> Unit,
    onBack: () -> Unit,
) {
    val vm: HighlightsViewModel = viewModel(key = "highlights-$uri-$autoReel", factory = HighlightsViewModel.factory(uri, mode))
    val ui by vm.ui.collectAsStateWithLifecycle()
    Scaffold(
        containerColor = Color.Black,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (autoReel) R.string.feature_auto_reels else R.string.feature_highlights)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Black),
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (ui.phase) {
                HighlightsPhase.ANALYZING -> Analyzing(ui.progress)
                HighlightsPhase.FAILED -> Text(
                    stringResource(R.string.highlights_failed),
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                )
                HighlightsPhase.READY -> Results(vm, ui, autoReel, onOpenProject)
            }
            if (ui.creating) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        }
    }
}

@Composable
private fun Analyzing(progress: Float) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(if (progress < 0.33f) R.string.highlights_listening else R.string.highlights_watching),
            style = MaterialTheme.typography.titleMedium,
        )
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        Text("${(progress * 100).toInt()}%", color = RpColors.Electric)
        Text(
            stringResource(R.string.highlights_private),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Results(vm: HighlightsViewModel, ui: HighlightsUi, autoReel: Boolean, onOpenProject: (Long) -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(stringResource(R.string.highlights_mode), style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HighlightMode.entries.forEach { m ->
                    FilterChip(
                        selected = ui.mode == m,
                        onClick = { vm.setMode(m) },
                        label = {
                            Text(stringResource(when (m) {
                                HighlightMode.GENERAL -> R.string.highlights_mode_general
                                HighlightMode.FOOTBALL -> R.string.highlights_mode_football
                                HighlightMode.TALK -> R.string.highlights_mode_talk
                            }))
                        },
                    )
                }
            }
        }
        item { ReelCard(vm, ui, primary = autoReel, onOpenProject) }
        item {
            Text(
                stringResource(R.string.highlights_found, ui.highlights.size),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        if (ui.highlights.isEmpty()) {
            item { Text(stringResource(R.string.highlights_none)) }
        }
        items(ui.highlights, key = { it.startMs }) { h ->
            HighlightRow(h, ui) { vm.createFromHighlight(h, onOpenProject) }
        }
    }
}

@Composable
private fun ReelCard(vm: HighlightsViewModel, ui: HighlightsUi, primary: Boolean, onOpenProject: (Long) -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(if (primary) RpColors.Purple.copy(alpha = 0.18f) else RpColors.Surface)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.highlights_reel_title), style = MaterialTheme.typography.titleMedium, color = RpColors.Electric)
        Text(stringResource(R.string.highlights_reel_desc), style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            HighlightsViewModel.REEL_LENGTHS.forEach { ms ->
                FilterChip(
                    selected = ui.reelMs == ms,
                    onClick = { vm.setReelLength(ms) },
                    label = { Text(stringResource(R.string.highlights_seconds, (ms / 1000).toInt())) },
                )
            }
        }
        Button(onClick = { vm.createReel(onOpenProject) }, enabled = ui.highlights.isNotEmpty() && !ui.creating) {
            Text(stringResource(R.string.highlights_make_reel, (ui.reelMs / 1000).toInt()))
        }
    }
}

@Composable
private fun HighlightRow(h: Highlight, ui: HighlightsUi, onOpen: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(RpColors.Surface)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val thumb = ui.thumbs[h.peakMs]
        Box(Modifier.size(width = 96.dp, height = 54.dp).clip(RoundedCornerShape(8.dp)).background(RpColors.SurfaceHigh)) {
            if (thumb != null) Image(thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "${Formatting.time(h.startMs, tenths = false)} – ${Formatting.time(h.endMs, tenths = false)}",
                style = MaterialTheme.typography.titleSmall,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.width(72.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(RpColors.SurfaceHigh)) {
                    Box(Modifier.fillMaxWidth(h.score.coerceIn(0.05f, 1f)).height(6.dp).background(RpColors.Electric))
                }
                Text(
                    stringResource(R.string.highlights_score, HighlightMath.percent(h.score)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        OutlinedButton(onClick = onOpen) { Text(stringResource(R.string.highlights_open)) }
    }
}
