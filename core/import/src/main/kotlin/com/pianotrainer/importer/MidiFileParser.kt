package com.pianotrainer.importer

import com.pianotrainer.model.Hand
import com.pianotrainer.model.KeySignature
import com.pianotrainer.model.Measure
import com.pianotrainer.model.Note
import com.pianotrainer.model.Pitch
import com.pianotrainer.model.Song
import com.pianotrainer.model.TempoChange
import com.pianotrainer.model.TimeSignature

/**
 * Parses Standard MIDI Files (format 0 and 1) into a [Song].
 *
 * Hands: with two or more note tracks, the track with the higher average pitch is the
 * right hand and the others are the left. With a single track, channels are used the
 * same way, and failing that notes are split at middle C.
 */
class MidiFileParser {

    private class RawNote(val track: Int, val channel: Int, val pitch: Int, val velocity: Int, val startTick: Long, var endTick: Long = -1)

    fun parse(bytes: ByteArray, fallbackTitle: String = "Untitled"): Song {
        val r = Reader(bytes)
        if (r.ascii(4) != "MThd") throw ImportException("Not a MIDI file")
        val headerLen = r.u32()
        val format = r.u16()
        val trackCount = r.u16()
        val division = r.u16()
        r.skip(headerLen - 6)
        if (format > 1) throw ImportException("MIDI format $format isn't supported")
        if (division and 0x8000 != 0) throw ImportException("SMPTE-timed MIDI files aren't supported")
        val ppq = division.toDouble()

        val notes = mutableListOf<RawNote>()
        val tempos = mutableListOf<Pair<Long, Double>>()
        val timeSigs = mutableListOf<Pair<Long, TimeSignature>>()
        val keySigs = mutableListOf<Pair<Long, KeySignature>>()
        var title: String? = null
        var maxTick = 0L

        for (t in 0 until trackCount) {
            if (!r.hasRemaining(8)) break
            val id = r.ascii(4)
            val len = r.u32()
            if (id != "MTrk") { r.skip(len); continue }
            val end = r.pos + len
            var tick = 0L
            var running = 0
            val open = HashMap<Int, ArrayDeque<RawNote>>() // (channel shl 8 | pitch) -> stack
            while (r.pos < end) {
                tick += r.varLen()
                var status = r.u8()
                if (status < 0x80) { // running status
                    r.pos--
                    status = running
                } else if (status < 0xF0) {
                    running = status
                }
                when {
                    status == 0xFF -> {
                        val type = r.u8()
                        val l = r.varLen().toInt()
                        val data = r.bytes(l)
                        when (type) {
                            0x51 -> if (l == 3) {
                                val usPerQuarter = ((data[0].toInt() and 0xFF) shl 16) or ((data[1].toInt() and 0xFF) shl 8) or (data[2].toInt() and 0xFF)
                                if (usPerQuarter > 0) tempos += tick to 60_000_000.0 / usPerQuarter
                            }
                            0x58 -> if (l >= 2) timeSigs += tick to TimeSignature(data[0].toInt() and 0xFF, 1 shl (data[1].toInt() and 0xFF))
                            0x59 -> if (l >= 2) keySigs += tick to KeySignature(data[0].toInt(), data[1].toInt() == 1)
                            0x03 -> if (t == 0 && title == null) title = String(data, Charsets.ISO_8859_1).trim().ifBlank { null }
                            0x2F -> {}
                        }
                    }
                    status == 0xF0 || status == 0xF7 -> r.skip(r.varLen().toInt())
                    else -> {
                        val type = status and 0xF0
                        val ch = status and 0x0F
                        val d1 = r.u8()
                        val d2 = if (type == 0xC0 || type == 0xD0) 0 else r.u8()
                        val key = (ch shl 8) or d1
                        if (type == 0x90 && d2 > 0) {
                            val n = RawNote(t, ch, d1, d2, tick)
                            notes += n
                            open.getOrPut(key) { ArrayDeque() }.addLast(n)
                        } else if (type == 0x80 || (type == 0x90 && d2 == 0)) {
                            open[key]?.removeFirstOrNull()?.endTick = tick
                        }
                    }
                }
                maxTick = maxOf(maxTick, tick)
            }
            // Close any notes left hanging at the end of the track.
            open.values.forEach { q -> q.forEach { if (it.endTick < 0) it.endTick = tick } }
            r.pos = end
        }

        val valid = notes.filter { it.endTick > it.startTick && it.pitch in Pitch.A0..Pitch.C8 }
        val handOf = assignHands(valid)

        val tempoChanges = tempos.sortedBy { it.first }.map { TempoChange(it.first / ppq, it.second) }
            .ifEmpty { listOf(TempoChange(0.0, Song.DEFAULT_BPM)) }

        val measures = buildMeasures(maxTick / ppq, timeSigs.map { it.first / ppq to it.second }, keySigs.map { it.first / ppq to it.second })
        fun measureIndexAt(beat: Double): Int {
            var lo = 0; var hi = measures.size - 1
            while (lo < hi) { val mid = (lo + hi + 1) ushr 1; if (measures[mid].startBeat <= beat + 1e-9) lo = mid else hi = mid - 1 }
            return lo
        }

        val songNotes = valid.map {
            val start = it.startTick / ppq
            Note(it.pitch, start, (it.endTick - it.startTick) / ppq, handOf(it), it.velocity, measureIndexAt(start))
        }.sortedWith(compareBy({ it.startBeat }, { it.pitch }))

        return Song(title ?: fallbackTitle, null, songNotes, measures, tempoChanges)
    }

    private fun assignHands(notes: List<RawNote>): (RawNote) -> Hand {
        val byTrack = notes.groupBy { it.track }
        if (byTrack.size >= 2) {
            val right = byTrack.maxBy { (_, list) -> list.map { it.pitch }.average() }.key
            return { if (it.track == right) Hand.RIGHT else Hand.LEFT }
        }
        val byChannel = notes.groupBy { it.channel }
        if (byChannel.size >= 2) {
            val right = byChannel.maxBy { (_, list) -> list.map { it.pitch }.average() }.key
            return { if (it.channel == right) Hand.RIGHT else Hand.LEFT }
        }
        return { if (it.pitch >= Pitch.C4) Hand.RIGHT else Hand.LEFT }
    }

    private fun buildMeasures(
        lengthBeats: Double,
        timeSigs: List<Pair<Double, TimeSignature>>,
        keySigs: List<Pair<Double, KeySignature>>,
    ): List<Measure> {
        val ts = timeSigs.sortedBy { it.first }
        val ks = keySigs.sortedBy { it.first }
        val out = mutableListOf<Measure>()
        var beat = 0.0
        var i = 0
        do {
            val sig = ts.lastOrNull { it.first <= beat + 1e-9 }?.second ?: TimeSignature.COMMON
            val key = ks.lastOrNull { it.first <= beat + 1e-9 }?.second ?: KeySignature(0)
            var len = sig.beatsPerMeasure
            // A time signature change in the middle of a measure cuts the measure short.
            ts.firstOrNull { it.first > beat + 1e-9 && it.first < beat + len - 1e-9 }?.let { len = it.first - beat }
            out += Measure(i, i, (i + 1).toString(), beat, len, sig, key)
            beat += len
            i++
        } while (beat < lengthBeats - 1e-9 && i < 100_000)
        return out
    }

    private class Reader(private val b: ByteArray) {
        var pos = 0
        fun hasRemaining(n: Int) = pos + n <= b.size
        private fun need(n: Int) { if (pos + n > b.size) throw ImportException("MIDI file is truncated") }
        fun u8(): Int { need(1); return b[pos++].toInt() and 0xFF }
        fun u16(): Int = (u8() shl 8) or u8()
        fun u32(): Int = (u16() shl 16) or u16()
        fun skip(n: Int) { need(n); pos += n }
        fun bytes(n: Int): ByteArray { need(n); return b.copyOfRange(pos, pos + n).also { pos += n } }
        fun ascii(n: Int) = String(bytes(n), Charsets.US_ASCII)
        fun varLen(): Long {
            var v = 0L
            repeat(4) {
                val c = u8()
                v = (v shl 7) or (c and 0x7F).toLong()
                if (c and 0x80 == 0) return v
            }
            return v
        }
    }
}
