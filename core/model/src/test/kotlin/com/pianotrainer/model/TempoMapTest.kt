package com.pianotrainer.model

import org.junit.Assert.assertEquals
import org.junit.Test

class TempoMapTest {
    private val eps = 1e-6

    @Test fun constantTempo() {
        val map = TempoMap(listOf(TempoChange(0.0, 120.0)))
        assertEquals(0.0, map.beatToMs(0.0), eps)
        assertEquals(500.0, map.beatToMs(1.0), eps)
        assertEquals(4000.0, map.beatToMs(8.0), eps)
        assertEquals(8.0, map.msToBeat(4000.0), eps)
    }

    @Test fun tempoChangeMidway() {
        // 4 beats at 120 bpm (2 s), then 60 bpm (1 s per beat).
        val map = TempoMap(listOf(TempoChange(0.0, 120.0), TempoChange(4.0, 60.0)))
        assertEquals(2000.0, map.beatToMs(4.0), eps)
        assertEquals(3000.0, map.beatToMs(5.0), eps)
        assertEquals(5.0, map.msToBeat(3000.0), eps)
        assertEquals(2.0, map.msToBeat(1000.0), eps)
        assertEquals(1500.0, map.durationMs(3.0, 2.0), eps) // 0.5 s + 1 s
        assertEquals(60.0, map.bpmAt(4.0), eps)
        assertEquals(120.0, map.bpmAt(3.999), eps)
    }

    @Test fun roundTripIsStable() {
        val map = TempoMap(listOf(TempoChange(0.0, 97.0), TempoChange(3.5, 141.0), TempoChange(10.0, 72.5)))
        for (i in 0..200) {
            val beat = i * 0.1
            assertEquals(beat, map.msToBeat(map.beatToMs(beat)), 1e-9)
        }
    }

    @Test fun firstTempoAfterZeroIsExtendedBackwards() {
        val map = TempoMap(listOf(TempoChange(2.0, 60.0)))
        assertEquals(1000.0, map.beatToMs(1.0), eps)
    }

    @Test fun pitchNames() {
        assertEquals(60, Pitch.parse("C4"))
        assertEquals(66, Pitch.parse("F#4"))
        assertEquals(58, Pitch.parse("Bb3"))
        assertEquals(21, Pitch.parse("A0"))
        assertEquals("C#5", Pitch.name(73))
    }

    @Test fun timeSignatureLength() {
        assertEquals(3.0, TimeSignature(3, 4).beatsPerMeasure, eps)
        assertEquals(6.0, TimeSignature(12, 8).beatsPerMeasure, eps)
        assertEquals(2.0, TimeSignature(2, 2).beatsPerMeasure * 0.5, eps)
    }
}
