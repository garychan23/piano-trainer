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
            listOf(a.rhythm, hinted.rhythm, b.rhythm, a.hands).forEachIndexed { i, v -> sums[i] += v }
            n++
            File(out, f.nameWithoutExtension + ".svg").writeText(SvgWriter.write(ScoreLayout(b.score, 100f).layOut(), "Bravura.otf"))
            File(out, f.nameWithoutExtension + "-phone.svg").writeText(SvgWriter.write(ScoreLayout(a.score, 62f).layOut(), "Bravura.otf"))
            File(out, f.nameWithoutExtension + ".xml").writeText(MusicXmlWriter.write(b.score))
        }
        println("MEAN free %.1f hinted %.1f click %.1f hands %.1f".format(sums[0] / n, sums[1] / n, sums[2] / n, sums[3] / n))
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
