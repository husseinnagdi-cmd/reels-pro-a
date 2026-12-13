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
import com.reelspro.core.AspectPreset
import com.reelspro.core.EditState
import com.reelspro.core.FrameMode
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

@Database(entities = [ProjectEntity::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun projectDao(): ProjectDao

    companion object {
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "reels_pro.db").build()
    }
}
