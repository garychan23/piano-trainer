package com.pianotrainer.app.data

import android.app.Application
import android.net.Uri
import androidx.room.Room
import com.pianotrainer.model.EditedNote
import com.pianotrainer.model.Hand
import com.pianotrainer.model.ScoreCorrections
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Backing up one phone's library and opening the file on another, with the real database and files. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LibraryRestoreTest {
    private val context = RuntimeEnvironment.getApplication()
    private val songsDir = File(context.filesDir, "songs")

    private fun freshPhone(): SongRepository {
        songsDir.deleteRecursively()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        return SongRepository(context, db.songDao(), SettingsStore(context), db.folderDao())
    }

    private fun file(name: String, bytes: ByteArray): Uri =
        Uri.fromFile(File(context.cacheDir, name).apply { writeBytes(bytes) })

    /** A package as the PC converter makes it, holding one of the built-in songs. */
    private fun converted(): ByteArray = ByteArrayOutputStream().also { o ->
        val score = context.assets.open("songs/" + context.assets.list("songs")!!.first { it.endsWith(".musicxml") }).use { it.readBytes() }
        val layout = """{"format":"pianotrainer-omr","title":"From PDF","pages":[{"image":"pages/page-1.png","width":10,"height":10}],
            "measures":[{"confidence":0.5},{"confidence":0.9}]}"""
        ZipOutputStream(o).use { z ->
            for ((n, b) in listOf("layout.json" to layout.toByteArray(), "score.musicxml" to score, "pages/page-1.png" to byteArrayOf(1, 2))) {
                z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry()
            }
        }
    }.toByteArray()

    @Test fun `a library moves to another phone with its corrections`() = runBlocking {
        val old = freshPhone()
        old.seedBundledSongs()
        val id = old.import(file("a.pianoscore.zip", converted())).single()
        old.moveToFolder(id, old.createFolder("Favourites"))
        val correction = ScoreCorrections(mapOf(0 to listOf(EditedNote(61, 0.0, 1.0, Hand.RIGHT, 80))), 97.0, setOf(0))
        val before = old.fingerprint()
        old.saveCorrections(old.loadOmr(id), correction)
        assertNotEquals("a correction has to trigger a backup", before, old.fingerprint())
        old.updateBestScore(id, 88)
        val song = old.load(old.get(id)!!)
        val backup = file("backup.zip", ByteArrayOutputStream().also { old.writeArchive(it) }.toByteArray())

        val new = freshPhone()
        new.seedBundledSongs()
        val restored = new.get(new.import(backup).single())!!
        assertEquals("From PDF", restored.title)
        assertEquals(88, restored.bestScore)
        assertEquals("Favourites", new.folders.first().single { it.id == restored.folderId }.name)
        assertEquals(correction, new.loadOmr(restored.id).corrections)
        assertEquals(song, new.load(restored))
        assertTrue(File(restored.location, "pages/page-1.png").isFile)

        // Opening it again adds nothing and leaves newer changes alone.
        new.saveCorrections(new.loadOmr(restored.id), ScoreCorrections())
        assertEquals(emptyList<Long>(), new.import(backup))
        assertEquals(ScoreCorrections(), new.loadOmr(restored.id).corrections)
        assertEquals(1, new.folders.first().size)
        assertNull(songsDir.listFiles()!!.firstOrNull { it.name == ".restore" })
    }

    @Test fun `a MusicXML song can be edited, and its edits are backed up and deleted with it`() = runBlocking {
        val old = freshPhone()
        val score = context.assets.open("songs/" + context.assets.list("songs")!!.first { it.endsWith(".musicxml") }).use { it.readBytes() }
        val id = old.import(file("tune.musicxml", score)).single()
        val data = old.loadOmr(id)
        val first = ScoreCorrections.notesOf(data.recognised, 0).first()
        old.saveCorrections(data, ScoreCorrections().moveNote(data.recognised, 0, first, 1.0)!!.corrections)
        val edited = old.load(old.get(id)!!)
        assertNotEquals(data.recognised.notes, edited.notes)
        val backup = file("edited.zip", ByteArrayOutputStream().also { old.writeArchive(it) }.toByteArray())

        val new = freshPhone()
        val restored = new.get(new.import(backup).single())!!
        assertEquals(edited, new.load(restored))
        new.delete(restored)
        assertEquals(emptyList<File>(), songsDir.listFiles()!!.toList())
    }

    /** Set LIBRARY_PACK to the converter's "Piano Trainer library.zip" to try this with real songs. */
    @Test fun `a real library survives the round trip`() = runBlocking {
        val pack = System.getenv("LIBRARY_PACK") ?: return@runBlocking
        val old = freshPhone()
        val ids = old.import(Uri.fromFile(File(pack)))
        val songs = ids.map { old.load(old.get(it)!!) }
        val backup = File(context.cacheDir, "real.zip").apply { outputStream().use { old.writeArchive(it) } }
        println("${ids.size} songs, backup ${backup.length() / 1024} KB")

        val new = freshPhone()
        assertEquals(songs, new.import(Uri.fromFile(backup)).map { new.load(new.get(it)!!) })
    }
}
