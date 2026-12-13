package com.reelspro.ai.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.reelspro.ai.R
import com.reelspro.ai.ReelsApp
import com.reelspro.ai.ui.editor.EditorScreen
import com.reelspro.ai.ui.editor.START_SILENCE
import com.reelspro.ai.ui.editor.START_CAPTIONS
import com.reelspro.ai.ui.editor.START_SPLIT
import com.reelspro.ai.ui.highlights.HighlightsScreen
import com.reelspro.ai.ui.cover.CoverScreen
import com.reelspro.ai.ui.templates.TemplatesScreen
import com.reelspro.ai.ui.home.HomeScreen
import com.reelspro.core.HighlightMode
import android.net.Uri
import com.reelspro.ai.ui.projects.ProjectsScreen
import com.reelspro.ai.ui.settings.SettingsScreen
import kotlinx.coroutines.launch

private object Routes {
    const val HOME = "home"
    const val PROJECTS = "projects"
    const val SETTINGS = "settings"
    const val EDITOR = "editor/{projectId}?start={start}"
    fun editor(id: Long, start: String? = null) = if (start == null) "editor/$id" else "editor/$id?start=$start"
    const val HIGHLIGHTS = "highlights?uri={uri}&kind={kind}"
    fun highlights(uri: Uri, kind: String) = "highlights?uri=${Uri.encode(uri.toString())}&kind=$kind"
    const val COVER = "cover?uri={uri}"
    fun cover(uri: Uri) = "cover?uri=${Uri.encode(uri.toString())}"
    const val TEMPLATES = "templates"
}

/** What a "best moments" shortcut on the home screen asks for. */
object MomentsKind {
    const val REEL = "reel"
    const val MOMENTS = "moments"
    const val FOOTBALL = "football"
}

@Composable
fun AppNav() {
    val nav = rememberNavController()
    val context = LocalContext.current
    val app = context.applicationContext as ReelsApp
    val repository = app.repository
    val scope = rememberCoroutineScope()
    var importing by remember { mutableStateOf(false) }
    // Tool to open once the picked videos become a project (from a home-screen shortcut).
    var pendingStart by remember { mutableStateOf<String?>(null) }
    val projectsFlow = remember { repository.observeProjects() }
    val projects by projectsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val importError = stringResource(R.string.error_import)

    // System photo picker: no storage permission needed, and only the chosen video is shared with the app.
    // Several videos can be picked at once; they become clips in the order chosen.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris ->
        if (uris.isNotEmpty()) {
            importing = true
            scope.launch {
                val id = repository.createFromUris(uris)
                importing = false
                if (id != null) nav.navigate(Routes.editor(id, pendingStart))
                else Toast.makeText(context, importError, Toast.LENGTH_LONG).show()
            }
        }
    }
    val newProject: () -> Unit = {
        pendingStart = null
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
    }
    // Best moments: one video, analysed on the phone.
    var pendingMoments by remember { mutableStateOf(MomentsKind.REEL) }
    val singleVideo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) nav.navigate(Routes.highlights(uri, pendingMoments))
    }
    val findMoments: (String) -> Unit = { kind ->
        pendingMoments = kind
        singleVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
    }
    // Cover maker: one video.
    val coverVideo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) nav.navigate(Routes.cover(uri))
    }
    // Shortcuts: pick videos, make a project, open the editor on one tool.
    val startWith: (String) -> Unit = { start ->
        pendingStart = start
        picker.launch(
            PickVisualMediaRequest(
                if (start == START_SILENCE || start == START_CAPTIONS || start == START_SPLIT) ActivityResultContracts.PickVisualMedia.VideoOnly
                else ActivityResultContracts.PickVisualMedia.ImageAndVideo
            )
        )
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        NavHost(navController = nav, startDestination = Routes.HOME) {
            composable(Routes.HOME) {
                HomeScreen(
                    projects = projects,
                    onNewProject = newProject,
                    onStartWith = startWith,
                    onFindMoments = findMoments,
                    onMakeCover = { coverVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) },
                    onTemplates = { nav.navigate(Routes.TEMPLATES) },
                    onOpenProject = { nav.navigate(Routes.editor(it)) },
                    onOpenProjects = { nav.navigate(Routes.PROJECTS) },
                    onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                )
            }
            composable(Routes.PROJECTS) {
                ProjectsScreen(
                    projects = projects,
                    repository = repository,
                    onOpenProject = { nav.navigate(Routes.editor(it)) },
                    onNewProject = newProject,
                    onBack = { nav.popBackStack() },
                )
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(onBack = { nav.popBackStack() })
            }
            composable(
                Routes.EDITOR,
                arguments = listOf(
                    navArgument("projectId") { type = NavType.LongType },
                    navArgument("start") { type = NavType.StringType; nullable = true; defaultValue = null },
                ),
            ) { entry ->
                val id = entry.arguments?.getLong("projectId") ?: 0L
                val start = entry.arguments?.getString("start")
                EditorScreen(projectId = id, start = start, onBack = { nav.popBackStack() })
            }
            composable(
                Routes.COVER,
                arguments = listOf(navArgument("uri") { type = NavType.StringType }),
            ) { entry ->
                CoverScreen(uri = Uri.parse(entry.arguments?.getString("uri").orEmpty()), onBack = { nav.popBackStack() })
            }
            composable(Routes.TEMPLATES) {
                TemplatesScreen(
                    onOpenProject = { id -> nav.navigate(Routes.editor(id)) { popUpTo(Routes.HOME) } },
                    onBack = { nav.popBackStack() },
                )
            }
            composable(
                Routes.HIGHLIGHTS,
                arguments = listOf(
                    navArgument("uri") { type = NavType.StringType },
                    navArgument("kind") { type = NavType.StringType; defaultValue = MomentsKind.REEL },
                ),
            ) { entry ->
                val uri = Uri.parse(entry.arguments?.getString("uri").orEmpty())
                val kind = entry.arguments?.getString("kind") ?: MomentsKind.REEL
                HighlightsScreen(
                    uri = uri,
                    autoReel = kind != MomentsKind.MOMENTS,
                    mode = if (kind == MomentsKind.FOOTBALL) HighlightMode.FOOTBALL else HighlightMode.GENERAL,
                    onOpenProject = { id ->
                        nav.navigate(Routes.editor(id)) { popUpTo(Routes.HOME) }
                    },
                    onBack = { nav.popBackStack() },
                )
            }
        }

        if (importing) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.7f))
                    // Swallow taps while the video is being opened.
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.importing))
                }
            }
        }
    }
}
