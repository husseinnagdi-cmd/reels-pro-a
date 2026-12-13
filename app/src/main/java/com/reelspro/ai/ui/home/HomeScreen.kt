package com.reelspro.ai.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.SportsSoccer
import com.reelspro.ai.ui.MomentsKind
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reelspro.ai.R
import com.reelspro.ai.data.ProjectEntity
import com.reelspro.ai.data.editState
import com.reelspro.ai.ui.common.ProjectThumb
import com.reelspro.ai.ui.editor.START_COLOR
import com.reelspro.ai.ui.editor.START_CAPTIONS
import com.reelspro.ai.ui.editor.START_EFFECTS
import com.reelspro.ai.ui.editor.START_MUSIC
import com.reelspro.ai.ui.editor.START_SILENCE
import com.reelspro.ai.ui.editor.START_SPLIT
import com.reelspro.ai.ui.editor.START_TEXT
import com.reelspro.ai.ui.common.aspectLabel
import com.reelspro.ai.ui.theme.RpColors
import com.reelspro.core.Formatting

private data class Feature(
    val titleRes: Int,
    val icon: ImageVector,
    /** Phase in which the tool ships; null when it already works. */
    val phase: Int?,
    val onClick: (() -> Unit)? = null,
    val subtitle: String? = null,
)

@OptIn(ExperimentalTextApi::class)
@Composable
fun HomeScreen(
    projects: List<ProjectEntity>,
    onNewProject: () -> Unit,
    onStartWith: (String) -> Unit,
    onFindMoments: (String) -> Unit,
    onMakeCover: () -> Unit,
    onTemplates: () -> Unit,
    onOpenProject: (Long) -> Unit,
    onOpenProjects: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    // Tools that work today: each one picks videos and opens the editor on that tool.
    val tools = listOf(
        Feature(R.string.feature_auto_reels, Icons.Filled.AutoAwesome, phase = null,
            onClick = { onFindMoments(MomentsKind.REEL) }, subtitle = stringResource(R.string.feature_auto_reels_desc)),
        Feature(R.string.feature_highlights, Icons.Filled.ContentCut, phase = null,
            onClick = { onFindMoments(MomentsKind.MOMENTS) }, subtitle = stringResource(R.string.feature_highlights_desc)),
        Feature(R.string.feature_football, Icons.Filled.SportsSoccer, phase = null,
            onClick = { onFindMoments(MomentsKind.FOOTBALL) }, subtitle = stringResource(R.string.feature_football_desc)),
        Feature(R.string.feature_split, Icons.Filled.ViewAgenda, phase = null,
            onClick = { onStartWith(START_SPLIT) }, subtitle = stringResource(R.string.feature_split_desc)),
        Feature(R.string.feature_captions, Icons.Filled.Subtitles, phase = null,
            onClick = { onStartWith(START_CAPTIONS) }, subtitle = stringResource(R.string.feature_captions_desc)),
        Feature(R.string.feature_silence, Icons.AutoMirrored.Filled.VolumeOff, phase = null,
            onClick = { onStartWith(START_SILENCE) }, subtitle = stringResource(R.string.feature_silence_desc)),
        Feature(R.string.feature_music, Icons.Filled.MusicNote, phase = null,
            onClick = { onStartWith(START_MUSIC) }, subtitle = stringResource(R.string.feature_music_desc)),
        Feature(R.string.feature_text, Icons.Filled.TextFields, phase = null,
            onClick = { onStartWith(START_TEXT) }, subtitle = stringResource(R.string.feature_text_desc)),
        Feature(R.string.feature_effects, Icons.Filled.Movie, phase = null,
            onClick = { onStartWith(START_EFFECTS) }, subtitle = stringResource(R.string.feature_effects_desc)),
        Feature(R.string.feature_filters, Icons.Filled.Palette, phase = null,
            onClick = { onStartWith(START_COLOR) }, subtitle = stringResource(R.string.feature_filters_desc)),
        Feature(R.string.feature_templates, Icons.Filled.Dashboard, phase = null, onClick = onTemplates,
            subtitle = stringResource(R.string.feature_templates_desc)),
        Feature(R.string.feature_thumbnail, Icons.Filled.Image, phase = null, onClick = onMakeCover,
            subtitle = stringResource(R.string.feature_thumbnail_desc)),
        Feature(R.string.feature_projects, Icons.Filled.FolderOpen, phase = null, onClick = onOpenProjects,
            subtitle = stringResource(R.string.projects_count, projects.size)),
    )
    val recent = projects.take(3)

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 160.dp),
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.app_name),
                        style = TextStyle(
                            brush = RpColors.brandGradient,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Black,
                        ),
                    )
                    Text(
                        stringResource(R.string.home_tagline),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.settings_title))
                }
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            NewProjectCard(onNewProject)
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(stringResource(R.string.home_tools), style = MaterialTheme.typography.titleMedium)
        }
        items(tools) { feature -> FeatureCard(feature) }

        if (recent.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.home_recent),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onOpenProjects) { Text(stringResource(R.string.home_see_all)) }
                }
            }
            items(recent, key = { it.id }, span = { GridItemSpan(maxLineSpan) }) { project ->
                RecentRow(project, onClick = { onOpenProject(project.id) })
            }
        }
    }
}

@Composable
private fun NewProjectCard(onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(RpColors.brandGradient)
            .clickable(onClick = onClick)
            .padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.2f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(32.dp))
        }
        Spacer(Modifier.size(16.dp))
        Column {
            Text(
                stringResource(R.string.home_new_project),
                color = Color.White,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                stringResource(R.string.home_new_project_desc),
                color = Color.White.copy(alpha = 0.85f),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun FeatureCard(feature: Feature) {
    val enabled = feature.onClick != null
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 118.dp)
            .clip(shape)
            .background(RpColors.Surface)
            .border(1.dp, if (enabled) RpColors.Purple else RpColors.Outline, shape)
            .then(if (enabled) Modifier.clickable { feature.onClick?.invoke() } else Modifier)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            feature.icon,
            contentDescription = null,
            tint = if (enabled) RpColors.Electric else RpColors.TextSecondary,
            modifier = Modifier.alpha(if (enabled) 1f else 0.6f),
        )
        Text(
            stringResource(feature.titleRes),
            style = MaterialTheme.typography.titleSmall,
            color = if (enabled) RpColors.TextPrimary else RpColors.TextSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val badge = feature.phase?.let { stringResource(R.string.feature_phase_badge, it) }
        when {
            badge != null -> Text(
                badge,
                style = MaterialTheme.typography.labelSmall,
                color = RpColors.Magenta,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(RpColors.Magenta.copy(alpha = 0.12f))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
            feature.subtitle != null -> Text(
                feature.subtitle,
                style = MaterialTheme.typography.labelMedium,
                color = RpColors.Electric,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RecentRow(project: ProjectEntity, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(RpColors.Surface)
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProjectThumb(project.thumbnailPath, Modifier.size(width = 64.dp, height = 64.dp))
        Spacer(Modifier.size(12.dp))
        Column(Modifier.weight(1f)) {
            Text(project.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(
                "${Formatting.time(project.trimEndMs - project.trimStartMs)} · ${aspectLabel(project.editState.aspect)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
