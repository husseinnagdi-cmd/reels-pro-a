package com.reelspro.ai.ui.cover

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.reelspro.ai.R
import com.reelspro.ai.ui.theme.RpColors
import com.reelspro.core.CoverShape
import com.reelspro.core.CoverStyle
import com.reelspro.core.Formatting

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CoverScreen(uri: Uri, onBack: () -> Unit) {
    val vm: CoverViewModel = viewModel(key = "cover-$uri", factory = CoverViewModel.factory(uri))
    val ui by vm.ui.collectAsStateWithLifecycle()
    Scaffold(
        containerColor = Color.Black,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.feature_thumbnail)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Black),
            )
        },
    ) { pad ->
        when (ui.phase) {
            CoverPhase.LOADING -> Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            CoverPhase.FAILED -> Box(Modifier.fillMaxSize().padding(pad).padding(24.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.cover_failed))
            }
            CoverPhase.READY -> Column(
                Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.fillMaxWidth().heightIn(max = 420.dp), contentAlignment = Alignment.Center) {
                    ui.preview?.let {
                        Image(it, contentDescription = stringResource(R.string.cover_preview),
                            modifier = Modifier.heightIn(max = 420.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Fit)
                    } ?: CircularProgressIndicator()
                }
                if (ui.suggestions.isNotEmpty()) {
                    Text(stringResource(R.string.cover_suggested), style = MaterialTheme.typography.titleSmall)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(ui.suggestions, key = { it.first }) { (ms, thumb) ->
                            val selected = ms == ui.timeMs
                            Image(
                                thumb, contentDescription = Formatting.time(ms),
                                modifier = Modifier.size(96.dp, 54.dp).clip(RoundedCornerShape(8.dp))
                                    .then(if (selected) Modifier.border(2.dp, RpColors.Purple, RoundedCornerShape(8.dp)) else Modifier)
                                    .clickable { vm.pickTime(ms) },
                                contentScale = ContentScale.Crop,
                            )
                        }
                    }
                }
                Text(stringResource(R.string.cover_frame, Formatting.time(ui.timeMs)), style = MaterialTheme.typography.titleSmall)
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Slider(
                        value = ui.timeMs.toFloat(),
                        onValueChange = { vm.pickTime(it.toLong()) },
                        valueRange = 0f..ui.durationMs.toFloat().coerceAtLeast(1f),
                    )
                }
                OutlinedTextField(ui.title, vm::setTitle, label = { Text(stringResource(R.string.cover_title)) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(ui.subtitle, vm::setSubtitle, label = { Text(stringResource(R.string.cover_subtitle)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Text(stringResource(R.string.cover_style), style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CoverStyle.entries.forEach { s ->
                        FilterChip(selected = ui.style == s, onClick = { vm.setStyle(s) }, label = {
                            Text(stringResource(when (s) {
                                CoverStyle.BOTTOM -> R.string.cover_style_bottom
                                CoverStyle.BAND -> R.string.cover_style_band
                                CoverStyle.TOP -> R.string.cover_style_top
                            }))
                        })
                    }
                }
                Text(stringResource(R.string.cover_shape), style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CoverShape.entries.forEach { s ->
                        FilterChip(selected = ui.shape == s, onClick = { vm.setShape(s) }, label = { Text(s.id) })
                    }
                }
                Text(stringResource(R.string.cover_position), style = MaterialTheme.typography.titleSmall)
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Slider(value = ui.center, onValueChange = vm::setCenter)
                }
                Button(onClick = vm::save, enabled = !ui.saving, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    Text(stringResource(if (ui.saving) R.string.cover_saving else R.string.cover_save))
                }
                when (ui.saved) {
                    CoverSaved.SAVED -> Text(stringResource(R.string.cover_saved), color = RpColors.Electric)
                    CoverSaved.FAILED -> Text(stringResource(R.string.cover_save_failed), color = MaterialTheme.colorScheme.error)
                    CoverSaved.NONE -> {}
                }
            }
        }
    }
}
