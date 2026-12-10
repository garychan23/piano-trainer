package com.pianotrainer.game

import com.pianotrainer.input.MidiByteParser
import com.pianotrainer.input.NoteEvent
import com.pianotrainer.importer.MidiFileParser

/**
 * Test harness: replays a recorded performance through the same input pipeline the app
 * uses (raw MIDI bytes -> [MidiByteParser] -> latency correction -> [ScoringEngine]).
 *
 * A recorded performance is a Standard MIDI File of what was played, with its time zero
 * at the song's time zero. Recordings of the microphone path join this in milestone 5.
 */
object PerformanceReplay {

    /** Converts a recorded SMF into the raw byte packets a MIDI device would have sent, with nanosecond timestamps. */
    fun smfToPackets(smf: ByteArray): List<Pair<Long, ByteArray>> {
        val song = MidiFileParser().parse(smf)
        val packets = ArrayList<Pair<Long, ByteArray>>()
        for (n in song.notes) {
            val on = song.tempoMap.beatToMs(n.startBeat)
            val off = song.tempoMap.beatToMs(n.endBeat)
            packets += (on * 1e6).toLong() to byteArrayOf(0x90.toByte(), n.pitch.toByte(), n.velocity.toByte())
            packets += (off * 1e6).toLong() to byteArrayOf(0x80.toByte(), n.pitch.toByte(), 0)
        }
        packets.sortBy { it.first }
        return packets
    }

    /**
     * Feeds packets through the parser and scorer. [inputLatencyMs] is added to each packet's
     * time (simulating the device) and [calibrationOffsetMs] is subtracted (what the app's
     * calibration would correct).
     */
    fun replay(
        timeline: Timeline,
        packets: List<Pair<Long, ByteArray>>,
        config: ScoringConfig = ScoringConfig(),
        inputLatencyMs: Double = 0.0,
        calibrationOffsetMs: Double = 0.0,
    ): ScoringEngine {
        val engine = ScoringEngine(timeline, config)
        val parser = MidiByteParser { ev ->
            if (ev is NoteEvent.On) engine.onNoteOn(ev.pitch, ev.velocity, ev.timeNanos / 1e6 - calibrationOffsetMs)
        }
        for ((t, bytes) in packets) {
            val arrival = t + (inputLatencyMs * 1e6).toLong()
            engine.advance(arrival / 1e6 - calibrationOffsetMs - config.goodMs)
            parser.feed(bytes, 0, bytes.size, arrival)
        }
        engine.advance(Double.MAX_VALUE)
        return engine
    }
}
