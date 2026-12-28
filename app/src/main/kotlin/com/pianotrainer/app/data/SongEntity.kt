package com.pianotrainer.app.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "songs")
data class SongEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val composer: String?,
    /** MUSICXML, MXL, MIDI, or OMR (a converted PDF stored as a folder). */
    val format: String,
    /** "asset:songs/x.musicxml" for bundled songs, otherwise a path under filesDir/songs. */
    val location: String,
    val bundled: Boolean,
    val measureCount: Int,
    val noteCount: Int,
    val durationMs: Long,
    val addedAt: Long = System.currentTimeMillis(),
    val lastPlayedAt: Long? = null,
    /** Best accuracy 0..100 from game mode (milestone 2). */
    val bestScore: Int? = null,
    /** Furthest point reached, 0..1. */
    val progress: Float = 0f,
    /** Converted PDFs: low-confidence measures not yet checked in the correction editor. */
    val reviewCount: Int = 0,
    /** Position in "Custom order" (lower first). */
    val sortOrder: Int = 0,
    /** Folder the song is filed in, or null. */
    val folderId: Long? = null,
)

/** A folder the person made to group songs. */
@Entity(tableName = "folders")
data class FolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val sortOrder: Int = 0,
)

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders ORDER BY sortOrder, name COLLATE NOCASE")
    fun observeAll(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders ORDER BY sortOrder, name COLLATE NOCASE")
    suspend fun all(): List<FolderEntity>

    @Insert
    suspend fun insert(folder: FolderEntity): Long

    @Query("UPDATE folders SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    @Query("DELETE FROM folders WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT COALESCE(MAX(sortOrder), 0) FROM folders")
    suspend fun maxOrder(): Int
}

@Dao
interface SongDao {
    @Query("SELECT * FROM songs ORDER BY bundled ASC, COALESCE(lastPlayedAt, addedAt) DESC")
    fun observeAll(): Flow<List<SongEntity>>

    @Query("SELECT * FROM songs ORDER BY sortOrder, id")
    suspend fun all(): List<SongEntity>

    @Query("SELECT * FROM songs WHERE id = :id")
    suspend fun get(id: Long): SongEntity?

    @Query("SELECT COUNT(*) FROM songs WHERE bundled = 1")
    suspend fun bundledCount(): Int

    @Insert
    suspend fun insert(song: SongEntity): Long

    @Update
    suspend fun update(song: SongEntity)

    @Query("DELETE FROM songs WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("UPDATE songs SET bestScore = :score WHERE id = :id AND (bestScore IS NULL OR bestScore < :score)")
    suspend fun updateBestScore(id: Long, score: Int)

    @Query("UPDATE songs SET sortOrder = :order WHERE id = :id")
    suspend fun setOrder(id: Long, order: Int)

    @Query("UPDATE songs SET folderId = :folderId WHERE id = :id")
    suspend fun setFolder(id: Long, folderId: Long?)

    @Query("UPDATE songs SET folderId = NULL WHERE folderId = :folderId")
    suspend fun clearFolder(folderId: Long)

    @Query("SELECT COALESCE(MAX(sortOrder), 0) FROM songs")
    suspend fun maxOrder(): Int

    @Query("UPDATE songs SET reviewCount = :count WHERE id = :id")
    suspend fun updateReviewCount(id: Long, count: Int)

    @Query("SELECT COUNT(*) FROM songs WHERE title = :title AND bundled = 0")
    suspend fun countByTitle(title: String): Int

    @Query("UPDATE songs SET lastPlayedAt = :time, progress = MAX(progress, :progress) WHERE id = :id")
    suspend fun markPlayed(id: Long, time: Long, progress: Float)
}

@Database(entities = [SongEntity::class, FolderEntity::class], version = 3, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {
    abstract fun songDao(): SongDao
    abstract fun folderDao(): FolderDao

    companion object {
        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE songs ADD COLUMN reviewCount INTEGER NOT NULL DEFAULT 0")
            }
        }
        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE songs ADD COLUMN sortOrder INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE songs ADD COLUMN folderId INTEGER DEFAULT NULL")
                db.execSQL("UPDATE songs SET sortOrder = id")
                db.execSQL("CREATE TABLE IF NOT EXISTS `folders` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `sortOrder` INTEGER NOT NULL)")
            }
        }
    }
}
