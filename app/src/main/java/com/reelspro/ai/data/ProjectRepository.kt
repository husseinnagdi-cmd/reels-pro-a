package com.reelspro.ai.data

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import com.reelspro.ai.R
import com.reelspro.ai.media.VideoProbe
import com.reelspro.core.Clip
import com.reelspro.core.LogoItem
import com.reelspro.core.Timeline
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class ProjectRepository(private val context: Context, private val dao: ProjectDao) {

    private val thumbDir: File get() = File(context.filesDir, "thumbs").apply { mkdirs() }
    private val logoDir: File get() = File(context.filesDir, "logos").apply { mkdirs() }

    fun observeProjects(): Flow<List<ProjectEntity>> = dao.observeAll()

    suspend fun get(id: Long): ProjectEntity? = dao.get(id)

    /** Creates a project from one or more picked videos. Returns null when none can be read. */
    suspend fun createFromUris(uris: List<Uri>): Long? = withContext(Dispatchers.IO) {
        val clips = uris.mapNotNull { probeClip(it) }
        if (clips.isEmpty()) return@withContext null
        val first = clips.first()
        val now = System.currentTimeMillis()
        val name = displayName(Uri.parse(first.uri)) ?: context.getString(
            R.string.default_project_name,
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(now)),
        )
        val timeline = Timeline(clips = clips)
        val id = dao.insert(
            ProjectEntity(
                name = name,
                sourceUri = first.uri,
                durationMs = first.durationMs,
                sourceWidth = first.width,
                sourceHeight = first.height,
                trimStartMs = 0L,
                trimEndMs = first.durationMs,
                aspect = timeline.aspectId,
                frameMode = timeline.modeId,
                pan = timeline.pan,
                thumbnailPath = null,
                createdAt = now,
                updatedAt = now,
            ).withTimeline(timeline, now)
        )
        val info = VideoProbe.probe(context, Uri.parse(first.uri))
        if (info != null) {
            val cover = VideoProbe.saveCover(context, Uri.parse(first.uri), info, File(thumbDir, "$id.jpg"))
            if (cover != null) dao.get(id)?.let { dao.update(it.copy(thumbnailPath = cover.absolutePath)) }
        }
        id
    }

    /** Reads a picked video as a clip and keeps access to it after restarts. */
    suspend fun probeClip(uri: Uri): Clip? = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Some providers don't offer persistable access; the clip still works this session.
        }
        val info = VideoProbe.probe(context, uri) ?: return@withContext null
        Clip(
            id = newId(),
            uri = uri.toString(),
            durationMs = info.durationMs,
            width = info.displaySize.width,
            height = info.displaySize.height,
            hasAudio = info.hasAudio,
        )
    }

    suspend fun saveTimeline(id: Long, timeline: Timeline) = withContext(Dispatchers.IO) {
        dao.get(id)?.let { dao.update(it.withTimeline(timeline)) }
    }

    /**
     * Copies a picked image into private storage as a PNG (max 1024 px), so the logo keeps
     * working even if the original is moved. Returns null when the image can't be read.
     */
    suspend fun importLogo(uri: Uri): LogoItem? = withContext(Dispatchers.IO) {
        try {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                val scale = minOf(1f, 1024f / maxOf(w, h))
                if (scale < 1f) {
                    decoder.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
                }
            }
            val file = File(logoDir, "logo_${System.currentTimeMillis()}.png")
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val item = LogoItem(path = file.absolutePath, imageWidth = bitmap.width, imageHeight = bitmap.height)
            bitmap.recycle()
            item
        } catch (e: Exception) {
            null
        }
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

    companion object {
        fun newId(): String = UUID.randomUUID().toString().take(8)
    }
}
