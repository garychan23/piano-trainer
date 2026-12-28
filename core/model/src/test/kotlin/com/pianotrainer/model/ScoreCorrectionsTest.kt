package com.pianotrainer.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScoreCorrectionsTest {
    // Two written measures; written measure 0 is played twice (a repeat): 0, 0, 1.
    private val ts = TimeSignature.COMMON
    private val key = KeySignature(0)
    private val song = Song(
        title = "t",
        measures = listOf(
            Measure(0, 0, "1", 0.0, 4.0, ts, key, confidence = 0.5f),
            Measure(1, 0, "1", 4.0, 4.0, ts, key, confidence = 0.5f),
            Measure(2, 1, "2", 8.0, 4.0, ts, key, confidence = 1f),
        ),
        notes = listOf(
            Note(60, 0.0, 1.0, Hand.RIGHT, measureIndex = 0),
            Note(62, 1.0, 1.0, Hand.RIGHT, measureIndex = 0),
            Note(60, 4.0, 1.0, Hand.RIGHT, measureIndex = 1),
            Note(62, 5.0, 1.0, Hand.RIGHT, measureIndex = 1),
            Note(48, 8.0, 4.0, Hand.LEFT, measureIndex = 2),
        ),
        tempos = listOf(TempoChange(0.0, 100.0), TempoChange(8.0, 50.0)),
    )

    @Test
    fun aNoteCanMoveByABeatAndAcrossTheBarLine() {
        val note = ScoreCorrections.notesOf(song, 0)[1] // beat 2
        val later = ScoreCorrections().moveNote(song, 0, note, 1.0)!!
        assertEquals(0 to 2.0, later.measure to later.note.offsetBeats)
        val next = later.corrections.moveNote(song, 0, later.note, 2.0)!!
        assertEquals(1 to 0.0, next.measure to next.note.offsetBeats)
        assertEquals(setOf(0), next.corrections.reviewed)
        val fixed = next.corrections.applyTo(song)
        assertEquals(listOf(60 to 0.0, 60 to 4.0, 48 to 8.0, 62 to 8.0), fixed.notes.map { it.pitch to it.startBeat })
        val back = next.corrections.moveNote(song, 1, next.note, -3.0)!!
        assertEquals(0 to 1.0, back.measure to back.note.offsetBeats)
        assertEquals(song.notes, back.corrections.applyTo(song).notes)
        // Nothing before the first bar or after the last.
        assertEquals(null, ScoreCorrections().moveNote(song, 0, note, -2.0))
        assertEquals(null, ScoreCorrections().moveNote(song, 1, ScoreCorrections.notesOf(song, 1)[0], 4.0))
    }

    @Test
    fun editingAWrittenMeasureFixesEveryRepeatOfIt() {
        val notes = ScoreCorrections.notesOf(song, 0).toMutableList()
        assertEquals(listOf(60, 62), notes.map { it.pitch })
        notes[1] = notes[1].copy(pitch = 64)                      // wrong pitch
        notes += EditedNote(67, 2.0, 2.0, Hand.RIGHT)              // missing note
        val fixed = ScoreCorrections().withMeasure(0, notes).applyTo(song)
        val m0 = fixed.notes.filter { it.measureIndex == 0 }.map { it.pitch to it.startBeat }
        val m1 = fixed.notes.filter { it.measureIndex == 1 }.map { it.pitch to it.startBeat }
        assertEquals(listOf(60 to 0.0, 64 to 1.0, 67 to 2.0), m0)
        assertEquals(listOf(60 to 4.0, 64 to 5.0, 67 to 6.0), m1)
        assertEquals(1, fixed.notes.count { it.measureIndex == 2 })
    }

    @Test
    fun deletingEveryNoteLeavesAnEmptyMeasure() {
        val fixed = ScoreCorrections().withMeasure(1, emptyList()).applyTo(song)
        assertTrue(fixed.notes.none { it.measureIndex == 2 })
        assertEquals(4, fixed.notes.size)
    }

    @Test
    fun tempoChangeScalesLaterTempos() {
        val fixed = ScoreCorrections(startBpm = 120.0).applyTo(song)
        assertEquals(listOf(120.0, 60.0), fixed.tempos.map { it.bpm })
    }

    @Test
    fun editedMeasuresCountAsReviewed() {
        val c = ScoreCorrections().withMeasure(1, emptyList()).markReviewed(0)
        assertEquals(setOf(0, 1), c.reviewed)
        assertEquals(setOf(0), c.withoutMeasure(1).markReviewed(1, false).reviewed)
    }
}

class PitchParseTest {
    @Test
    fun typedNoteNames() {
        assertEquals(73, Pitch.parseOrNull("c#5"))
        assertEquals(58, Pitch.parseOrNull("Bb3"))
        assertEquals(66, Pitch.parseOrNull("F♯4"))
        assertEquals(63, Pitch.parseOrNull("eb"))
        assertEquals(null, Pitch.parseOrNull("H2"))
        assertEquals(null, Pitch.parseOrNull("C9"))
    }
}
