package com.pianotrainer.game

import com.pianotrainer.importer.SongImporter
import com.pianotrainer.model.Hand
import com.pianotrainer.model.KeySignature
import com.pianotrainer.model.Measure
import com.pianotrainer.model.Note
import com.pianotrainer.model.Song
import com.pianotrainer.model.TempoChange
import com.pianotrainer.model.TimeSignature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class ScoringTest {
    /** 4/4 at 120 bpm: one quarter = 500 ms. Notes on every beat. */
    private fun timeline(pitches: List<Int>, hands: List<Hand> = pitches.map { Hand.RIGHT }, velocities: List<Int>? = null): Timeline {
        val ts = TimeSignature.COMMON
        val notes = pitches.mapIndexed { i, p -> Note(p, i.toDouble(), 1.0, hands[i], velocities?.get(i) ?: 80, i / 4) }
        val measures = (0 until (pitches.size + 3) / 4).map { Measure(it, it, "${it + 1}", it * 4.0, 4.0, ts, KeySignature(0)) }
        return Timeline(Song("t", null, notes, measures, listOf(TempoChange(0.0, 120.0))))
    }

    @Test fun windowsAtTheirEdges() {
        val tl = timeline(listOf(60, 62, 64, 65, 67))
        val e = ScoringEngine(tl)
        assertEquals(Judgement.PERFECT, (e.onNoteOn(60, 80, 50.0) as HitResult.Hit).judgement)        // +50 = Perfect
        assertEquals(Judgement.GOOD, (e.onNoteOn(62, 80, 500.0 - 51.0) as HitResult.Hit).judgement)   // -51 = Good
        assertEquals(Judgement.GOOD, (e.onNoteOn(64, 80, 1000.0 + 100.0) as HitResult.Hit).judgement) // +100 = Good
        assertTrue(e.onNoteOn(65, 80, 1500.0 + 101.0) is HitResult.Extra)                              // +101 = too late
        e.advance(10_000.0)
        val s = e.stats()
        assertEquals(1, s.perfect); assertEquals(2, s.good); assertEquals(2, s.miss); assertEquals(1, s.extra)
        assertEquals(60.0, s.accuracy, 1e-9)
    }

    @Test fun wrongPitchIsMissPlusExtra() {
        val e = ScoringEngine(timeline(listOf(60)))
        assertTrue(e.onNoteOn(61, 80, 0.0) is HitResult.Extra)
        e.advance(1000.0)
        assertEquals(Judgement.MISS.ordinal, e.judgements[0])
        assertEquals(1, e.stats().extra)
        assertEquals(0, e.stats().combo)
    }

    @Test fun customWindows() {
        val e = ScoringEngine(timeline(listOf(60, 60)), ScoringConfig(perfectMs = 20.0, goodMs = 40.0))
        assertEquals(Judgement.GOOD, (e.onNoteOn(60, 80, 30.0) as HitResult.Hit).judgement)
        assertTrue(e.onNoteOn(60, 80, 500.0 + 45.0) is HitResult.Extra)
    }

    @Test fun chordsAndRepeatedPitchPickClosestNote() {
        // Same pitch on beats 0 and 1.
        val tl = timeline(listOf(60, 60))
        val e = ScoringEngine(tl)
        val hit = e.onNoteOn(60, 80, 480.0) as HitResult.Hit
        assertEquals(1, hit.noteIndex) // closer to the second C
        e.advance(5000.0)
        assertEquals(Judgement.MISS.ordinal, e.judgements[0])
    }

    @Test fun comboAndReset() {
        val e = ScoringEngine(timeline(listOf(60, 62, 64, 65)))
        e.onNoteOn(60, 80, 0.0); e.onNoteOn(62, 80, 500.0); e.onNoteOn(64, 80, 1000.0)
        assertEquals(3, e.stats().combo)
        e.advance(3000.0) // 65 missed
        assertEquals(0, e.stats().combo)
        assertEquals(3, e.stats().maxCombo)
        e.resetFrom(900.0)
        assertEquals(-1, e.judgements[2]); assertEquals(-1, e.judgements[3])
        assertEquals(0, e.judgements[0])
    }

    @Test fun onlySelectedHandsAreScored() {
        val tl = timeline(listOf(60, 48), listOf(Hand.RIGHT, Hand.LEFT))
        val e = ScoringEngine(tl, hands = setOf(Hand.RIGHT))
        e.onNoteOn(60, 80, 0.0)
        e.advance(5000.0)
        assertEquals(1, e.stats().judged)
        assertEquals(1, e.totalScoredNotes)
    }

    @Test fun summaryTendencyHardestMeasureAndDynamics() {
        val tl = timeline(List(8) { 60 + it }, velocities = listOf(40, 40, 40, 40, 110, 110, 110, 110))
        val e = ScoringEngine(tl)
        // Measure 1: all hit 30 ms late, softly. Measure 2: two misses, the rest late and loud.
        for (i in 0 until 4) e.onNoteOn(60 + i, 45, i * 500.0 + 30.0)
        e.onNoteOn(64, 100, 2000.0 + 30.0); e.onNoteOn(65, 105, 2500.0 + 30.0)
        e.advance(10_000.0)
        val s = e.summary()
        assertEquals(30.0, s.meanOffsetMs!!, 1e-9)
        assertEquals("2", s.hardestMeasures.first().number)
        assertEquals(2, s.hardestMeasures.first().misses)
        val d = assertNotNullAndGet(s.dynamics)
        assertTrue(d.correlation!! > 0.9)
        assertEquals(45.0, d.byLevel[40]!!, 1e-9)
    }

    private fun <T> assertNotNullAndGet(v: T?): T { assertNotNull(v); return v!! }

    // ------------------------------------------------------------------ replay harness

    private fun smf(ppq: Int, bpm: Int, notes: List<Triple<Int, Int, Int>>): ByteArray { // (pitch, startTick, lenTicks)
        data class Ev(val tick: Int, val bytes: IntArray)
        val evs = notes.flatMap { (p, s, l) -> listOf(Ev(s, intArrayOf(0x90, p, 90)), Ev(s + l, intArrayOf(0x80, p, 0))) }.sortedBy { it.tick }
        val trk = ByteArrayOutputStream()
        fun vlq(v: Int) { var buf = v and 0x7F; var x = v shr 7; while (x > 0) { buf = (buf shl 8) or ((x and 0x7F) or 0x80); x = x shr 7 }; while (true) { trk.write(buf and 0xFF); if (buf and 0x80 != 0) buf = buf shr 8 else break } }
        val us = 60_000_000 / bpm
        vlq(0); trk.write(byteArrayOf(0xFF.toByte(), 0x51, 3, (us shr 16).toByte(), (us shr 8).toByte(), us.toByte()))
        var last = 0
        for (e in evs) { vlq(e.tick - last); last = e.tick; e.bytes.forEach { trk.write(it) } }
        vlq(0); trk.write(byteArrayOf(0xFF.toByte(), 0x2F, 0))
        val o = ByteArrayOutputStream()
        fun u32(v: Int) { o.write(v ushr 24); o.write(v ushr 16 and 0xFF); o.write(v ushr 8 and 0xFF); o.write(v and 0xFF) }
        o.write("MThd".toByteArray()); u32(6); o.write(byteArrayOf(0, 0, 0, 1, (ppq shr 8).toByte(), ppq.toByte()))
        o.write("MTrk".toByteArray()); u32(trk.size()); o.write(trk.toByteArray())
        return o.toByteArray()
    }

    private fun bundled(name: String): Timeline {
        val dir = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/assets/songs") }.first { it.isDirectory || it.parentFile == null }
        return Timeline(SongImporter.import(name, File(dir, name).readBytes()))
    }

    @Test fun replayPerfectPerformanceOfOdeToJoyThroughInputPipeline() {
        val tl = bundled("ode_to_joy.musicxml")
        // Record a "performance" that plays every note exactly, then replay it as raw MIDI bytes.
        val ppq = 480
        val msPerTick = 60_000.0 / 100 / ppq // song tempo is 100 bpm
        val perf = smf(ppq, 100, tl.notes.map { Triple(it.pitch, (it.startMs / msPerTick).toInt(), 200) })
        val engine = PerformanceReplay.replay(tl, PerformanceReplay.smfToPackets(perf))
        val s = engine.stats()
        assertEquals(tl.notes.size, s.perfect)
        assertEquals(0, s.miss); assertEquals(0, s.extra)
    }

    @Test fun replayWithDeviceLatencyNeedsCalibration() {
        val tl = bundled("twinkle_twinkle.musicxml")
        val packets = PerformanceReplay.smfToPackets(
            smf(480, 90, tl.notes.map { Triple(it.pitch, (it.startMs / (60_000.0 / 90 / 480)).toInt(), 200) }),
        )
        // 80 ms Bluetooth latency uncorrected: everything is late but still inside Good.
        val uncorrected = PerformanceReplay.replay(tl, packets, inputLatencyMs = 80.0).summary()
        assertEquals(0, uncorrected.stats.perfect)
        assertEquals(80.0, uncorrected.meanOffsetMs!!, 1.0)
        // The same latency with calibration applied: all Perfect again.
        val corrected = PerformanceReplay.replay(tl, packets, inputLatencyMs = 80.0, calibrationOffsetMs = 80.0).stats()
        assertEquals(tl.notes.size, corrected.perfect)
    }

    @Test fun replayWithWrongAndMissingNotes() {
        val tl = bundled("minuet_in_g.musicxml")
        val msPerTick = 60_000.0 / 110 / 480
        val played = tl.notes.mapIndexedNotNull { i, n ->
            when {
                i % 10 == 3 -> null                                                         // skipped
                i % 10 == 7 -> Triple(n.pitch + 1, (n.startMs / msPerTick).toInt(), 200)    // wrong key
                else -> Triple(n.pitch, (n.startMs / msPerTick).toInt(), 200)
            }
        }
        val s = PerformanceReplay.replay(tl, PerformanceReplay.smfToPackets(smf(480, 110, played))).stats()
        val skipped = tl.notes.indices.count { it % 10 == 3 }
        val wrong = tl.notes.indices.count { it % 10 == 7 }
        assertEquals(skipped + wrong, s.miss)
        assertTrue(s.extra in 1..wrong) // a wrong key can still match a nearby real note of that pitch
        assertEquals(tl.notes.size - skipped - wrong, s.perfect + s.good)
    }
}
