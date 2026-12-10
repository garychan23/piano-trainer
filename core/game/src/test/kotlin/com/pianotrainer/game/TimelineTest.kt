package com.pianotrainer.game

import com.pianotrainer.model.Hand
import com.pianotrainer.model.KeySignature
import com.pianotrainer.model.Measure
import com.pianotrainer.model.Note
import com.pianotrainer.model.Pitch
import com.pianotrainer.model.Song
import com.pianotrainer.model.TempoChange
import com.pianotrainer.model.TimeSignature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineTest {
    private fun song(ts: TimeSignature = TimeSignature.COMMON, notes: List<Note>, measures: Int = 2, bpm: Double = 120.0) = Song(
        title = "t",
        notes = notes,
        measures = (0 until measures).map {
            Measure(it, it, "${it + 1}", it * ts.beatsPerMeasure, ts.beatsPerMeasure, ts, KeySignature(0))
        },
        tempos = listOf(TempoChange(0.0, bpm)),
    )

    @Test fun notesResolveToMilliseconds() {
        val t = Timeline(song(notes = listOf(Note(60, 1.0, 1.0, Hand.RIGHT), Note(48, 0.0, 4.0, Hand.LEFT))))
        assertEquals(0.0, t.notes[0].startMs, 1e-6)
        assertEquals(500.0, t.notes[1].startMs, 1e-6)
        assertEquals(992.0, t.notes[1].endMs, 1e-6) // 8 ms re-strike gap
        assertEquals(4000.0, t.lengthMs, 1e-6)
    }

    @Test fun repeatedNoteOffComesBeforeOn() {
        val t = Timeline(song(notes = listOf(Note(60, 0.0, 1.0, Hand.RIGHT), Note(60, 1.0, 1.0, Hand.RIGHT))))
        val ev = t.events(includeClicks = false)
        assertEquals(4, ev.size)
        assertTrue(ev.zipWithNext().all { (a, b) -> a.timeMs <= b.timeMs })
    }

    @Test fun clicksFollowMeter() {
        val simple = Timeline(song(TimeSignature(3, 4), notes = emptyList(), measures = 2))
        assertEquals(6, simple.beats.size)
        assertEquals(listOf(true, false, false, true, false, false), simple.beats.map { it.second })
        val compound = Timeline(song(TimeSignature(6, 8), notes = emptyList(), measures = 1))
        assertEquals(2, compound.beats.size) // dotted quarters
        assertEquals(750.0, compound.beats[1].first, 1e-6)
    }

    @Test fun measureLookup() {
        val t = Timeline(song(notes = emptyList(), measures = 3))
        assertEquals(0, t.measureIndexAt(0.0))
        assertEquals(1, t.measureIndexAt(2000.0))
        assertEquals(2, t.measureIndexAt(99999.0))
        assertEquals(4000.0, t.measureEndMs(1), 1e-6)
    }

    @Test fun keyboardFitsRangeOnWhiteKeys() {
        val kb = KeyboardLayout.forRange(Pitch.parse("C4"), Pitch.parse("G4"))
        assertFalse(Pitch.isBlackKey(kb.lowest))
        assertFalse(Pitch.isBlackKey(kb.highest))
        assertTrue(kb.lowest <= Pitch.parse("C4") - 2)
        assertTrue(kb.whiteKeyCount >= 15)
        val full = KeyboardLayout.forRange(21, 108)
        assertEquals(52, full.whiteKeyCount)
        // black key sits between its neighbours
        val cs = Pitch.parse("C#4")
        assertTrue(kb.keyLeft(cs) > kb.keyLeft(60) && kb.keyLeft(cs) < kb.keyLeft(62))
        assertEquals(60, kb.pitchAt(kb.keyCenter(60), inBlackKeyZone = false))
        assertEquals(cs, kb.pitchAt(kb.keyCenter(cs), inBlackKeyZone = true))
    }
}
