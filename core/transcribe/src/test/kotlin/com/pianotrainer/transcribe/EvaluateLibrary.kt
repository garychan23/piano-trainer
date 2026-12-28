package com.pianotrainer.transcribe

import com.pianotrainer.importer.SongImporter
import com.pianotrainer.model.Hand
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Measures accuracy on a folder of MusicXML files: each is "performed" with human-like timing, written
 * out again and compared. Runs only when TRANSCRIBE_EVAL_DIR is set.
 */
class EvaluateLibrary {
    @Test fun report() {
        val dir = System.getenv("TRANSCRIBE_EVAL_DIR")
        assumeTrue(dir != null)
        val out = File(System.getenv("TRANSCRIBE_EVAL_OUT") ?: "build/eval").apply { mkdirs() }
        val sums = DoubleArray(6)
        var n = 0
        val signs = IntArray(7)
        var expressive = 0.0
        for (f in File(dir!!).listFiles()!!.filter { it.extension == "musicxml" }.sorted()) {
            val song = SongImporter.import(f.name, f.readBytes())
            val bpm = song.tempoMap.bpmAt(0.0)
            val ts = song.measures.groupBy { it.timeSignature }.maxBy { it.value.size }.key
            val free = Performer(1).play(song, bpm)
            val t0 = System.nanoTime()
            val a = score(song, free, TranscribeOptions(timeSignature = if (ts.isCompound) ts else null))
            val ms = (System.nanoTime() - t0) / 1e6
            val click = Performer(2).play(song, bpm, ClickTrack(bpm, ts))
            val b = score(song, click, TranscribeOptions())
            val hinted = score(song, free, TranscribeOptions(timeSignature = ts, quarterBpm = bpm))
            println("%s %-5s bpm %5.0f | free: bpm %5.0f %s rhythm %3.0f%% | hinted %3.0f%% | click %3.0f%% | hands %3.0f%% | key %d/%d | %4.0f ms".format(
                f.name, ts, bpm, a.score.quarterBpm, a.score.timeSignature, a.rhythm, hinted.rhythm, b.rhythm, a.hands, a.score.fifths, song.measures[0].keySignature.fifths, ms))
            // Accents and rolled chords: how many written ones are found, and how many are made up.
            val e = Performer(3, expressive = true).play(song, bpm)
            val x = score(song, e, TranscribeOptions(timeSignature = if (ts.isCompound) ts else null))
            for (m in x.score.measures) for (ev in m.staves.flatten().flatMap { it.events }) for (note in ev.notes) if (!note.tieStop) {
                val w = song.notes[e.source[note.sourceId]]
                if (w.accent != null) signs[0]++; if (ev.accent != null) signs[1]++; if (w.accent != null && ev.accent != null) signs[2]++
                if (w.roll != null) signs[3]++; if (ev.roll != null) signs[4]++; if (w.roll != null && ev.roll != null) signs[5]++
                signs[6]++
            }
            expressive += x.rhythm
            listOf(a.rhythm, hinted.rhythm, b.rhythm, a.hands).forEachIndexed { i, v -> sums[i] += v }
            n++
            File(out, f.nameWithoutExtension + ".svg").writeText(SvgWriter.write(ScoreLayout(b.score, 100f).layOut(), "Bravura.otf"))
            File(out, f.nameWithoutExtension + "-phone.svg").writeText(SvgWriter.write(ScoreLayout(a.score, 62f).layOut(), "Bravura.otf"))
            File(out, f.nameWithoutExtension + ".xml").writeText(MusicXmlWriter.write(b.score))
        }
        println("MEAN free %.1f hinted %.1f click %.1f hands %.1f".format(sums[0] / n, sums[1] / n, sums[2] / n, sums[3] / n))
        println("EXPRESSIVE rhythm %.1f | notes accented: written %d, found %d, both %d | rolled: written %d, found %d, both %d | of %d".format(expressive / n, *signs.toTypedArray()))
    }
}

internal class Result(val score: Score, val rhythm: Double, val hands: Double)

/** Percent of notes whose distance to the previous note is right, and percent on the right staff. */
internal fun score(song: com.pianotrainer.model.Song, p: Performer.Performance, o: TranscribeOptions): Result {
    val s = Transcriber.transcribe(p.take, "Test", o)
    val at = HashMap<Int, Pair<Int, Hand>>()
    var start = 0
    for (m in s.measures) {
        m.staves.forEachIndexed { staff, lines ->
            for (e in lines.flatMap { it.events }) for (x in e.notes + e.graces) at.putIfAbsent(x.sourceId, (start + e.tick) to Hand.entries[staff])
        }
        start += m.ticks
    }
    val ids = p.take.notes.map { it.id }.filter { it in at }
    fun beat(id: Int) = song.notes[p.source[id]].startBeat
    val rhythm = ids.zipWithNext().map { (a, b) -> kotlin.math.abs((at[b]!!.first - at[a]!!.first) / 24.0 - (beat(b) - beat(a))) < 0.03 }
    val hands = ids.map { at[it]!!.second == song.notes[p.source[it]].hand }
    return Result(s, rhythm.count { it } * 100.0 / rhythm.size, hands.count { it } * 100.0 / hands.size)
}
