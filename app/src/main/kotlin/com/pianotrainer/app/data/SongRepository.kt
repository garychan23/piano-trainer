package com.pianotrainer.app.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.pianotrainer.importer.ImportException
import com.pianotrainer.importer.SongImporter
import com.pianotrainer.model.ScoreCorrections
import com.pianotrainer.model.Song
import com.pianotrainer.transcribe.MusicXmlWriter
import com.pianotrainer.transcribe.Score
import com.pianotrainer.transcribe.Take
import com.pianotrainer.transcribe.TranscribeOptions
import com.pianotrainer.transcribe.Transcriber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** What the correction editor needs for one converted song. */
class OmrSongData(
    val entity: SongEntity,
    val dir: File,
    val layout: OmrLayout,
    /** As recognised, with per-measure confidence, before any corrections. */
    val recognised: Song,
    val corrections: ScoreCorrections,
)

/** A recording from the piano: what was played, and the choices for writing it out. */
class RecordingData(val entity: SongEntity, val dir: File, val take: Take, val options: TranscribeOptions)

class SongRepository(
    private val context: Context,
    private val dao: SongDao,
    private val settings: SettingsStore,
    private val folderDao: FolderDao,
) {
    val folders: Flow<List<FolderEntity>> = folderDao.observeAll()

    suspend fun createFolder(name: String): Long =
        folderDao.insert(FolderEntity(name = name.trim().ifBlank { "New folder" }, sortOrder = folderDao.maxOrder() + 1))

    suspend fun renameFolder(id: Long, name: String) = folderDao.rename(id, name.trim().ifBlank { "Folder" })

    /** Deletes the folder only; its songs stay in the library. */
    suspend fun deleteFolder(id: Long) {
        dao.clearFolder(id)
        folderDao.delete(id)
    }

    suspend fun moveToFolder(songId: Long, folderId: Long?) = dao.setFolder(songId, folderId)

    /** Saves a custom order: [ids] from first to last. */
    suspend fun saveOrder(ids: List<Long>) = ids.forEachIndexed { i, id -> dao.setOrder(id, i + 1) }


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

    /**
     * Imports one picked file and returns the ids of the songs added (a library pack adds several).
     * PDFs go to the converter on the PC; score packages and library packs from the converter are
     * unpacked; MusicXML and MIDI are copied in as before. [progress] gets short status lines.
     */
    suspend fun import(uri: Uri, progress: (String) -> Unit = {}): List<Long> = withContext(Dispatchers.IO) {
        val name = displayName(uri) ?: "Imported song"
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw ImportException("Couldn't open $name")
        if (bytes.size > 200 * 1024 * 1024) throw ImportException("$name is too large")
        val isPdf = bytes.size > 4 && String(bytes, 0, 4, Charsets.ISO_8859_1) == "%PDF"
        when {
            isPdf || name.lowercase().endsWith(".pdf") -> {
                progress("Converting $name on your PC… (usually under a minute)")
                val pkg = ConverterClient.convert(settings.settings.value.converterAddress, name, bytes)
                listOfNotNull(importPackage(pkg, name.substringBeforeLast('.')))
            }
            OmrLayout.isPackage(bytes) -> listOfNotNull(importPackage(bytes, name.substringBefore(".pianoscore")))
            OmrLayout.packEntries(bytes).isNotEmpty() -> {
                val entries = OmrLayout.unzip(bytes).filterKeys { it.endsWith(".pianoscore.zip") }
                var done = 0
                entries.mapNotNull { (entry, data) ->
                    progress("Adding songs… ${++done} of ${entries.size}")
                    runCatching { importPackage(data, entry.substringAfterLast('/').substringBefore(".pianoscore")) }.getOrNull()
                }
            }
            else -> {
                if (bytes.size > 20 * 1024 * 1024) throw ImportException("$name is too large")
                val format = SongImporter.detect(name, bytes)
                val song = SongImporter.import(name, bytes)
                if (song.notes.isEmpty()) throw ImportException("$name doesn't contain any notes")
                val ext = when (format.name) { "MIDI" -> "mid"; "MXL" -> "mxl"; else -> "musicxml" }
                val file = File(songsDir, "${UUID.randomUUID()}.$ext")
                file.writeBytes(bytes)
                listOf(dao.insert(song.toEntity(format = format.name, location = file.absolutePath, bundled = false)))
            }
        }
    }

    /** Unpacks a converter package into its own folder. Returns null if that song is already in the library. */
    private suspend fun importPackage(bytes: ByteArray, fallbackTitle: String): Long? {
        val dir = File(songsDir, UUID.randomUUID().toString())
        try {
            OmrLayout.extractTo(bytes, dir)
            val layout = OmrLayout.read(dir)
            val title = layout.title.ifBlank { fallbackTitle }
            if (dao.countByTitle(title) > 0) { dir.deleteRecursively(); return null }
            val song = readOmrSong(dir, layout).copy(title = title)
            if (song.notes.isEmpty()) throw ImportException("No notes were recognised in $title")
            val low = layout.measures.count { it.confidence < layout.lowThreshold }
            return dao.insert(song.toEntity(format = FORMAT_OMR, location = dir.absolutePath, bundled = false)
                .copy(reviewCount = low))
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw if (e is ImportException) e else ImportException("Couldn't read the converted score: ${e.message}", e)
        }
    }

    /** The recognised score with each measure's confidence from layout.json (no corrections). */
    private fun readOmrSong(dir: File, layout: OmrLayout): Song {
        val song = SongImporter.import(OmrLayout.SCORE, File(dir, OmrLayout.SCORE).readBytes())
        val measures = song.measures.map { m ->
            layout.measures.getOrNull(m.writtenIndex)?.let { m.copy(confidence = it.confidence) } ?: m
        }
        return song.copy(measures = measures)
    }

    suspend fun loadOmr(id: Long): OmrSongData = withContext(Dispatchers.IO) {
        val entity = dao.get(id) ?: throw ImportException("Song not found")
        if (entity.format != FORMAT_OMR) throw ImportException("Only songs imported from PDF can be corrected")
        val dir = File(entity.location)
        val layout = OmrLayout.read(dir)
        OmrSongData(entity, dir, layout, readOmrSong(dir, layout).copy(title = entity.title), CorrectionsJson.read(dir))
    }

    /** Saves corrections so the song loads fixed from now on, and refreshes the library card. */
    suspend fun saveCorrections(data: OmrSongData, corrections: ScoreCorrections) = withContext(Dispatchers.IO) {
        CorrectionsJson.write(data.dir, corrections)
        val fixed = corrections.applyTo(data.recognised)
        val remaining = data.layout.measures.indices.count { data.layout.isLow(it) && it !in corrections.reviewed }
        dao.get(data.entity.id)?.let { e ->
            dao.update(e.copy(noteCount = fixed.notes.size, durationMs = fixed.lengthMs.toLong(), reviewCount = remaining))
        }
    }

    // ------------------------------------------------------------------ recordings

    /**
     * Adds a recording to the library. The take itself is kept beside the written-out score, so the
     * sheet music can be redone with other choices at any time.
     */
    suspend fun saveRecording(take: Take, title: String): Long = withContext(Dispatchers.IO) {
        val dir = File(songsDir, UUID.randomUUID().toString()).apply { mkdirs() }
        try {
            // The playing goes to disk first: it can't be repeated, the sheet music can.
            RecordingJson.write(dir, take, TranscribeOptions())
            val score = Transcriber.transcribe(take, title)
            val song = writeScore(dir, score)
            dao.insert(song.toEntity(format = FORMAT_RECORDING, location = dir.absolutePath, bundled = false))
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
    }

    suspend fun loadRecording(id: Long): RecordingData = withContext(Dispatchers.IO) {
        val entity = dao.get(id) ?: throw ImportException("Recording not found")
        if (entity.format != FORMAT_RECORDING) throw ImportException("This song wasn't recorded in the app")
        val dir = File(entity.location)
        val (take, options) = RecordingJson.read(dir)
        RecordingData(entity, dir, take, options)
    }

    /** Saves newly written-out sheet music for a recording and refreshes its library card. */
    suspend fun updateRecording(data: RecordingData, options: TranscribeOptions, score: Score): Song = withContext(Dispatchers.IO) {
        RecordingJson.write(data.dir, data.take, options)
        val song = writeScore(data.dir, score)
        dao.get(data.entity.id)?.let { e ->
            dao.update(e.copy(title = score.title, measureCount = song.measures.size, noteCount = song.notes.size, durationMs = song.lengthMs.toLong()))
        }
        song
    }

    private fun writeScore(dir: File, score: Score): Song {
        val xml = MusicXmlWriter.write(score).toByteArray()
        writeSafely(File(dir, RECORDING_SCORE), xml)
        return SongImporter.import(RECORDING_SCORE, xml)
    }

    suspend fun get(id: Long): SongEntity? = dao.get(id)

    suspend fun load(entity: SongEntity): Song = withContext(Dispatchers.IO) {
        if (entity.format == FORMAT_OMR) {
            val dir = File(entity.location)
            return@withContext CorrectionsJson.read(dir).applyTo(readOmrSong(dir, OmrLayout.read(dir))).copy(title = entity.title)
        }
        if (entity.format == FORMAT_RECORDING) {
            return@withContext SongImporter.import(RECORDING_SCORE, File(entity.location, RECORDING_SCORE).readBytes()).copy(title = entity.title)
        }
        val bytes = if (entity.location.startsWith("asset:")) {
            context.assets.open(entity.location.removePrefix("asset:")).use { it.readBytes() }
        } else {
            File(entity.location).readBytes()
        }
        val fileName = entity.location.substringAfterLast('/')
        SongImporter.import(fileName, bytes).let { if (it.title.isBlank()) it.copy(title = entity.title) else it }
    }

    suspend fun delete(entity: SongEntity) = withContext(Dispatchers.IO) {
        if (!entity.bundled) File(entity.location).let { if (it.isDirectory) it.deleteRecursively() else it.delete() }
        dao.delete(entity.id)
    }

    suspend fun updateBestScore(id: Long, score: Int) = dao.updateBestScore(id, score)

    suspend fun markPlayed(id: Long, progress: Float) = dao.markPlayed(id, System.currentTimeMillis(), progress.coerceIn(0f, 1f))

    private fun displayName(uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment

    private suspend fun Song.toEntity(format: String, location: String, bundled: Boolean) = SongEntity(
        sortOrder = dao.maxOrder() + 1,
        title = title,
        composer = composer,
        format = format,
        location = location,
        bundled = bundled,
        measureCount = measures.size,
        noteCount = notes.size,
        durationMs = lengthMs.toLong(),
    )

    companion object {
        const val FORMAT_OMR = "OMR"
        /** Played on the piano and written out by the app: a folder with the take and its MusicXML. */
        const val FORMAT_RECORDING = "RECORDING"
        private const val RECORDING_SCORE = "score.musicxml"
    }
}
