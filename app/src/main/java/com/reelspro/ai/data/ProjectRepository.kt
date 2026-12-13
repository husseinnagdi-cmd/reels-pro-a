package com.reelspro.ai.data

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import com.reelspro.ai.R
import com.reelspro.ai.media.VideoProbe
import com.reelspro.core.AudioItem
import com.reelspro.core.AudioKind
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
    private val imageDir: File get() = File(context.filesDir, "images").apply { mkdirs() }
    private val voiceDir: File get() = File(context.filesDir, "voice").apply { mkdirs() }

    fun observeProjects(): Flow<List<ProjectEntity>> = dao.observeAll()

    suspend fun get(id: Long): ProjectEntity? = dao.get(id)

    /** Creates a project from one or more picked videos. Returns null when none can be read. */
    suspend fun createFromUris(uris: List<Uri>): Long? = withContext(Dispatchers.IO) {
        val clips = uris.mapNotNull { probeClip(it) }
        if (clips.isEmpty()) return@withContext null
        createFromTimeline(Timeline(clips = clips), null)
    }

    /** Saves [timeline] as a new project named [name] (or after its first video). */
    suspend fun createFromTimeline(timeline: Timeline, name: String?): Long? = withContext(Dispatchers.IO) {
        val first = timeline.clips.firstOrNull() ?: return@withContext null
        val now = System.currentTimeMillis()
        val projectName = name ?: displayName(Uri.parse(first.uri)) ?: context.getString(
            R.string.default_project_name,
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(now)),
        )
        val id = dao.insert(
            ProjectEntity(
                name = projectName,
                sourceUri = first.uri,
                durationMs = first.durationMs,
                sourceWidth = first.width,
                sourceHeight = first.height,
                trimStartMs = first.trimStartMs,
                trimEndMs = first.trimEndMs,
                aspect = timeline.aspectId,
                frameMode = timeline.modeId,
                pan = timeline.pan,
                thumbnailPath = null,
                createdAt = now,
                updatedAt = now,
            ).withTimeline(timeline, now)
        )
        val coverFile = File(thumbDir, "$id.jpg")
        val cover = if (first.isImage) {
            saveImageCover(File(Uri.parse(first.uri).path ?: ""), coverFile)
        } else {
            VideoProbe.probe(context, Uri.parse(first.uri))?.let { info ->
                VideoProbe.saveCover(context, Uri.parse(first.uri), info, coverFile)
            }
        }
        if (cover != null) dao.get(id)?.let { dao.update(it.copy(thumbnailPath = cover.absolutePath)) }
        id
    }

    /** The video's own file name, for naming projects made from it. */
    fun nameOf(uri: Uri): String? = displayName(uri)

    private fun saveImageCover(src: File, target: File): File? = runCatching {
        val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 }
        val b = android.graphics.BitmapFactory.decodeFile(src.absolutePath, opts) ?: return null
        target.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        b.recycle()
        target
    }.getOrNull()

    private fun isImage(uri: Uri): Boolean =
        context.contentResolver.getType(uri)?.startsWith("image/") == true

    /**
     * Copies a picked photo into private storage as a JPEG (upright, at most 2048 px), so it
     * can't disappear from the project and decodes quickly. 3 seconds long by default.
     */
    private fun importImage(uri: Uri): Clip? = try {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width
            val h = info.size.height
            val scale = minOf(1f, 2048f / maxOf(w, h))
            if (scale < 1f) decoder.setTargetSize((w * scale).toInt().coerceAtLeast(2), (h * scale).toInt().coerceAtLeast(2))
        }
        val id = newId()
        val file = File(imageDir, "img_$id.jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        val clip = Clip(
            id = id,
            uri = Uri.fromFile(file).toString(),
            durationMs = Clip.IMAGE_MAX_MS,
            width = bitmap.width,
            height = bitmap.height,
            hasAudio = false,
            trimEndMs = Clip.IMAGE_DEFAULT_MS,
            kindId = Clip.KIND_IMAGE,
            mimeType = "image/jpeg",
        )
        bitmap.recycle()
        clip
    } catch (e: Exception) {
        null
    }

    /** Reads a picked video or photo as a clip and keeps access to it after restarts. */
    suspend fun probeClip(uri: Uri): Clip? = withContext(Dispatchers.IO) {
        if (isImage(uri)) return@withContext importImage(uri)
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

    /** Reads a picked audio file as background music (looping, with a short fade). */
    suspend fun importMusic(uri: Uri, id: String): AudioItem? = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
        }
        val duration = VideoProbe.audioDurationMs(context, uri) ?: return@withContext null
        AudioItem(
            id = id,
            uri = uri.toString(),
            kindId = AudioKind.MUSIC.id,
            name = displayName(uri) ?: "",
            durationMs = duration,
            volume = 0.6f,
            loop = true,
            fadeMs = 1000L,
        )
    }

    /** Private file for a new voice-over recording. */
    fun newVoiceFile(id: String): File = File(voiceDir, "voice_$id.m4a")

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
