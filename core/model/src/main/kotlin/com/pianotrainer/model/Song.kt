package com.pianotrainer.model

import kotlin.math.roundToInt

/**
 * Which hand plays a note. Treble staff = RIGHT, bass staff = LEFT (per the spec),
 * with clef/track heuristics for files that don't use a grand staff.
 */
enum class Hand { RIGHT, LEFT }

/** A sign asking for a note to be played louder than those around it. */
enum class Accent(private val factor: Double) {
    /** The usual ">" sign. */
    NORMAL(1.2),
    /** The heavier "^" sign (marcato). */
    STRONG(1.35);

    /** How hard to strike a note that would otherwise be played at [velocity]. */
    fun applyTo(velocity: Int): Int = (velocity * factor + 6).toInt().coerceIn(1, 127)

    /** The other way round: how hard a note accented to [velocity] would be struck without the sign. */
    fun removeFrom(velocity: Int): Int = ((velocity - 6) / factor).roundToInt().coerceIn(1, 127)
}

/** A rolled (arpeggiated) chord: its notes are struck one after another instead of together. */
data class Roll(
    /** From the top note down; most rolls go up. */
    val down: Boolean = false,
    /** One roll running through both hands, instead of each hand rolling its own notes. */
    val acrossHands: Boolean = false,
)

/**
 * One note in the performance timeline.
 *
 * All positions are measured in quarter-note beats from the start of the song
 * *as performed* (repeats unrolled), so the game engine never needs to know about
 * repeats or time signatures to place a note.
 */
data class Note(
    /** MIDI note number, 21 (A0) .. 108 (C8). */
    val pitch: Int,
    /** Start position in quarter-note beats. */
    val startBeat: Double,
    /** Length in quarter-note beats (ties already merged). */
    val durationBeats: Double,
    val hand: Hand,
    /** MIDI velocity 1..127, derived from dynamics or from the MIDI file. */
    val velocity: Int = DEFAULT_VELOCITY,
    /** Index into [Song.measures] (performance order). */
    val measureIndex: Int = 0,
    val voice: Int = 1,
    /** The accent sign on the note, if any. [velocity] already allows for it. */
    val accent: Accent? = null,
    /** Set when the note belongs to a rolled chord. [startBeat] is still where the chord is written. */
    val roll: Roll? = null,
) {
    val endBeat: Double get() = startBeat + durationBeats

    companion object {
        const val DEFAULT_VELOCITY = 80
    }
}

/** A tempo in quarter notes per minute, starting at [beat]. */
data class TempoChange(val beat: Double, val bpm: Double)

data class TimeSignature(val numerator: Int, val denominator: Int) {
    /** Length of one full measure in quarter-note beats. */
    val beatsPerMeasure: Double get() = numerator * 4.0 / denominator

    override fun toString() = "$numerator/$denominator"

    companion object {
        val COMMON = TimeSignature(4, 4)
    }
}

/** Key signature as a count of sharps (positive) or flats (negative). */
data class KeySignature(val fifths: Int, val minor: Boolean = false)

/** A dynamic marking such as "p" or "ff", with the velocity it maps to. */
data class DynamicMark(val beat: Double, val text: String, val velocity: Int)

/**
 * A measure as performed. When a song has repeats, the same written measure
 * appears more than once with different [index] values but the same [writtenIndex],
 * which is what the correction editor uses to point back at the original page.
 */
data class Measure(
    val index: Int,
    val writtenIndex: Int,
    /** Measure number as printed ("12", "12a", or "0" for a pickup). */
    val number: String,
    val startBeat: Double,
    val durationBeats: Double,
    val timeSignature: TimeSignature,
    val keySignature: KeySignature,
    /** OMR confidence 0..1, or null for files that didn't come from OMR. */
    val confidence: Float? = null,
) {
    val endBeat: Double get() = startBeat + durationBeats
}

data class Song(
    val title: String,
    val composer: String? = null,
    val notes: List<Note>,
    val measures: List<Measure>,
    val tempos: List<TempoChange> = listOf(TempoChange(0.0, DEFAULT_BPM)),
    val dynamics: List<DynamicMark> = emptyList(),
) {
    init {
        require(tempos.isNotEmpty()) { "A song needs at least one tempo" }
    }

    val tempoMap: TempoMap by lazy { TempoMap(tempos) }

    val lengthBeats: Double
        get() = maxOf(measures.lastOrNull()?.endBeat ?: 0.0, notes.maxOfOrNull { it.endBeat } ?: 0.0)

    val lengthMs: Double get() = tempoMap.beatToMs(lengthBeats)

    val lowestPitch: Int? get() = notes.minOfOrNull { it.pitch }
    val highestPitch: Int? get() = notes.maxOfOrNull { it.pitch }

    fun notesFor(hand: Hand) = notes.filter { it.hand == hand }

    /** The performance-order measure containing [beat], or null past the end. */
    fun measureAt(beat: Double): Measure? {
        if (measures.isEmpty()) return null
        var lo = 0
        var hi = measures.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val m = measures[mid]
            when {
                beat < m.startBeat -> hi = mid - 1
                beat >= m.endBeat -> lo = mid + 1
                else -> return m
            }
        }
        return null
    }

    companion object {
        const val DEFAULT_BPM = 120.0
    }
}
