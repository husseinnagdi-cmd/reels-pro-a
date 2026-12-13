package com.reelspro.ai.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import com.reelspro.ai.R
import com.reelspro.ai.media.VideoProbe
import com.reelspro.core.EditState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ProjectRepository(private val context: Context, private val dao: ProjectDao) {

    private val thumbDir: File get() = File(context.filesDir, "thumbs").apply { mkdirs() }

    fun observeProjects(): Flow<List<ProjectEntity>> = dao.observeAll()

    suspend fun get(id: Long): ProjectEntity? = dao.get(id)

    /** Creates a project from a picked video. Returns null when the video can't be read. */
    suspend fun createFromUri(uri: Uri): Long? = withContext(Dispatchers.IO) {
        // Keep read access after restarts so saved projects can be reopened.
        try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Some providers don't offer persistable access; the project still works this session.
        }
        val info = VideoProbe.probe(context, uri) ?: return@withContext null
        val now = System.currentTimeMillis()
        val name = displayName(uri) ?: context.getString(
            R.string.default_project_name,
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(now)),
        )
        val edit = EditState.initial(info.durationMs)
        val id = dao.insert(
            ProjectEntity(
                name = name,
                sourceUri = uri.toString(),
                durationMs = info.durationMs,
                sourceWidth = info.displaySize.width,
                sourceHeight = info.displaySize.height,
                trimStartMs = edit.trimStartMs,
                trimEndMs = edit.trimEndMs,
                aspect = edit.aspect.id,
                frameMode = edit.mode.id,
                pan = edit.pan,
                thumbnailPath = null,
                createdAt = now,
                updatedAt = now,
            )
        )
        val cover = VideoProbe.saveCover(context, uri, info, File(thumbDir, "$id.jpg"))
        if (cover != null) {
            dao.get(id)?.let { dao.update(it.copy(thumbnailPath = cover.absolutePath)) }
        }
        id
    }

    suspend fun saveEdit(id: Long, edit: EditState) = withContext(Dispatchers.IO) {
        dao.get(id)?.let { dao.update(it.withEdit(edit)) }
    }

    suspend fun rename(id: Long, newName: String) = withContext(Dispatchers.IO) {
        val clean = newName.trim()
        if (clean.isEmpty()) return@withContext
        dao.get(id)?.let { dao.update(it.copy(name = clean, updatedAt = System.currentTimeMillis())) }
    }

    suspend fun duplicate(id: Long): Long? = withContext(Dispatchers.IO) {
        val original = dao.get(id) ?: return@withContext null
        val now = System.currentTimeMillis()
        val newId = dao.insert(
            original.copy(
                id = 0,
                name = context.getString(R.string.copy_name, original.name),
                thumbnailPath = null,
                createdAt = now,
                updatedAt = now,
            )
        )
        original.thumbnailPath?.let { path ->
            val src = File(path)
            if (src.exists()) {
                val dst = File(thumbDir, "$newId.jpg")
                runCatching { src.copyTo(dst, overwrite = true) }.onSuccess { copied ->
                    dao.get(newId)?.let { dao.update(it.copy(thumbnailPath = copied.absolutePath)) }
                }
            }
        }
        newId
    }

    suspend fun delete(id: Long) = withContext(Dispatchers.IO) {
        dao.get(id)?.thumbnailPath?.let { File(it).delete() }
        dao.delete(id)
    }

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
}
