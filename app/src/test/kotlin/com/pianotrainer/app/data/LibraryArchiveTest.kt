package com.pianotrainer.app.data

import com.pianotrainer.importer.ImportException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

class LibraryArchiveTest {
    @get:Rule val tmp = TemporaryFolder()

    private val songsDir by lazy { tmp.newFolder("songs") }
    private val scan = Random(1).nextBytes(200_000)

    private fun put(path: String, bytes: ByteArray) =
        File(songsDir, path).apply { parentFile!!.mkdirs(); writeBytes(bytes) }

    private fun song(location: String, format: String, title: String, folderId: Long? = null, bundled: Boolean = false) = SongEntity(
        title = title, composer = null, format = format, location = location, bundled = bundled,
        measureCount = 12, noteCount = 80, durationMs = 61_000, addedAt = 5, folderId = folderId,
    )

    private val pdf by lazy {
        put("aaa/score.musicxml", "<score/>".toByteArray())
        put("aaa/corrections.json", "{}".toByteArray())
        put("aaa/pages/page-1.png", scan)
        put("aaa/corrections.json.tmp", "half".toByteArray())
        song(File(songsDir, "aaa").path, "OMR", "To Zanarkand", folderId = 7)
            .copy(composer = "Uematsu", bestScore = 91, lastPlayedAt = 99, progress = 0.5f, reviewCount = 3, sortOrder = 4)
    }
    private val midi by lazy {
        put("bbb.mid", byteArrayOf(1, 2, 3))
        put("bbb.options.json", "{}".toByteArray())
        put("bbbb.mid", byteArrayOf(9))
        song(File(songsDir, "bbb.mid").path, "MIDI", "Etude")
    }
    private val builtIn = song("asset:songs/ode.musicxml", "MUSICXML", "Ode to Joy", bundled = true)

    private fun archive(vararg songs: SongEntity): ByteArray = ByteArrayOutputStream().also {
        LibraryArchive.write(it, songsDir, songs.toList(), listOf(FolderEntity(7, "Final Fantasy"), FolderEntity(8, "Empty")))
    }.toByteArray()

    @Test fun `everything comes back as it was`() {
        val bytes = archive(pdf, midi, builtIn)
        assertTrue(LibraryArchive.isArchive(bytes.inputStream()))
        val out = tmp.newFolder("out")
        val back = LibraryArchive.extract(bytes.inputStream(), out)

        assertEquals(listOf("Final Fantasy", "Empty"), back.folders)
        assertEquals(listOf("aaa", "bbb.mid", "asset:songs/ode.musicxml"), back.songs.map { it.key })
        assertEquals(pdf.copy(location = "aaa", folderId = null), back.songs[0].entity)
        assertEquals("Final Fantasy", back.songs[0].folder)
        assertEquals(midi.copy(location = "bbb.mid"), back.songs[1].entity)
        assertEquals(listOf("aaa/corrections.json", "aaa/pages/page-1.png", "aaa/score.musicxml"), back.songs[0].files)
        assertEquals(listOf("bbb.mid", "bbb.options.json"), back.songs[1].files)
        assertTrue(LibraryArchive.isComplete(back.songs[0], out))
        assertTrue(LibraryArchive.isComplete(back.songs[1], out))
        assertArrayEquals(scan, File(out, "aaa/pages/page-1.png").readBytes())
        assertFalse(File(out, "bbbb.mid").exists())
    }

    @Test fun `a backup cut short keeps its complete songs`() {
        val whole = archive(midi, pdf)
        for (cut in listOf(whole.size / 2, whole.size - 100_000)) {
            val out = tmp.newFolder()
            val back = LibraryArchive.extract(whole.copyOf(cut).inputStream(), out)
            assertTrue(LibraryArchive.isComplete(back.songs[0], out))
            assertFalse(LibraryArchive.isComplete(back.songs[1], out))
        }
    }

    @Test fun `other zips are not backups`() {
        val converted = ByteArrayOutputStream().also { o ->
            ZipOutputStream(o).use { it.putNextEntry(ZipEntry("layout.json")); it.write(1); it.closeEntry() }
        }.toByteArray()
        assertFalse(LibraryArchive.isArchive(converted.inputStream()))
        assertFalse(LibraryArchive.isArchive("%PDF-1.4".byteInputStream()))
        assertThrows(ImportException::class.java) { LibraryArchive.extract(converted.inputStream(), tmp.newFolder()) }
    }

    @Test fun `file names can't point outside the songs folder`() {
        for (name in listOf("../evil", "aaa/../../evil", "/etc/evil", "other/score.musicxml")) {
            val json = """{"format":"pianotrainer-library","version":1,"folders":[],"songs":[{"key":"aaa","files":["$name"],
                "title":"x","format":"OMR","bundled":false,"measures":1,"notes":1,"durationMs":1,"addedAt":1,"progress":0,"reviewCount":0,"sortOrder":0}]}"""
            val zip = ByteArrayOutputStream().also { o ->
                ZipOutputStream(o).use { it.putNextEntry(ZipEntry("library.json")); it.write(json.toByteArray()); it.closeEntry() }
            }.toByteArray()
            assertThrows(ImportException::class.java) { LibraryArchive.extract(zip.inputStream(), tmp.newFolder()) }
        }
    }
}
