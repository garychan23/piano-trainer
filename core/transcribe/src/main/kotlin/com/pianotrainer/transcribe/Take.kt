package com.pianotrainer.transcribe

import com.pianotrainer.input.NoteEvent
import com.pianotrainer.model.Hand
import com.pianotrainer.model.Note
import com.pianotrainer.model.Song
import com.pianotrainer.model.TempoChange
import com.pianotrainer.model.TimeSignature

/** One key press exactly as it was played. [id] stays the same however the take is written out. */
data class RecordedNote(val id: Int, val pitch: Int, val velocity: Int, val startMs: Double, val endMs: Double)

data class PedalSpan(val downMs: Double, val upMs: Double)

/** The metronome a take was played to. Time 0 of the take is the first beat of bar 1. */
data class ClickTrack(val quarterBpm: Double, val timeSignature: TimeSignature)

/** A finished recording: what the person played, untouched, so it can be written out again with other choices. */
data class Take(val notes: List<RecordedNote>, val pedals: List<PedalSpan> = emptyList(), val click: ClickTrack? = null) {
    val lengthMs: Double get() = notes.maxOfOrNull { it.endMs } ?: 0.0

    /** The recording as a playable song with its original timing (one beat is one second). */
    fun asPlayed(title: String): Song {
        val t0 = if (click == null) notes.minOfOrNull { it.startMs } ?: 0.0 else minOf(0.0, notes.minOfOrNull { it.startMs } ?: 0.0)
        return Song(
            title = title,
            notes = notes.map { n ->
                val sounding = pedals.firstOrNull { n.endMs >= it.downMs && n.endMs < it.upMs }?.upMs ?: n.endMs
                val restruck = notes.filter { it.pitch == n.pitch && it.startMs > n.startMs }.minOfOrNull { it.startMs }
                val end = minOf(sounding, restruck ?: sounding)
                Note(n.pitch, (n.startMs - t0) / 1000.0, ((end - n.startMs) / 1000.0).coerceAtLeast(0.03), Hand.RIGHT, n.velocity)
            }.sortedBy { it.startBeat },
            measures = emptyList(),
            tempos = listOf(TempoChange(0.0, 60.0)),
        )
    }
}

/**
 * Collects key presses into a [Take]. The caller converts each event's timestamp to take time (ms),
 * because that depends on whether the metronome's audio clock or the plain system clock is in charge.
 */
class TakeRecorder(private val click: ClickTrack? = null) {
    private class Open(val velocity: Int, val startMs: Double)

    private val open = HashMap<Int, Open>()
    private val done = mutableListOf<RecordedNote>()
    private val pedals = mutableListOf<PedalSpan>()
    private var pedalDownAt: Double? = null
    private var nextId = 0

    val noteCount: Int get() = done.size + open.size
    val heldKeys: Set<Int> get() = open.keys.toSet()

    fun onEvent(ev: NoteEvent, timeMs: Double) {
        when (ev) {
            is NoteEvent.On -> {
                close(ev.pitch, timeMs) // a key struck again without a release in between
                // Keys pressed well inside the count-in are warm-up; just before beat 1 is only playing early.
                if (click == null || timeMs > -EARLY_MS) open[ev.pitch] = Open(ev.velocity, timeMs)
            }
            is NoteEvent.Off -> close(ev.pitch, timeMs)
            is NoteEvent.Sustain -> {
                val down = pedalDownAt
                if (ev.down) { if (down == null) pedalDownAt = timeMs }
                else if (down != null) { pedals += PedalSpan(down, timeMs); pedalDownAt = null }
            }
        }
    }

    private fun close(pitch: Int, timeMs: Double) {
        val o = open.remove(pitch) ?: return
        done += RecordedNote(nextId++, pitch, o.velocity, o.startMs, maxOf(timeMs, o.startMs + 10.0))
    }

    /** Ends the take; keys and pedal still down are released at [timeMs]. */
    fun finish(timeMs: Double): Take {
        open.keys.toList().forEach { close(it, timeMs) }
        pedalDownAt?.let { pedals += PedalSpan(it, maxOf(timeMs, it)) }
        pedalDownAt = null
        val sorted = done.sortedWith(compareBy({ it.startMs }, { it.pitch })).mapIndexed { i, n -> n.copy(id = i) }
        return Take(sorted, pedals.toList(), click)
    }

    private companion object {
        const val EARLY_MS = 250.0
    }
}
