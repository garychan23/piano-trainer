package com.pianotrainer.game

import com.pianotrainer.model.Accent
import com.pianotrainer.model.Hand
import com.pianotrainer.model.Note
import com.pianotrainer.model.Song
import kotlin.math.roundToLong

/** One scheduled event for the synth, at song time (100% speed). */
data class TimelineEvent(
    val timeMs: Double,
    val type: Type,
    val pitch: Int,
    val velocity: Int,
    val hand: Hand?,
) {
    enum class Type { NOTE_ON, NOTE_OFF, CLICK }
}

/** A note with its times resolved to milliseconds, for drawing and (later) scoring. */
data class TimedNote(
    val index: Int,
    val pitch: Int,
    val startMs: Double,
    val endMs: Double,
    val hand: Hand,
    val velocity: Int,
    val measureIndex: Int,
    val accent: Accent? = null,
    /**
     * Rolled chords can be spread faster or slower than the app does it: playing the note anywhere
     * between these two times is right. Both equal [startMs] for other notes.
     */
    val earliestMs: Double = startMs,
    val latestMs: Double = startMs,
)

/**
 * The song resolved against its tempo map: everything the game screen and the synth
 * need, in milliseconds at 100% speed. Speed changes are applied by the player clock,
 * so this never needs rebuilding when the tempo slider moves.
 */
class Timeline(val song: Song) {
    val notes: List<TimedNote> = run {
        val rollDelays = rollDelays()
        song.notes.map { n ->
            val written = song.tempoMap.beatToMs(n.startBeat)
            val start = written + (rollDelays[n] ?: 0.0)
            // Leave a tiny gap so repeated notes re-strike audibly.
            val end = maxOf(start + 20.0, song.tempoMap.beatToMs(n.endBeat) - 8.0)
            val rolled = n in rollDelays
            TimedNote(
                0, n.pitch, start, end, n.hand, n.velocity, n.measureIndex, n.accent,
                earliestMs = if (rolled) minOf(start, written) else start,
                latestMs = if (rolled) maxOf(start, written + ROLL_REACH_MS) else start,
            )
        }.sortedBy { it.startMs }.mapIndexed { i, n -> n.copy(index = i) } // a roll can overtake the next note
    }

    /** How long after its written start each note of a rolled chord sounds. */
    private fun rollDelays(): Map<Note, Double> {
        val out = HashMap<Note, Double>()
        val chords = song.notes.filter { it.roll != null }.groupBy { Triple(it.startBeat, it.roll, if (it.roll!!.acrossHands) null else it.hand) }
        for ((key, chord) in chords) {
            if (chord.size < 2) continue
            val order = chord.sortedBy { it.pitch }.let { if (key.second!!.down) it.reversed() else it }
            // Short chords roll faster, so the last note still has time to sound.
            val shortest = chord.minOf { song.tempoMap.durationMs(it.startBeat, it.durationBeats) }
            val step = minOf(ROLL_STEP_MS, shortest * 0.4 / (chord.size - 1))
            order.forEachIndexed { i, n -> out[n] = i * step }
        }
        return out
    }

    /** Longest note, used to bound searches for notes that are still sounding. */
    val maxNoteMs: Double = notes.maxOfOrNull { it.endMs - it.startMs } ?: 0.0

    val lengthMs: Double = song.lengthMs

    /** Measure start times, for bar lines and loop points. */
    val measureStartMs: DoubleArray = DoubleArray(song.measures.size) { song.tempoMap.beatToMs(song.measures[it].startBeat) }

    /** Beat (click) times with a flag for downbeats. */
    val beats: List<Pair<Double, Boolean>> = buildList {
        for (m in song.measures) {
            val ts = m.timeSignature
            // Compound meters (6/8, 9/8, 12/8) click on the dotted quarter.
            val compound = ts.denominator == 8 && ts.numerator % 3 == 0 && ts.numerator > 3
            val step = if (compound) 1.5 else 4.0 / ts.denominator
            var b = 0.0
            while (b < m.durationBeats - 1e-6) {
                add(song.tempoMap.beatToMs(m.startBeat + b) to (b == 0.0))
                b += step
            }
        }
    }

    fun events(includeClicks: Boolean): List<TimelineEvent> {
        val out = ArrayList<TimelineEvent>(notes.size * 2 + beats.size)
        for (n in notes) {
            out += TimelineEvent(n.startMs, TimelineEvent.Type.NOTE_ON, n.pitch, n.velocity, n.hand)
            out += TimelineEvent(n.endMs, TimelineEvent.Type.NOTE_OFF, n.pitch, 0, n.hand)
        }
        if (includeClicks) for ((t, down) in beats) {
            out += TimelineEvent(t, TimelineEvent.Type.CLICK, if (down) CLICK_ACCENT else CLICK_NORMAL, if (down) 120 else 90, null)
        }
        // Offs before ons at the same instant, so a repeated key re-strikes.
        out.sortWith(compareBy({ (it.timeMs * 1000).roundToLong() }, { if (it.type == TimelineEvent.Type.NOTE_OFF) 0 else 1 }))
        return out
    }

    /** Index of the first note whose start is >= [ms]. */
    fun firstNoteStartingAtOrAfter(ms: Double): Int {
        var lo = 0
        var hi = notes.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (notes[mid].startMs < ms) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** Index of the measure that contains [ms] (clamped). */
    fun measureIndexAt(ms: Double): Int {
        if (measureStartMs.isEmpty()) return 0
        var lo = 0
        var hi = measureStartMs.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (measureStartMs[mid] <= ms) lo = mid else hi = mid - 1
        }
        return lo
    }

    fun measureEndMs(index: Int): Double =
        if (index + 1 < measureStartMs.size) measureStartMs[index + 1] else lengthMs

    companion object {
        /** General MIDI percussion keys used for the metronome (high/low wood block). */
        const val CLICK_ACCENT = 76
        const val CLICK_NORMAL = 77
        /** Time between the notes of a rolled chord. */
        const val ROLL_STEP_MS = 50.0
        /** How long after the chord's written place the last note of a slow roll may come. */
        const val ROLL_REACH_MS = 350.0
    }
}
