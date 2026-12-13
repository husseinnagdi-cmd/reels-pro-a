package com.reelspro.ai.ui.templates

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatListNumbered
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.Title
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.reelspro.ai.R
import com.reelspro.ai.ReelsApp
import com.reelspro.ai.data.ProjectRepository
import com.reelspro.ai.ui.theme.RpColors
import com.reelspro.core.ReelTemplate
import com.reelspro.core.TemplateMath
import com.reelspro.core.TemplateWords
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TemplatesScreen(onOpenProject: (Long) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val repository = (context.applicationContext as ReelsApp).repository
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf(ReelTemplate.FAST_CUTS) }
    var working by remember { mutableStateOf(false) }
    val tooFew = stringResource(R.string.templates_too_few)
    val failed = stringResource(R.string.error_import)
    val before = stringResource(R.string.templates_before)
    val after = stringResource(R.string.templates_after)

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        working = true
        scope.launch {
            val items = uris.mapNotNull { repository.probeClip(it) }
            val t = TemplateMath.apply(chosen, items, TemplateWords(title.trim(), before, after)) { ProjectRepository.newId() }
            val id = if (t == null) null else repository.createFromTimeline(t, context.getString(R.string.templates_project_name, context.getString(nameOf(chosen))))
            working = false
            when {
                t == null && items.isNotEmpty() -> Toast.makeText(context, tooFew, Toast.LENGTH_LONG).show()
                id == null -> Toast.makeText(context, failed, Toast.LENGTH_LONG).show()
                else -> onOpenProject(id)
            }
        }
    }

    Scaffold(
        containerColor = Color.Black,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.feature_templates)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Black),
            )
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    Text(stringResource(R.string.templates_hint), color = RpColors.TextSecondary)
                }
                item {
                    OutlinedTextField(title, { title = it.take(60) }, label = { Text(stringResource(R.string.templates_title)) },
                        modifier = Modifier.fillMaxWidth(), singleLine = true)
                }
                items(ReelTemplate.entries) { t ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(RpColors.SurfaceHigh)
                            .clickable(enabled = !working) {
                                chosen = t
                                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                            }
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(iconOf(t), contentDescription = null, tint = RpColors.Purple, modifier = Modifier.size(32.dp))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(nameOf(t)), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(descOf(t)), style = MaterialTheme.typography.bodySmall, color = RpColors.TextSecondary)
                        }
                    }
                }
            }
            if (working) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        }
    }
}

private fun nameOf(t: ReelTemplate) = when (t) {
    ReelTemplate.FAST_CUTS -> R.string.template_fast
    ReelTemplate.SLIDESHOW -> R.string.template_slideshow
    ReelTemplate.TITLE_INTRO -> R.string.template_intro
    ReelTemplate.BEFORE_AFTER -> R.string.template_before_after
    ReelTemplate.TOP_LIST -> R.string.template_list
}

private fun descOf(t: ReelTemplate) = when (t) {
    ReelTemplate.FAST_CUTS -> R.string.template_fast_desc
    ReelTemplate.SLIDESHOW -> R.string.template_slideshow_desc
    ReelTemplate.TITLE_INTRO -> R.string.template_intro_desc
    ReelTemplate.BEFORE_AFTER -> R.string.template_before_after_desc
    ReelTemplate.TOP_LIST -> R.string.template_list_desc
}

private fun iconOf(t: ReelTemplate) = when (t) {
    ReelTemplate.FAST_CUTS -> Icons.Filled.Bolt
    ReelTemplate.SLIDESHOW -> Icons.Filled.Slideshow
    ReelTemplate.TITLE_INTRO -> Icons.Filled.Title
    ReelTemplate.BEFORE_AFTER -> Icons.Filled.Compare
    ReelTemplate.TOP_LIST -> Icons.AutoMirrored.Filled.FormatListNumbered
}
