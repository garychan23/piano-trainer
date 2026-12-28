package com.pianotrainer.transcribe

import com.pianotrainer.importer.SongImporter
import com.pianotrainer.input.NoteEvent
import com.pianotrainer.model.Accent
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

    // ------------------------------------------------------------------ rolled chords and accents

    private fun note(id: Int, pitch: Int, start: Double, end: Double, velocity: Int = 70) = RecordedNote(id, pitch, velocity, start, end)

    /** Quarter notes at 120 with the chord on beat 3 (1000 ms) spread by [gap] ms a note. */
    private fun rolledTake(gap: Double, chord: List<Int> = listOf(60, 64, 67, 72), release: Double = 1950.0, click: ClickTrack? = ClickTrack(120.0, TimeSignature.COMMON)) = Take(
        listOf(note(0, 72, 0.0, 480.0), note(1, 74, 500.0, 980.0)) + chord.mapIndexed { i, p -> note(2 + i, p, 1000 + i * gap, release) } +
            note(9, 76, 2000.0, 2480.0) + note(10, 77, 2500.0, 2980.0),
        click = click,
    )

    @Test fun rolledChordIsWrittenAsOneChord() {
        for (gap in listOf(25.0, 45.0, 80.0)) {
            val s = Transcriber.transcribe(rolledTake(gap), "t", TranscribeOptions(splitAt = 55))
            checkBarsAddUp(s)
            val e = s.eventOf(2)!!
            assertEquals("gap $gap", listOf(60, 64, 67, 72), e.notes.map { it.pitch })
            assertEquals(48, e.tick)
            assertEquals(false, e.roll?.down)
            assertEquals(null, s.eventOf(0)!!.roll)
        }
        val down = Transcriber.transcribe(rolledTake(45.0, listOf(72, 67, 64, 60)), "t", TranscribeOptions(splitAt = 55))
        assertEquals(true, down.eventOf(2)!!.roll?.down)
        val off = Transcriber.transcribe(rolledTake(80.0), "t", TranscribeOptions(splitAt = 55, findRolls = false))
        assertEquals(null, off.eventOf(2)?.roll)
    }

    @Test fun struckChordsAndRunsAreNotRolls() {
        val struck = rolledTake(8.0)
        assertTrue(RollFinder.find(struck.notes).isEmpty())
        // A legato run: each key is let go as the next one goes down.
        val run = (0 until 12).map { note(it, 60 + it * 2, it * 70.0, it * 70.0 + 85) }
        assertTrue(RollFinder.find(run).isEmpty())
        // Broken chords held down with the fingers, but going on without a stop.
        val held = (0 until 16).map { note(it, 48 + (it % 4) * 4 + it / 4, it * 90.0, (it / 4 + 1) * 360.0 + 50) }
        assertTrue(RollFinder.find(held).isEmpty())
    }

    @Test fun rollThroughBothHandsAndRollInOneHand() {
        val both = rolledTake(45.0, listOf(43, 50, 58, 67, 71, 74))
        val s = Transcriber.transcribe(both, "t", TranscribeOptions(splitAt = 60))
        assertEquals(true, s.eventOf(2)!!.roll?.acrossHands)
        assertEquals(true, s.eventOf(5)!!.roll?.acrossHands)
        val back = SongImporter.import("x.musicxml", MusicXmlWriter.write(s).toByteArray())
        assertEquals(6, back.notes.count { it.roll?.acrossHands == true })
        // The left hand strikes two notes while the right hand rolls.
        val t = rolledTake(45.0)
        val one = Transcriber.transcribe(t.copy(notes = t.notes + note(20, 36, 1002.0, 1950.0) + note(21, 48, 1006.0, 1950.0)), "t", TranscribeOptions(splitAt = 55))
        assertEquals(false, one.eventOf(2)!!.roll?.acrossHands)
        assertEquals(null, one.eventOf(20)!!.roll)
    }

    @Test fun rollEndingOnTheBeatIsStillOnTheBeat() {
        val t = rolledTake(80.0)
        val early = t.copy(notes = t.notes.map { if (it.id in 2..5) it.copy(startMs = it.startMs - 240) else it }.map { if (it.id == 1) it.copy(endMs = 700.0) else it })
        val s = Transcriber.transcribe(early, "t", TranscribeOptions(splitAt = 55))
        assertEquals(48, s.eventOf(2)!!.tick)
    }

    @Test fun accentsAreFoundAndSurviveExport() {
        val notes = (0 until 16).map { note(it, 72 + it % 5, it * 500.0, it * 500.0 + 480, if (it == 6) 100 else 68 + it % 4 * 2) }
        val take = Take(notes, click = ClickTrack(120.0, TimeSignature.COMMON))
        val s = Transcriber.transcribe(take, "t")
        assertEquals(listOf(6), (0 until 16).filter { s.eventOf(it)!!.accent != null })
        val back = SongImporter.import("x.musicxml", MusicXmlWriter.write(s).toByteArray())
        assertEquals(listOf(6), back.notes.indices.filter { back.notes[it].accent == Accent.NORMAL })
        assertEquals("not made louder twice", 100, back.notes[6].velocity)
        // Put on and taken off by hand.
        val o = TranscribeOptions().edit(3) { it.copy(accent = AccentChoice.STRONG) }.edit(6) { it.copy(accent = AccentChoice.NONE) }
        val e = Transcriber.transcribe(take, "t", o)
        assertEquals(Accent.STRONG, e.eventOf(3)!!.accent)
        assertTrue(e.eventOf(3)!!.notes[0].velocity > 90)
        assertEquals(null, e.eventOf(6)!!.accent)
        assertTrue(e.eventOf(6)!!.notes[0].velocity < 80)
        assertTrue((0 until 16).none { Transcriber.transcribe(take, "t", TranscribeOptions(findAccents = false)).eventOf(it)!!.accent != null })
    }

    // ------------------------------------------------------------------ changing notes

    private val quarters = take(*(0 until 8).map { Triple(72 + it, it.toDouble(), 1.0) }.toTypedArray())

    @Test fun pitchTimeAndLengthCanBeChanged() {
        val o = TranscribeOptions(splitAt = 40).edit(1) { it.copy(pitch = 85) }.edit(2) { it.copy(shift = 12) }.edit(3) { it.copy(ticks = 12) }
        val s = Transcriber.transcribe(quarters, "t", o)
        checkBarsAddUp(s)
        assertEquals(85, s.eventOf(1)!!.notes.single().pitch)
        assertEquals(60, s.eventOf(2)!!.tick)
        assertEquals(12, s.places.getValue(2).ticks)
        assertEquals(12, s.eventOf(3)!!.ticks)
        assertEquals(48, s.places.getValue(2).playedTick)
        val back = SongImporter.import("x.musicxml", MusicXmlWriter.write(s).toByteArray())
        assertEquals(listOf(0.0, 1.0, 2.5, 3.0, 4.0, 5.0, 6.0, 7.0), back.notes.map { it.startBeat })
    }

    @Test fun notesCanBeAddedAndEditedAfterwards() {
        val first = Transcriber.transcribe(quarters, "t", TranscribeOptions(splitAt = 40))
        val (o, id) = TranscribeOptions(splitAt = 40).add(quarters, first, 48, 24, 64, Hand.RIGHT)!!
        val s = Transcriber.transcribe(quarters, "t", o)
        checkBarsAddUp(s)
        assertEquals(listOf(64, 74), s.eventOf(id)!!.notes.map { it.pitch })
        // It stays by its neighbour when that one is deleted and the bar lines move.
        val moved = Transcriber.transcribe(quarters, "t", o.copy(removed = setOf(2), barShift = 1).edit(id) { it.copy(pitch = 65, shift = 6) })
        checkBarsAddUp(moved)
        assertEquals(65, moved.eventOf(id)!!.notes.single().pitch)
        assertEquals(54, moved.places.getValue(id).tick)
        // Even with every played note gone.
        val alone = Transcriber.transcribe(quarters, "t", o.copy(removed = (0 until 8).toSet()))
        checkBarsAddUp(alone)
        assertEquals(listOf(id), alone.places.keys.toList())
        val none = Transcriber.transcribe(quarters, "t", o.copy(removed = (0 until 8).toSet() + id))
        checkBarsAddUp(none)
        val (again, _) = o.copy(removed = (0 until 8).toSet() + id).add(quarters, none, 0, 24, 60, Hand.LEFT)!!
        assertEquals(1, Transcriber.transcribe(quarters, "t", again).places.size)
    }

    @Test fun anyEditsLeaveFullBars() {
        val third = 1.0 / 3
        val t = take(*(0 until 6).map { Triple(72 + it, it * third, third) }.toTypedArray(), Triple(60, 2.0, 2.0), Triple(76, 2.0, 0.5), Triple(77, 2.5, 1.5), Triple(79, 4.0, 4.0))
        val rnd = java.util.Random(4)
        for (ts in listOf(null, TimeSignature(3, 4), TimeSignature(6, 8), TimeSignature(12, 8))) repeat(150) {
            var o = TranscribeOptions(timeSignature = ts, barShift = rnd.nextInt(3))
            repeat(1 + rnd.nextInt(5)) {
                val s = Transcriber.transcribe(t, "t", o)
                o = if (rnd.nextInt(3) == 0) o.add(t, s, rnd.nextInt(30) * 6, listOf(6, 9, 12, 18, 24, 36, 48, 72, 96, 144)[rnd.nextInt(10)], 50 + rnd.nextInt(40), Hand.entries[rnd.nextInt(2)])!!.first
                else o.edit(s.places.keys.random(kotlin.random.Random(rnd.nextInt()))) { e ->
                    e.copy(shift = e.shift + (rnd.nextInt(9) - 4) * 6, ticks = if (rnd.nextBoolean()) listOf(6, 9, 12, 18, 24, 36, 48, 72, 96)[rnd.nextInt(9)] else e.ticks,
                        accent = AccentChoice.entries.random(kotlin.random.Random(rnd.nextInt())), roll = RollChoice.entries.random(kotlin.random.Random(rnd.nextInt())))
                }
                if (rnd.nextInt(8) == 0) o = o.withBeatScaled(if (rnd.nextBoolean()) 2.0 else 0.5, s.playedBpm)
            }
            val s = Transcriber.transcribe(t, "t", o)
            checkBarsAddUp(s)
            for (w in listOf(40f, 100f)) ScoreLayout(s, w).layOut()
            val back = SongImporter.import("x.musicxml", MusicXmlWriter.write(s).toByteArray())
            assertTrue(back.notes.isNotEmpty())
        }
    }

    @Test fun listeningAsPlayedUsesTheCorrections() {
        val s = Transcriber.transcribe(quarters, "t")
        val (o, _) = TranscribeOptions(removed = setOf(0)).edit(1) { it.copy(pitch = 90) }.add(quarters, s, 60, 12, 50, Hand.LEFT)!!
        val t = quarters.corrected(o, s.playedBpm)
        assertEquals(8, t.notes.size)
        assertEquals(90, t.notes.single { it.id == 1 }.pitch)
        val added = t.notes.single { it.pitch == 50 }
        assertEquals(1250.0, added.startMs, 1.0)
        assertEquals(1500.0, added.endMs, 1.0)
    }

    // ------------------------------------------------------------------ tempo, 12/8, clefs

    @Test fun typedTempoOnlyChangesTheSpeed() {
        val a = Transcriber.transcribe(quarters, "t")
        val b = Transcriber.transcribe(quarters, "t", TranscribeOptions(markedBpm = 76.0))
        assertEquals(a.measures, b.measures)
        assertEquals(76.0, b.quarterBpm, 0.0)
        assertEquals(120.0, b.playedBpm, 0.0)
        assertEquals(76.0, SongImporter.import("x.musicxml", MusicXmlWriter.write(b).toByteArray()).tempoMap.bpmAt(0.0), 0.01)
    }

    @Test fun twelveEight() {
        val eighths = (0 until 24).map { Triple(60 + it, it * 0.5, 0.5) }.toTypedArray()
        val s = Transcriber.transcribe(take(*eighths, click = ClickTrack(120.0, TimeSignature(12, 8))), "t", TranscribeOptions(splitAt = 40))
        checkBarsAddUp(s)
        assertEquals(2, s.measures.size)
        assertEquals(144, s.measures[0].ticks)
        assertEquals(4, s.events(Hand.RIGHT)[0].map { it.beamGroup }.distinct().size)
        // A note lasting the whole bar, and one across the middle of the bar.
        val long = Transcriber.transcribe(take(Triple(60, 0.0, 6.0), Triple(62, 6.0, 1.5), Triple(64, 7.5, 3.0), Triple(65, 10.5, 1.5), click = ClickTrack(120.0, TimeSignature(12, 8))), "t", TranscribeOptions(splitAt = 40))
        checkBarsAddUp(long)
        assertEquals(NoteValue(NoteType.WHOLE, dotted = true), long.events(Hand.RIGHT)[0].single().value)
        assertEquals(listOf(36, 36, 36, 36), long.events(Hand.RIGHT)[1].map { it.ticks })
        val back = SongImporter.import("x.musicxml", MusicXmlWriter.write(s).toByteArray())
        assertEquals(TimeSignature(12, 8), back.measures[0].timeSignature)
    }

    @Test fun tripletsOverAFourFourClickBecomeTwelveEight() {
        val third = 1.0 / 3
        val t = take(*(0 until 24).map { Triple(60 + it, it * third, third) }.toTypedArray())
        val s = Transcriber.transcribe(t, "t", TranscribeOptions(timeSignature = TimeSignature(12, 8), splitAt = 40))
        checkBarsAddUp(s)
        assertEquals(2, s.measures.size)
        assertTrue(s.events(Hand.RIGHT).flatten().all { it.value == NoteValue(NoteType.EIGHTH) })
        assertEquals("four beats at 120", 180.0, s.quarterBpm, 0.0)
    }

    @Test fun bothStavesCanBeTreble() {
        val t = take(Triple(76, 0.0, 4.0), Triple(48, 0.0, 4.0))
        for ((clef, change) in listOf(Clef.TREBLE to 0, Clef.TREBLE_8VB to -1)) {
            val s = Transcriber.transcribe(t, "t", TranscribeOptions(lowerClef = clef))
            val xml = MusicXmlWriter.write(s)
            assertTrue(xml.contains("<clef number=\"2\"><sign>G</sign><line>2</line>" + if (change != 0) "<clef-octave-change>-1</clef-octave-change>" else "</clef>"))
            // It still sounds the same and still belongs to the left hand.
            val back = SongImporter.import("x.musicxml", xml.toByteArray())
            assertEquals(listOf(48), back.notesFor(Hand.LEFT).map { it.pitch })
            val glyphs = ScoreLayout(s, 60f).layOut().systems[0].marks.filterIsInstance<Mark.Glyph>().map { it.code }
            assertFalse(Smufl.F_CLEF in glyphs)
        }
    }

    @Test fun anEightVaLineWritesTheUpperStaffAnOctaveLower() {
        val t = take(Triple(96, 0.0, 4.0), Triple(48, 0.0, 4.0))
        val plain = Transcriber.transcribe(t, "t", TranscribeOptions())
        val s = Transcriber.transcribe(t, "t", TranscribeOptions(ottava = true))
        val xml = MusicXmlWriter.write(s)
        assertTrue(xml.contains("<octave-shift type=\"down\"") && xml.contains("<octave-shift type=\"stop\""))
        assertEquals(setOf(48, 96), SongImporter.import("x.musicxml", xml.toByteArray()).notes.map { it.pitch }.toSet())
        // C7 needs ledger lines without the line; with it, it sits seven steps lower.
        fun height(x: Score) = ScoreLayout(x, 60f).layOut().systems[0].let { sys -> sys.notes.first { it.pitch == 48 }.y - sys.notes.first { it.pitch == 96 }.y }
        assertTrue(height(plain) > height(s))
        assertTrue(ScoreLayout(s, 60f).layOut().systems[0].marks.any { it is Mark.Glyph && it.code == Smufl.OTTAVA_ALTA })
        for (n in ScoreLayout(s, 60f).layOut().systems[0].notes.filter { it.pitch == 96 }) {
            assertEquals(7 * 7, ScoreLayout(s, 60f).layOut().systems[0].placeAt(n.x, n.y, 12)!!.diatonic)
        }
    }

    @Test fun tappingTheStaffFindsTheRightPlace() {
        for (clef in Clef.entries - Clef.TREBLE_8VA) {
            val left = when (clef) { Clef.BASS -> 48; Clef.TREBLE -> 67; else -> 55 }
            val t = take(*(0 until 8).flatMap { listOf(Triple(72 + it, it.toDouble(), 1.0), Triple(left + it % 3, it.toDouble(), 1.0)) }.toTypedArray())
            val s = Transcriber.transcribe(t, "t", TranscribeOptions(splitAt = 71, lowerClef = clef))
            for (sys in ScoreLayout(s, 60f).layOut().systems) for (n in sys.notes) {
                val p = sys.placeAt(n.x, n.y, 12)!!
                val place = s.places.getValue(n.sourceId)
                assertEquals(place.tick, s.measures[p.measure].start + p.tick)
                assertEquals(place.hand, p.hand)
                assertEquals(s.eventOf(n.sourceId)!!.notes.first { it.sourceId == n.sourceId }.spelling.diatonic, p.diatonic)
            }
        }
    }
}
