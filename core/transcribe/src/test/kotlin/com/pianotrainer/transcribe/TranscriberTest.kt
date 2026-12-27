package com.pianotrainer.transcribe

import com.pianotrainer.importer.SongImporter
import com.pianotrainer.input.NoteEvent
import com.pianotrainer.model.Hand
import com.pianotrainer.model.Song
import com.pianotrainer.model.TimeSignature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class TranscriberTest {
    private fun bundled(name: String): Song {
        val f = File("../../app/src/main/assets/songs/$name.musicxml")
        return SongImporter.import(f.name, f.readBytes())
    }

    /** Notes as (pitch, start beat, length in beats) at [bpm], played exactly. */
    private fun take(vararg notes: Triple<Int, Double, Double>, bpm: Double = 120.0, click: ClickTrack? = ClickTrack(bpm, TimeSignature.COMMON)) = Take(
        notes.sortedBy { it.second }.mapIndexed { i, (p, s, d) ->
            RecordedNote(i, p, 80, s * 60_000 / bpm, (s + d) * 60_000 / bpm - 15)
        },
        click = click,
    )

    private fun Score.events(hand: Hand, voice: Int = 1) =
        measures.map { m -> (if (hand == Hand.RIGHT) m.right else m.left).firstOrNull { it.voice == voice }?.events.orEmpty() }

    private fun checkBarsAddUp(s: Score) {
        for (m in s.measures) for (lines in m.staves) for (l in lines) {
            var t = 0
            for (e in l.events) {
                assertEquals("bar ${m.number} voice ${l.voice}", t, e.tick)
                if (!e.measureRest) assertEquals(e.ticks, e.value.ticks)
                t += e.ticks
            }
            assertEquals("bar ${m.number} voice ${l.voice} is full", m.ticks, t)
        }
    }

    @Test fun bundledSongsSurviveFreePlaying() {
        for ((name, bpm) in listOf("ode_to_joy" to 100.0, "minuet_in_g" to 104.0, "twinkle_twinkle" to 90.0)) {
            for (seed in 1L..5L) {
                val song = bundled(name)
                val p = Performer(seed).play(song, bpm)
                val r = score(song, p, TranscribeOptions())
                checkBarsAddUp(r.score)
                assertTrue("$name $seed rhythm ${r.rhythm}", r.rhythm >= 95)
                assertTrue("$name $seed hands ${r.hands}", r.hands >= 90)
            }
        }
    }

    @Test fun recognisesMeterAndKeyOfMinuet() {
        val s = score(bundled("minuet_in_g"), Performer(3).play(bundled("minuet_in_g"), 104.0), TranscribeOptions()).score
        assertEquals(TimeSignature(3, 4), s.timeSignature)
        assertEquals(1, s.fifths)
    }

    @Test fun metronomeRecordingRoundTripsThroughMusicXml() {
        val song = bundled("ode_to_joy")
        val ts = song.measures[0].timeSignature
        val take = Performer(7).play(song, 100.0, ClickTrack(100.0, ts)).take
        val s = Transcriber.transcribe(take, "Ode & <joy>")
        val back = SongImporter.import("x.musicxml", MusicXmlWriter.write(s).toByteArray())
        assertEquals("Ode & <joy>", back.title)
        assertEquals(100.0, back.tempoMap.bpmAt(0.0), 0.01)
        assertEquals(take.notes.size, back.notes.size)
        assertEquals(s.measures.size, back.measures.size)
        val want = song.notes.map { it.pitch to it.startBeat }.toSet()
        val got = back.notes.map { it.pitch to it.startBeat }.toSet()
        assertTrue("${(want - got).size} of ${want.size} moved", (want - got).size <= want.size / 50)
        // How hard each key was struck is kept too.
        assertTrue(back.notes.map { it.velocity }.distinct().size > 5)
    }

    @Test fun longNotesAreTiedOverTheBarLine() {
        val s = Transcriber.transcribe(take(Triple(72, 3.0, 2.0), Triple(74, 5.0, 3.0)), "t")
        checkBarsAddUp(s)
        val bars = s.events(Hand.RIGHT)
        assertTrue(bars[0].last().notes.single().tieStart)
        assertTrue(bars[1].first().notes.single().tieStop)
        assertEquals(NoteValue(NoteType.HALF, dotted = true), bars[1][1].value)
    }

    @Test fun writesTriplets() {
        val third = 1.0 / 3
        val s = Transcriber.transcribe(take(Triple(72, 0.0, third), Triple(74, third, third), Triple(76, 2 * third, third), Triple(77, 1.0, 1.0), Triple(79, 2.0, 2.0)), "t")
        checkBarsAddUp(s)
        val e = s.events(Hand.RIGHT)[0]
        assertEquals(listOf(8, 8, 8, 24, 48), e.map { it.ticks })
        assertEquals(1, e.take(3).map { it.tupletGroup }.distinct().size)
        assertTrue(MusicXmlWriter.write(s).contains("<actual-notes>3</actual-notes>"))
        val plain = Transcriber.transcribe(take(Triple(72, 0.0, third), Triple(74, third, third), Triple(76, 2 * third, third)), "t", TranscribeOptions(triplets = false))
        assertTrue(plain.events(Hand.RIGHT)[0].none { it.value.triplet })
    }

    @Test fun heldNoteUnderMovingNotesGetsItsOwnVoice() {
        val s = Transcriber.transcribe(
            take(Triple(64, 0.0, 4.0), Triple(72, 0.0, 1.0), Triple(74, 1.0, 1.0), Triple(76, 2.0, 1.0), Triple(77, 3.0, 1.0)), "t", TranscribeOptions(splitAt = 60),
        )
        checkBarsAddUp(s)
        assertEquals(listOf(24, 24, 24, 24), s.events(Hand.RIGHT, 1)[0].map { it.ticks })
        assertEquals(listOf(96), s.events(Hand.RIGHT, 2)[0].map { it.ticks })
    }

    @Test fun compoundTimeUsesThreeEighthsPerBeat() {
        val notes = (0 until 12).map { Triple(60 + it, it * 0.5, 0.5) }.toTypedArray()
        val s = Transcriber.transcribe(take(*notes, click = ClickTrack(120.0, TimeSignature(6, 8))), "t", TranscribeOptions(splitAt = 60))
        checkBarsAddUp(s)
        assertEquals(2, s.measures.size)
        assertEquals(2, s.events(Hand.RIGHT)[0].map { it.beamGroup }.distinct().size)
    }

    @Test fun movingTheBarLinesMakesAPickupBar() {
        val notes = (0 until 9).map { Triple(72, it.toDouble(), 1.0) }.toTypedArray()
        val s = Transcriber.transcribe(take(*notes), "t", TranscribeOptions(barShift = 1))
        checkBarsAddUp(s)
        assertTrue(s.measures[0].pickup)
        assertEquals(TPQ, s.measures[0].ticks)
        assertEquals(1, s.measures[1].number)
        val back = SongImporter.import("x.musicxml", MusicXmlWriter.write(s).toByteArray())
        assertEquals(1.0, back.measures[1].startBeat, 1e-6)
    }

    @Test fun halfAndDoubleTempoCanBeChosen() {
        val notes = (0 until 32).map { Triple(60 + it % 12, it.toDouble(), 1.0) }.toTypedArray()
        val t = take(*notes, bpm = 100.0, click = null)
        for (target in listOf(50.0, 100.0, 200.0)) {
            val s = Transcriber.transcribe(t, "t", TranscribeOptions(quarterBpm = target))
            checkBarsAddUp(s)
            assertEquals(target, s.quarterBpm, target * 0.05)
        }
    }

    @Test fun editsAreApplied() {
        val t = take(Triple(72, 0.0, 1.0), Triple(74, 1.0, 1.0), Triple(76, 2.0, 1.0))
        val s = Transcriber.transcribe(t, "t", TranscribeOptions(removed = setOf(1), hands = mapOf(2 to Hand.LEFT)))
        assertEquals(listOf(72), s.events(Hand.RIGHT).flatten().flatMap { it.notes }.map { it.pitch })
        assertEquals(listOf(76), s.events(Hand.LEFT).flatten().flatMap { it.notes }.map { it.pitch })
    }

    @Test fun spellsAccidentalsForTheKey() {
        assertEquals(Spelling(3, 1, 4), KeyFinder.spell(66, 0))   // F# in C
        assertEquals(Spelling(6, -1, 4), KeyFinder.spell(70, 0))  // Bb in C
        assertEquals(Spelling(4, -1, 4), KeyFinder.spell(66, -5)) // Gb in Db
        assertEquals(Spelling(6, 1, 3), KeyFinder.spell(60, 6))   // B# in F#
        for (f in -6..6) for (p in 21..108) {
            val s = KeyFinder.spell(p, f)
            assertEquals(p, (s.octave + 1) * 12 + intArrayOf(0, 2, 4, 5, 7, 9, 11)[s.step] + s.alter)
        }
        // B natural after B flat in one bar needs a sign; a repeat of it doesn't.
        val s = Transcriber.transcribe(take(Triple(70, 0.0, 1.0), Triple(71, 1.0, 1.0), Triple(71, 2.0, 1.0)), "t", TranscribeOptions(fifths = 0))
        assertEquals(listOf(true, true, false), s.events(Hand.RIGHT)[0].flatMap { it.notes }.map { it.showAccidental })
    }

    @Test fun oddTakesDontBreakAnything() {
        val empty = Transcriber.transcribe(Take(emptyList()), "t")
        checkBarsAddUp(empty)
        ScoreLayout(empty, 60f).layOut()
        for (bpm in listOf(null, 90.0)) for (seed in 0L until 60L) {
            val r = java.util.Random(seed)
            var t = 0.0
            val notes = (0 until 1 + r.nextInt(60)).map {
                t += if (r.nextInt(4) == 0) r.nextDouble() * 20 else r.nextDouble() * 900
                RecordedNote(it, 21 + r.nextInt(88), 1 + r.nextInt(127), t, t + 15 + r.nextDouble() * 4000)
            }
            val ts = listOf(TimeSignature(4, 4), TimeSignature(3, 4), TimeSignature(6, 8), TimeSignature(2, 4))[r.nextInt(4)]
            val finest = listOf(NoteType.EIGHTH, NoteType.SIXTEENTH, NoteType.THIRTY_SECOND)[r.nextInt(3)]
            val s = Transcriber.transcribe(Take(notes, listOf(PedalSpan(100.0, 5000.0)), bpm?.let { ClickTrack(it, ts) }), "t", TranscribeOptions(ts, finest = finest, barShift = r.nextInt(5) - 2, triplets = r.nextBoolean()))
            checkBarsAddUp(s)
            SongImporter.import("x.musicxml", MusicXmlWriter.write(s).toByteArray())
            for (w in listOf(45f, 100f)) {
                val laid = ScoreLayout(s, w).layOut()
                assertEquals(s.measures.size, laid.systems.sumOf { it.measures.size })
                assertTrue(laid.systems.flatMap { it.notes }.all { it.x in 0f..w && !it.y.isNaN() })
                assertTrue(ScoreLayout.paginate(laid, 150f).sumOf { it.systems.size } == laid.systems.size)
            }
        }
    }

    @Test fun recorderPairsKeysAndClosesHeldOnes() {
        val r = TakeRecorder()
        r.onEvent(NoteEvent.On(60, 80, 0), 0.0)
        r.onEvent(NoteEvent.On(60, 90, 0), 500.0) // struck again with no release seen
        r.onEvent(NoteEvent.Sustain(true, 0), 600.0)
        r.onEvent(NoteEvent.On(64, 70, 0), 700.0)
        r.onEvent(NoteEvent.Off(60, 0), 900.0)
        r.onEvent(NoteEvent.Off(61, 0), 950.0)    // never pressed
        assertEquals(setOf(64), r.heldKeys)
        val t = r.finish(2000.0)
        assertEquals(listOf(60 to 500.0, 60 to 900.0, 64 to 2000.0), t.notes.map { it.pitch to it.endMs })
        assertEquals(listOf(PedalSpan(600.0, 2000.0)), t.pedals)
        assertEquals(listOf(0, 1, 2), t.notes.map { it.id })
    }

    @Test fun warmUpDuringTheCountInIsIgnored() {
        val r = TakeRecorder(ClickTrack(100.0, TimeSignature.COMMON))
        r.onEvent(NoteEvent.On(60, 80, 0), -1500.0)
        r.onEvent(NoteEvent.Off(60, 0), -1200.0)
        r.onEvent(NoteEvent.On(62, 80, 0), -40.0) // a touch early for beat 1
        r.onEvent(NoteEvent.Off(62, 0), 500.0)
        val t = r.finish(1000.0)
        assertEquals(listOf(62), t.notes.map { it.pitch })
        assertFalse(abs(Transcriber.transcribe(t, "t").measures[0].right[0].events[0].tick) > 0)
    }
}
