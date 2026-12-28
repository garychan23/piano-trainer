package com.pianotrainer.game

import com.pianotrainer.model.Hand
import com.pianotrainer.model.Note
import com.pianotrainer.model.Roll
import com.pianotrainer.model.Song
import com.pianotrainer.model.TempoChange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RolledChordTest {
    private fun song(roll: Roll?, beats: Double = 2.0) = Song(
        "t", notes = listOf(
            Note(48, 0.0, beats, Hand.LEFT, roll = roll.takeIf { it?.acrossHands == true }),
            Note(60, 0.0, beats, Hand.RIGHT, roll = roll), Note(64, 0.0, beats, Hand.RIGHT, roll = roll), Note(67, 0.0, beats, Hand.RIGHT, roll = roll),
            Note(72, beats, 1.0, Hand.RIGHT),
        ), measures = emptyList(), tempos = listOf(TempoChange(0.0, 60.0)),
    )

    private fun starts(t: Timeline) = t.notes.associate { it.pitch to it.startMs }

    @Test fun notesSoundOneAfterAnother() {
        assertEquals(mapOf(48 to 0.0, 60 to 0.0, 64 to 50.0, 67 to 100.0, 72 to 2000.0), starts(Timeline(song(Roll()))))
        assertEquals(mapOf(48 to 0.0, 60 to 100.0, 64 to 50.0, 67 to 0.0, 72 to 2000.0), starts(Timeline(song(Roll(down = true)))))
        assertEquals(mapOf(48 to 0.0, 60 to 50.0, 64 to 100.0, 67 to 150.0, 72 to 2000.0), starts(Timeline(song(Roll(acrossHands = true)))))
        assertEquals(0.0, starts(Timeline(song(null))).getValue(67), 0.0)
    }

    @Test fun shortChordsRollFasterAndIndexesFollowTheOrder() {
        val t = Timeline(song(Roll(), beats = 0.1))
        assertTrue(starts(t).getValue(67) <= 40.0)
        for (s in listOf(t, Timeline(song(Roll(down = true))))) assertEquals(s.notes.indices.toList(), s.notes.map { it.index })
    }

    @Test fun anyRollingSpeedCounts() {
        for (gap in listOf(0.0, 50.0, 130.0)) {
            val e = ScoringEngine(Timeline(song(Roll())), hands = setOf(Hand.RIGHT))
            listOf(60, 64, 67).forEachIndexed { i, p ->
                assertEquals("gap $gap", Judgement.PERFECT, (e.onNoteOn(p, 80, i * gap) as HitResult.Hit).judgement)
            }
            e.advance(1500.0)
            assertEquals(0, e.stats().miss)
        }
        val late = ScoringEngine(Timeline(song(Roll())), hands = setOf(Hand.RIGHT))
        assertTrue(late.onNoteOn(67, 80, 700.0) is HitResult.Extra)
        assertEquals(3, late.stats().miss)
        // A chord that isn't rolled still has to be struck together.
        assertTrue(ScoringEngine(Timeline(song(null))).onNoteOn(67, 80, 150.0) is HitResult.Extra)
    }
}
