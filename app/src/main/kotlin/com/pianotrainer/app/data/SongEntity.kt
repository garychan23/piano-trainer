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
)

@Dao
interface SongDao {
    @Query("SELECT * FROM songs ORDER BY bundled ASC, COALESCE(lastPlayedAt, addedAt) DESC")
    fun observeAll(): Flow<List<SongEntity>>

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

    @Query("UPDATE songs SET reviewCount = :count WHERE id = :id")
    suspend fun updateReviewCount(id: Long, count: Int)

    @Query("SELECT COUNT(*) FROM songs WHERE title = :title AND bundled = 0")
    suspend fun countByTitle(title: String): Int

    @Query("UPDATE songs SET lastPlayedAt = :time, progress = MAX(progress, :progress) WHERE id = :id")
    suspend fun markPlayed(id: Long, time: Long, progress: Float)
}

@Database(entities = [SongEntity::class], version = 2, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {
    abstract fun songDao(): SongDao

    companion object {
        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE songs ADD COLUMN reviewCount INTEGER NOT NULL DEFAULT 0")
            }
        }
    }
}
