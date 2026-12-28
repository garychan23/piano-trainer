package com.pianotrainer.transcribe

import com.pianotrainer.model.Accent
import com.pianotrainer.model.Hand
import com.pianotrainer.model.Roll
import com.pianotrainer.model.TimeSignature

/** Rhythm resolution: 24 ticks per quarter note fits 32nds (3) and eighth-note triplets (8). */
const val TPQ = 24

enum class NoteType(val xml: String, val ticks: Int, val flags: Int) {
    WHOLE("whole", 96, 0), HALF("half", 48, 0), QUARTER("quarter", 24, 0),
    EIGHTH("eighth", 12, 1), SIXTEENTH("16th", 6, 2), THIRTY_SECOND("32nd", 3, 3),
}

/** A printed length. In a triplet, three of the type take the time of two. */
data class NoteValue(val type: NoteType, val dotted: Boolean = false, val triplet: Boolean = false) {
    val ticks: Int get() = (type.ticks + if (dotted) type.ticks / 2 else 0).let { if (triplet) it * 2 / 3 else it }
}

/** A pitch as spelled on the page. [step] is 0..6 for C..B. */
data class Spelling(val step: Int, val alter: Int, val octave: Int) {
    /** Staff position counted in lines and spaces from C0. */
    val diatonic: Int get() = octave * 7 + step
    val letter: Char get() = "CDEFGAB"[step]
}

data class ScoreNote(
    val pitch: Int,
    val spelling: Spelling,
    val velocity: Int,
    /** The [RecordedNote.id] this came from. */
    val sourceId: Int,
    val tieStart: Boolean = false,
    val tieStop: Boolean = false,
    /** Whether an accidental sign is printed. */
    val showAccidental: Boolean = false,
)

/** A chord (or single note), or a rest when [notes] is empty. */
data class ScoreEvent(
    /** From the start of the measure. */
    val tick: Int,
    val value: NoteValue,
    val ticks: Int,
    val notes: List<ScoreNote> = emptyList(),
    /** Quick notes just before this one, printed small. */
    val graces: List<ScoreNote> = emptyList(),
    /** A rest that fills the whole bar. */
    val measureRest: Boolean = false,
    /** Second-voice gaps take up time but aren't printed. */
    val hidden: Boolean = false,
    /** Events with the same non-negative number in one voice share a beam. */
    val beamGroup: Int = -1,
    /** Events with the same non-negative number in one voice share a triplet sign. */
    val tupletGroup: Int = -1,
    val accent: Accent? = null,
    /** The chord is struck one note after another. */
    val roll: Roll? = null,
) {
    val isRest: Boolean get() = notes.isEmpty()
    val endTick: Int get() = tick + ticks
}

/** One line of music on a staff. [voice] is 1 (upper) or 2 (lower). */
data class VoiceLine(val voice: Int, val events: List<ScoreEvent>)

data class ScoreMeasure(
    val number: Int,
    /** An incomplete first bar. */
    val pickup: Boolean,
    val ticks: Int,
    val right: List<VoiceLine>,
    val left: List<VoiceLine>,
    /** Where the bar starts, on the same count as [NotePlace.tick]. */
    val start: Int = 0,
) {
    val staves: List<List<VoiceLine>> get() = listOf(right, left)
}

/** What the lower staff's notes are read against. */
enum class Clef(
    /** Diatonic number of the staff's lowest line. */
    val bottomLine: Int,
    val sign: Char,
    val line: Int,
    val octaveChange: Int = 0,
) {
    BASS(2 * 7 + 4, 'F', 4),                       // G2
    TREBLE(4 * 7 + 2, 'G', 2),                     // E4
    /** A treble clef with a small 8 below it: notes sound an octave lower than they look. */
    TREBLE_8VB(3 * 7 + 2, 'G', 2, octaveChange = -1),
    /** A treble clef under an 8va line: notes sound an octave higher than they look. For the upper staff. */
    TREBLE_8VA(5 * 7 + 2, 'G', 2),
}

/** Where a note ended up on the page, by [ScoreNote.sourceId], for editing it. */
data class NotePlace(
    val pitch: Int,
    val hand: Hand,
    val velocity: Int,
    /** Counted from the first beat found in the recording. */
    val tick: Int,
    val ticks: Int,
    /** Where it was before the person moved it; equal to [tick] for added notes. */
    val playedTick: Int,
)

/** Written-out music for piano: two staves, ready for MusicXML export or drawing. */
data class Score(
    val title: String,
    val composer: String?,
    /** Quarter notes per minute. */
    val quarterBpm: Double,
    val fifths: Int,
    val timeSignature: TimeSignature,
    val measures: List<ScoreMeasure>,
    val lowerClef: Clef = Clef.BASS,
    /** The tempo it was really played at, when [quarterBpm] has been set to something else. */
    val playedBpm: Double = quarterBpm,
    val places: Map<Int, NotePlace> = emptyMap(),
    /** The upper staff is written an octave lower, under an 8va line. */
    val ottava: Boolean = false,
) {
    /** The upper staff is always in treble clef. */
    val clefs: List<Clef> get() = listOf(if (ottava) Clef.TREBLE_8VA else Clef.TREBLE, lowerClef)

    /** The printed chord a note belongs to, and which bar it is in; null when it isn't on the page. */
    fun eventOf(sourceId: Int): ScoreEvent? =
        measures.asSequence().flatMap { it.staves }.flatten().flatMap { it.events }.firstOrNull { e -> e.notes.any { it.sourceId == sourceId } }
}

val TimeSignature.isCompound: Boolean get() = denominator == 8 && numerator % 3 == 0 && numerator > 3
val TimeSignature.beatTicks: Int get() = if (isCompound) TPQ * 3 / 2 else TPQ * 4 / denominator
val TimeSignature.measureTicks: Int get() = numerator * TPQ * 4 / denominator
