package com.reelspro.ai.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.reelspro.core.AspectPreset
import com.reelspro.core.EditState
import com.reelspro.core.FrameMode
import com.reelspro.core.Clip
import com.reelspro.core.Timeline
import com.reelspro.core.VideoSize
import kotlinx.coroutines.flow.Flow

/**
 * A project only stores a reference to the original video plus the edit description.
 * The original file is never modified (non-destructive editing).
 */
@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val sourceUri: String,
    val durationMs: Long,
    val sourceWidth: Int,
    val sourceHeight: Int,
    val trimStartMs: Long,
    val trimEndMs: Long,
    val aspect: String,
    val frameMode: String,
    val pan: Float,
    val thumbnailPath: String?,
    val createdAt: Long,
    val updatedAt: Long,
    /** Phase 2+: the whole edit (clips, texts, logo, color) as JSON. Null for phase 1 projects. */
    val timelineJson: String? = null,
)

val ProjectEntity.sourceSize: VideoSize
    get() = VideoSize(sourceWidth.coerceAtLeast(1), sourceHeight.coerceAtLeast(1))

val ProjectEntity.editState: EditState
    get() = EditState(
        trimStartMs = trimStartMs,
        trimEndMs = trimEndMs,
        aspect = AspectPreset.fromId(aspect),
        mode = FrameMode.fromId(frameMode),
        pan = pan,
    )

fun ProjectEntity.withEdit(edit: EditState, now: Long = System.currentTimeMillis()) = copy(
    trimStartMs = edit.trimStartMs,
    trimEndMs = edit.trimEndMs,
    aspect = edit.aspect.id,
    frameMode = edit.mode.id,
    pan = edit.pan,
    updatedAt = now,
)

/** The edit as a timeline. Phase 1 projects become a timeline with one clip. */
val ProjectEntity.timeline: Timeline
    get() {
        timelineJson?.let { json -> runCatching { Timeline.fromJson(json) }.getOrNull()?.let { return it } }
        val edit = editState
        return Timeline(
            clips = listOf(
                Clip(
                    id = "c$id",
                    uri = sourceUri,
                    durationMs = durationMs,
                    width = sourceWidth.coerceAtLeast(1),
                    height = sourceHeight.coerceAtLeast(1),
                    trimStartMs = edit.trimStartMs,
                    trimEndMs = edit.trimEndMs,
                )
            ),
            aspectId = edit.aspect.id,
            modeId = edit.mode.id,
            pan = edit.pan,
        )
    }

/**
 * Stores [timeline] and mirrors a summary into the phase 1 columns, which the project
 * lists use (length, ratio, first video).
 */
fun ProjectEntity.withTimeline(timeline: Timeline, now: Long = System.currentTimeMillis()): ProjectEntity {
    val first = timeline.clips.firstOrNull()
    return copy(
        sourceUri = first?.uri ?: sourceUri,
        sourceWidth = first?.width ?: sourceWidth,
        sourceHeight = first?.height ?: sourceHeight,
        durationMs = timeline.totalMs,
        trimStartMs = 0L,
        trimEndMs = timeline.totalMs,
        aspect = timeline.aspectId,
        frameMode = timeline.modeId,
        pan = timeline.pan,
        timelineJson = timeline.toJson(),
        updatedAt = now,
    )
}

@Dao
interface ProjectDao {
    @Query("SELECT * FROM projects ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects WHERE id = :id")
    suspend fun get(id: Long): ProjectEntity?

    @Insert
    suspend fun insert(project: ProjectEntity): Long

    @Update
    suspend fun update(project: ProjectEntity)

    @Query("DELETE FROM projects WHERE id = :id")
    suspend fun delete(id: Long)
}

@Database(entities = [ProjectEntity::class], version = 2, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun projectDao(): ProjectDao

    companion object {
        /** Phase 2 adds the timeline column; phase 1 projects keep working (see [timeline]). */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE projects ADD COLUMN timelineJson TEXT")
            }
        }

        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "reels_pro.db")
                .addMigrations(MIGRATION_1_2)
                .build()
    }
}
