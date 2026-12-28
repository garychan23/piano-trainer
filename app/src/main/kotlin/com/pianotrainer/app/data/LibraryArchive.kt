package com.pianotrainer.app.data

import com.pianotrainer.importer.ImportException
import org.json.JSONArray
import org.json.JSONObject
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * The whole library as one zip: library.json first (songs, folders, progress), then every song's
 * files under songs/, laid out as they are in the app's own storage.
 */
object LibraryArchive {
    const val INDEX = "library.json"
    private const val FORMAT = "pianotrainer-library"
    private const val VERSION = 1

    /** One song in an archive. [files] are paths relative to the songs folder; built-in songs have none. */
    data class Song(val entity: SongEntity, val key: String, val folder: String?, val files: List<String>)

    class Contents(val songs: List<Song>, val folders: List<String>)

    /** What identifies a song across phones: its file or folder name (a UUID), or the asset it came with. */
    fun keyOf(song: SongEntity): String =
        if (song.bundled) song.location else song.location.trimEnd('/').substringAfterLast('/')

    /**
     * A song's files, relative to [songsDir]: everything in its folder, or its single file, plus
     * anything stored beside it under the same UUID. Half-written .tmp files are left out.
     */
    fun filesOf(songsDir: File, key: String): List<String> {
        val base = key.substringBefore('.')
        return songsDir.listFiles().orEmpty()
            .filter { it.name == base || it.name.startsWith("$base.") }
            .flatMap { it.walkTopDown().filter { f -> f.isFile && !f.name.endsWith(".tmp") } }
            .map { it.relativeTo(songsDir).invariantSeparatorsPath }
            .sorted()
    }

    fun write(out: OutputStream, songsDir: File, songs: List<SongEntity>, folders: List<FolderEntity>) {
        val folderNames = folders.associate { it.id to it.name }
        val entries = songs.map { s ->
            val key = keyOf(s)
            Song(s, key, s.folderId?.let(folderNames::get), if (s.bundled) emptyList() else filesOf(songsDir, key))
        }
        ZipOutputStream(out.buffered()).use { zip ->
            // Page scans are PNGs already, so squeezing harder only costs time.
            zip.setLevel(Deflater.BEST_SPEED)
            zip.putNextEntry(ZipEntry(INDEX))
            zip.write(index(entries, folders.map { it.name }).toByteArray())
            zip.closeEntry()
            for (name in entries.flatMap { it.files }) {
                zip.putNextEntry(ZipEntry("songs/$name"))
                File(songsDir, name).inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    /** True when [input] starts like an archive written by [write]. Reads only its first entry's name. */
    fun isArchive(input: InputStream): Boolean =
        runCatching { ZipInputStream(input).nextEntry?.name == INDEX }.getOrDefault(false)

    /**
     * Unpacks song files into [target] and returns what the archive lists. An archive that was cut
     * short still gives back the songs that are complete: check [isComplete] for each.
     */
    fun extract(input: InputStream, target: File): Contents {
        ZipInputStream(input.buffered()).use { zip ->
            if (zip.nextEntry?.name != INDEX) throw ImportException("This isn't a Piano Trainer library backup")
            val contents = parse(String(zip.readBytes()))
            val expected = contents.songs.flatMapTo(HashSet()) { it.files }
            var writing: File? = null
            try {
                while (true) {
                    val name = (zip.nextEntry ?: break).name.removePrefix("songs/")
                    // Only listed files, all checked by [parse], so a crafted zip can't write elsewhere.
                    if (name !in expected) continue
                    val file = File(target, name)
                    file.parentFile?.mkdirs()
                    writing = file
                    file.outputStream().use { zip.copyTo(it) }
                    writing = null
                }
            } catch (e: EOFException) {
                writing?.delete()
            } catch (e: ZipException) {
                writing?.delete()
            }
            return contents
        }
    }

    fun isComplete(song: Song, dir: File): Boolean = song.files.isNotEmpty() && song.files.all { File(dir, it).isFile }

    private fun index(songs: List<Song>, folders: List<String>): String = JSONObject()
        .put("format", FORMAT)
        .put("version", VERSION)
        .put("folders", JSONArray(folders))
        .put("songs", JSONArray(songs.map { s ->
            val e = s.entity
            JSONObject()
                .put("key", s.key).put("files", JSONArray(s.files))
                .put("title", e.title).put("format", e.format).put("bundled", e.bundled)
                .put("measures", e.measureCount).put("notes", e.noteCount).put("durationMs", e.durationMs)
                .put("addedAt", e.addedAt).put("progress", e.progress.toDouble())
                .put("reviewCount", e.reviewCount).put("sortOrder", e.sortOrder)
                // JSONObject leaves out keys whose value is null.
                .put("composer", e.composer).put("folder", s.folder)
                .put("lastPlayedAt", e.lastPlayedAt).put("bestScore", e.bestScore)
        }))
        .toString(1)

    private fun parse(json: String): Contents {
        val root = JSONObject(json)
        if (root.optString("format") != FORMAT) throw ImportException("This isn't a Piano Trainer library backup")
        if (root.optInt("version") > VERSION) throw ImportException("This backup is from a newer version of the app. Update the app first.")
        val songs = root.getJSONArray("songs").let { a -> List(a.length()) { a.getJSONObject(it) } }.map { o ->
            val key = o.getString("key")
            val bundled = o.getBoolean("bundled")
            val files = o.getJSONArray("files").let { a -> List(a.length()) { a.getString(it) } }
            if (!bundled && (!isSafe(key) || '/' in key || files.any { !isSafe(it) || !belongsTo(it, key) })) {
                throw ImportException("This backup contains a file name that isn't allowed")
            }
            Song(
                key = key, files = files,
                folder = if (o.has("folder")) o.getString("folder") else null,
                entity = SongEntity(
                    title = o.getString("title"),
                    composer = if (o.has("composer")) o.getString("composer") else null,
                    format = o.getString("format"),
                    location = key,
                    bundled = bundled,
                    measureCount = o.getInt("measures"),
                    noteCount = o.getInt("notes"),
                    durationMs = o.getLong("durationMs"),
                    addedAt = o.getLong("addedAt"),
                    lastPlayedAt = if (o.has("lastPlayedAt")) o.getLong("lastPlayedAt") else null,
                    bestScore = if (o.has("bestScore")) o.getInt("bestScore") else null,
                    progress = o.getDouble("progress").toFloat(),
                    reviewCount = o.getInt("reviewCount"),
                    sortOrder = o.getInt("sortOrder"),
                ),
            )
        }
        val folders = root.getJSONArray("folders").let { a -> List(a.length()) { a.getString(it) } }
        return Contents(songs, folders)
    }

    private fun isSafe(path: String) =
        path.isNotEmpty() && '\\' !in path && path.split('/').none { it.isEmpty() || it == "." || it == ".." }

    private fun belongsTo(path: String, key: String): Boolean {
        val top = path.substringBefore('/')
        val base = key.substringBefore('.')
        return base.isNotEmpty() && (top == base || top.startsWith("$base."))
    }
}
