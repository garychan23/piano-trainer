package com.pianotrainer.importer

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

/**
 * Parses every converted score package in $OMR_PACKAGES (the PC converter's output).
 * Skipped when the variable isn't set, so normal builds don't need the files.
 */
class OmrOutputSmokeTest {
    @Test
    fun everyConvertedScoreParses() {
        val dir = System.getenv("OMR_PACKAGES")?.let(::File)
        assumeTrue(dir != null && dir.isDirectory)
        val files = dir!!.listFiles { f -> f.name.endsWith(".pianoscore.zip") }!!.sorted()
        assertTrue(files.isNotEmpty())
        for (f in files) {
            ZipFile(f).use { z ->
                val bytes = z.getInputStream(z.getEntry("score.musicxml")).readBytes()
                val song = SongImporter.import("score.musicxml", bytes)
                val withConf = song.measures.count { it.confidence != null }
                val written = song.measures.maxOf { it.writtenIndex } + 1
                println("%-60s notes=%5d measures=%4d written=%4d conf=%4d bpm=%.0f len=%.0fs".format(
                    f.name.take(60), song.notes.size, song.measures.size, written, withConf,
                    song.tempos.first().bpm, song.lengthMs / 1000))
                assertTrue("${f.name} has no notes", song.notes.isNotEmpty())
                assertTrue("${f.name} lost its confidence values", withConf == song.measures.size)
            }
        }
    }
}
