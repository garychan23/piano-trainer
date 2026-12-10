package com.pianotrainer.importer

import com.pianotrainer.model.Hand
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream

class MidiFileParserTest {
    private val eps = 1e-6

    /** Minimal SMF writer for tests. */
    private class Track {
        val out = ByteArrayOutputStream()
        fun vlq(v: Int) {
            var buf = v and 0x7F
            var x = v shr 7
            while (x > 0) { buf = (buf shl 8) or ((x and 0x7F) or 0x80); x = x shr 7 }
            while (true) { out.write(buf and 0xFF); if (buf and 0x80 != 0) buf = buf shr 8 else break }
        }
        fun ev(delta: Int, vararg bytes: Int) { vlq(delta); bytes.forEach { out.write(it) } }
        fun bytes(): ByteArray { ev(0, 0xFF, 0x2F, 0); return out.toByteArray() }
    }

    private fun smf(ppq: Int, vararg tracks: ByteArray): ByteArray {
        val o = ByteArrayOutputStream()
        fun u32(v: Int) { o.write(v ushr 24); o.write(v ushr 16 and 0xFF); o.write(v ushr 8 and 0xFF); o.write(v and 0xFF) }
        fun u16(v: Int) { o.write(v ushr 8 and 0xFF); o.write(v and 0xFF) }
        o.write("MThd".toByteArray()); u32(6); u16(1); u16(tracks.size); u16(ppq)
        for (t in tracks) { o.write("MTrk".toByteArray()); u32(t.size); o.write(t) }
        return o.toByteArray()
    }

    @Test fun twoTracksTempoAndRunningStatus() {
        val conductor = Track().apply {
            ev(0, 0xFF, 0x03, 4, 'S'.code, 'o'.code, 'n'.code, 'g'.code)
            ev(0, 0xFF, 0x58, 4, 3, 2, 24, 8)                  // 3/4
            ev(0, 0xFF, 0x51, 3, 0x07, 0xA1, 0x20)             // 500000 us = 120 bpm
            ev(960, 0xFF, 0x51, 3, 0x0F, 0x42, 0x40)           // beat 2: 1000000 us = 60 bpm
        }.bytes()
        val right = Track().apply {
            ev(0, 0x90, 72, 100)
            ev(480, 72, 0)          // running status, note-on vel 0 = off
            ev(0, 76, 90)
            ev(480, 0x80, 76, 0)
        }.bytes()
        val left = Track().apply {
            ev(0, 0x91, 48, 70)
            ev(1440, 0x81, 48, 0)
        }.bytes()
        val song = MidiFileParser().parse(smf(480, conductor, right, left))
        assertEquals("Song", song.title)
        assertEquals(3, song.notes.size)
        val c5 = song.notes.single { it.pitch == 72 }
        assertEquals(Hand.RIGHT, c5.hand)
        assertEquals(1.0, c5.durationBeats, eps)
        assertEquals(100, c5.velocity)
        val e5 = song.notes.single { it.pitch == 76 }
        assertEquals(1.0, e5.startBeat, eps)
        val c3 = song.notes.single { it.pitch == 48 }
        assertEquals(Hand.LEFT, c3.hand)
        assertEquals(3.0, c3.durationBeats, eps)
        assertEquals(3.0, song.measures[0].durationBeats, eps)
        // 2 beats at 120 (1 s) + 1 beat at 60 (1 s)
        assertEquals(2000.0, song.tempoMap.beatToMs(3.0), eps)
    }

    @Test fun singleTrackSplitsAtMiddleC() {
        val t = Track().apply {
            ev(0, 0x90, 64, 80); ev(0, 0x90, 52, 80)
            ev(480, 0x80, 64, 0); ev(0, 0x80, 52, 0)
        }.bytes()
        val song = MidiFileParser().parse(smf(480, t))
        assertEquals(Hand.RIGHT, song.notes.single { it.pitch == 64 }.hand)
        assertEquals(Hand.LEFT, song.notes.single { it.pitch == 52 }.hand)
        assertEquals(SourceFormat.MIDI, SongImporter.detect("whatever.bin", smf(480, t)))
    }
}
