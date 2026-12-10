package com.pianotrainer.app.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.pianotrainer.importer.ImportException
import com.pianotrainer.importer.SongImporter
import com.pianotrainer.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class SongRepository(private val context: Context, private val dao: SongDao) {

    private val songsDir = File(context.filesDir, "songs").apply { mkdirs() }

    val songs: Flow<List<SongEntity>> = dao.observeAll()

    /** Adds the three public-domain songs on first launch. */
    suspend fun seedBundledSongs() = withContext(Dispatchers.IO) {
        if (dao.bundledCount() > 0) return@withContext
        val files = context.assets.list("songs")?.filter { it.endsWith(".musicxml") }?.sorted() ?: return@withContext
        for (name in files) {
            val bytes = context.assets.open("songs/$name").use { it.readBytes() }
            val song = SongImporter.import(name, bytes)
            dao.insert(song.toEntity(format = "MUSICXML", location = "asset:songs/$name", bundled = true))
        }
    }

    /** Copies a picked file into app storage after checking it parses. Returns the new song id. */
    suspend fun import(uri: Uri): Long = withContext(Dispatchers.IO) {
        val name = displayName(uri) ?: "Imported song"
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw ImportException("Couldn't open $name")
        if (bytes.size > 20 * 1024 * 1024) throw ImportException("$name is too large")
        if (name.lowercase().endsWith(".pdf") || (bytes.size > 4 && String(bytes, 0, 4) == "%PDF")) {
            throw ImportException("PDF import arrives in milestone 4. For now, import MusicXML (.musicxml, .xml, .mxl) or MIDI (.mid).")
        }
        val format = SongImporter.detect(name, bytes)
        val song = SongImporter.import(name, bytes)
        if (song.notes.isEmpty()) throw ImportException("$name doesn't contain any notes")
        val ext = when (format.name) { "MIDI" -> "mid"; "MXL" -> "mxl"; else -> "musicxml" }
        val file = File(songsDir, "${UUID.randomUUID()}.$ext")
        file.writeBytes(bytes)
        dao.insert(song.toEntity(format = format.name, location = file.absolutePath, bundled = false))
    }

    suspend fun get(id: Long): SongEntity? = dao.get(id)

    suspend fun load(entity: SongEntity): Song = withContext(Dispatchers.IO) {
        val bytes = if (entity.location.startsWith("asset:")) {
            context.assets.open(entity.location.removePrefix("asset:")).use { it.readBytes() }
        } else {
            File(entity.location).readBytes()
        }
        val fileName = entity.location.substringAfterLast('/')
        SongImporter.import(fileName, bytes).let { if (it.title.isBlank()) it.copy(title = entity.title) else it }
    }

    suspend fun delete(entity: SongEntity) = withContext(Dispatchers.IO) {
        if (!entity.bundled) File(entity.location).delete()
        dao.delete(entity.id)
    }

    suspend fun updateBestScore(id: Long, score: Int) = dao.updateBestScore(id, score)

    suspend fun markPlayed(id: Long, progress: Float) = dao.markPlayed(id, System.currentTimeMillis(), progress.coerceIn(0f, 1f))

    private fun displayName(uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment

    private fun Song.toEntity(format: String, location: String, bundled: Boolean) = SongEntity(
        title = title,
        composer = composer,
        format = format,
        location = location,
        bundled = bundled,
        measureCount = measures.size,
        noteCount = notes.size,
        durationMs = lengthMs.toLong(),
    )
}
