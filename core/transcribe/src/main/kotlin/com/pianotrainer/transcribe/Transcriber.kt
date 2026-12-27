package com.pianotrainer.transcribe

import com.pianotrainer.model.Hand
import com.pianotrainer.model.TimeSignature
import kotlin.math.roundToInt

/** The choices a person can make about how a take is written out. Null means "work it out". */
data class TranscribeOptions(
    val timeSignature: TimeSignature? = null,
    /** Quarter notes per minute to aim for. Takes played to the metronome ignore this. */
    val quarterBpm: Double? = null,
    /** Moves every bar line this many beats later (or earlier). */
    val barShift: Int = 0,
    /** The shortest note to write. */
    val finest: NoteType = NoteType.SIXTEENTH,
    val triplets: Boolean = true,
    /** Key signature: sharps positive, flats negative. */
    val fifths: Int? = null,
    /** Notes from this pitch up go to the right hand; null decides note by note. */
    val splitAt: Int? = null,
    /** Notes left out, by [RecordedNote.id]. */
    val removed: Set<Int> = emptySet(),
    /** Notes moved to the other staff by hand. */
    val hands: Map<Int, Hand> = emptyMap(),
)

/** Turns a recording into written music. */
object Transcriber {
    fun transcribe(take: Take, title: String, options: TranscribeOptions = TranscribeOptions(), composer: String? = null): Score {
        val notes = take.notes.filter { it.id !in options.removed && it.pitch in 0..127 }
        val fifths = options.fifths ?: KeyFinder.fifths(notes)
        val click = take.click
        val clickOrChosen = options.timeSignature ?: click?.timeSignature
        if (notes.isEmpty()) {
            val ts = clickOrChosen ?: TimeSignature.COMMON
            return Score(title, composer, click?.quarterBpm ?: options.quarterBpm ?: 100.0, fifths, ts, listOf(emptyMeasure(ts)))
        }
        val chords = RhythmFinder.chords(notes)
        val compound = clickOrChosen?.isCompound == true
        val grid = BeatGrid.of(compound, options.finest, options.triplets && !compound)
        val quartersPerBeat = grid.ticks.toDouble() / TPQ
        val rhythm = if (click != null) {
            RhythmFinder.withClick(chords, grid, 60_000.0 / click.quarterBpm * quartersPerBeat)
        } else {
            RhythmFinder.free(chords, grid, options.quarterBpm?.let { 60_000.0 / it * quartersPerBeat })
        }
        val ts = clickOrChosen ?: TimeSignature(RhythmFinder.beatsPerBar(chords, rhythm), 4)
        val beatsPerBar = ts.measureTicks / ts.beatTicks
        // With the metronome bar 1 is where the count-in ended; otherwise look for the strong beats.
        val sameMeter = click != null && ts.measureTicks == click.timeSignature.measureTicks
        val firstDown = (if (sameMeter) 0 else RhythmFinder.downbeat(chords, rhythm, beatsPerBar)) + options.barShift
        // Ticks to add so that every multiple of the bar length is a bar line.
        val pickupTicks = firstDown.mod(beatsPerBar) * ts.beatTicks

        val hands = handsFor(chords, options)
        val placed = place(chords, rhythm, hands, take.pedals, options)
        var end = placed.maxOf { it.end }
        val barTicks = ts.measureTicks
        end = if (end <= pickupTicks) pickupTicks else pickupTicks + (end - pickupTicks + barTicks - 1) / barTicks * barTicks

        // Bar boundaries, with a short first bar when the music starts before a bar line.
        val starts = buildList {
            if (pickupTicks > 0) add(0)
            var t = pickupTicks
            while (t < end) { add(t); t += barTicks }
        }
        val bounds = starts + end
        // Drop empty bars before the first note when playing to the metronome.
        val firstTick = placed.minOf { it.start }
        val skip = (0 until starts.size).takeWhile { bounds[it + 1] <= firstTick }.size
        val lines = Hand.entries.associateWith { h -> voices(placed.filter { it.hand == h }) }
        val writer = MeasureWriter(ts, fifths, if (compound) emptySet() else tripletBeats(rhythm))

        val measures = (skip until starts.size).map { i ->
            val from = bounds[i]
            val to = bounds[i + 1]
            ScoreMeasure(
                number = if (pickupTicks > 0 && skip == 0) i else i - skip + 1,
                pickup = pickupTicks > 0 && i == 0,
                ticks = to - from,
                right = writer.write(lines.getValue(Hand.RIGHT), from, to),
                left = writer.write(lines.getValue(Hand.LEFT), from, to),
            )
        }
        val bpm = click?.quarterBpm ?: rhythm.quarterBpm
        return Score(title, composer, bpm.roundToInt().toDouble(), fifths, ts, measures)
    }

    private fun emptyMeasure(ts: TimeSignature): ScoreMeasure {
        val rest = listOf(VoiceLine(1, listOf(ScoreEvent(0, NoteValue(NoteType.WHOLE), ts.measureTicks, measureRest = true))))
        return ScoreMeasure(1, false, ts.measureTicks, rest, rest)
    }

    private fun handsFor(chords: List<Chord>, options: TranscribeOptions): Map<Int, Hand> {
        val at = options.splitAt
        val auto = if (at != null) {
            chords.flatMap { it.notes }.associate { it.id to if (it.pitch >= at) Hand.RIGHT else Hand.LEFT }
        } else {
            HandSplitter.split(chords.map { it.notes })
        }
        return auto + options.hands
    }

    private fun tripletBeats(r: Rhythm): Set<Int> =
        r.ticks.filter { it.mod(TPQ) == 8 || it.mod(TPQ) == 16 }.mapTo(HashSet()) { it.floorDiv(TPQ) }

    // ------------------------------------------------------------------ note lengths

    /** Notes of one hand that start and end together. */
    internal class Block(val start: Int, var end: Int, val hand: Hand, val notes: List<RecordedNote>, val graces: List<RecordedNote>)

    /** Puts every note on the grid with a readable length, grouped by hand. */
    private fun place(
        chords: List<Chord>, rhythm: Rhythm, hands: Map<Int, Hand>, pedals: List<PedalSpan>, options: TranscribeOptions,
    ): List<Block> {
        val out = mutableListOf<Block>()
        val tripletBeats = if (rhythm.beatTicks == TPQ) tripletBeats(rhythm) else emptySet()
        val finest = options.finest.ticks
        for (hand in Hand.entries) {
            class Onset(val tick: Int, val notes: MutableList<RecordedNote>, val graces: MutableList<RecordedNote>, var lastMs: Double)
            val onsets = mutableListOf<Onset>()
            for ((i, c) in chords.withIndex()) {
                val mine = c.notes.filter { hands[it.id] == hand }
                if (mine.isEmpty()) continue
                val prev = onsets.lastOrNull()
                if (prev != null && prev.tick == rhythm.ticks[i]) {
                    // Two strikes on one grid position: a quick crushed note before the main one, or a rolled chord.
                    val crushed = c.timeMs - prev.lastMs < 160 && prev.notes.size <= 2 && prev.notes.all { it.endMs < c.timeMs + 90 }
                    if (crushed) { prev.graces += prev.notes; prev.notes.clear() }
                    val have = prev.notes.mapTo(HashSet()) { it.pitch }
                    prev.notes += mine.filter { it.pitch !in have }
                    prev.lastMs = c.timeMs
                } else {
                    onsets += Onset(rhythm.ticks[i], mine.toMutableList(), mutableListOf(), c.timeMs)
                }
            }
            for ((i, o) in onsets.withIndex()) {
                val next = onsets.getOrNull(i + 1)?.tick
                val byEnd = o.notes.groupBy { n -> endTick(n, o.tick, next, rhythm, pedals, tripletBeats, finest) }
                byEnd.entries.sortedBy { it.key }.forEachIndexed { k, (end, notes) ->
                    out += Block(o.tick, end, hand, notes.sortedBy { it.pitch }, if (k == 0) o.graces.sortedBy { it.startMs } else emptyList())
                }
            }
        }
        return out
    }

    private fun endTick(
        n: RecordedNote, start: Int, next: Int?, rhythm: Rhythm, pedals: List<PedalSpan>, tripletBeats: Set<Int>, finest: Int,
    ): Int {
        val released = rhythm.tickAt(n.endMs)
        val room = next?.let { it - start }
        if (room != null) {
            val overlap = released - next
            // Clearly held under the following notes: a separate, longer line.
            if (overlap >= TPQ * 0.8 && released - start >= room * 1.6) return snapEnd(released, start, tripletBeats, finest)
            // Legato, or let go a little early (as everyone does), or carried by the pedal: fill up to the next note.
            val pedalled = pedals.any { n.endMs >= it.downMs - 30 && n.endMs < it.upMs && rhythm.tickAt(it.upMs) >= next - TPQ / 2 }
            val filled = (released - start) / room
            if (room <= TPQ * 4 && (pedalled || filled >= 0.55 || room - (released - start) < 5 || (room <= TPQ / 2))) return next
        }
        val end = snapEnd(released, start, tripletBeats, finest)
        // The last notes, or a note before a rest: round short releases up to a whole beat.
        val beatEnd = (end + TPQ - 1).floorDiv(TPQ) * TPQ
        val rounded = if (beatEnd - released <= TPQ * 0.4 && beatEnd > start) beatEnd else end
        return if (next != null) minOf(rounded, next) else rounded
    }

    private fun snapEnd(tick: Double, start: Int, tripletBeats: Set<Int>, finest: Int): Int {
        val beat = Math.floorDiv(tick.toInt(), TPQ)
        val inTriplet = beat in tripletBeats
        // Releases are far less precise than strikes, so long notes only end on eighths or beats.
        val unit = if (inTriplet) 8 else if (tick - start >= TPQ * 1.5) 12 else maxOf(finest, 6)
        var end = beat * TPQ + ((tick - beat * TPQ) / unit).roundToInt() * unit
        while (end <= start) end += unit
        return end
    }

    // ------------------------------------------------------------------ voices

    internal class Line(val voice: Int, val blocks: List<Block>)

    /**
     * One staff can hold two independent lines. Everything goes in the first unless a note is held
     * while others move; then the higher one gets voice 1 and the lower one voice 2.
     */
    private fun voices(blocks: List<Block>): List<Line> {
        val v1 = mutableListOf<Block>()
        val v2 = mutableListOf<Block>()
        fun free(v: List<Block>, t: Int) = v.isEmpty() || v.last().end <= t
        val byStart = blocks.groupBy { it.start }.toSortedMap().values.toList()
        for ((i, group) in byStart.withIndex()) {
            val t = group[0].start
            val nextGroup = byStart.getOrNull(i + 1)
            // At most two lengths can sound at once on one staff: merge extras into the shorter.
            val sorted = group.sortedBy { it.end }
            val short = sorted[0]
            val long = if (sorted.size > 1) sorted.last() else null
            val merged = if (sorted.size > 2) {
                Block(t, short.end, short.hand, sorted.dropLast(1).flatMap { it.notes }.sortedBy { it.pitch }, short.graces)
            } else short
            if (long != null) {
                val longBelow = long.notes.map { it.pitch }.average() < merged.notes.map { it.pitch }.average()
                val (up, down) = if (longBelow) merged to long else long to merged
                if (!free(v1, t)) v1.last().end = t
                if (!free(v2, t)) v2.last().end = t
                v1 += up
                v2 += down
            } else {
                val held = nextGroup != null && merged.end > nextGroup[0].start
                val pitch = merged.notes.map { it.pitch }.average()
                val wantLower = held && pitch < nextGroup!!.flatMap { it.notes }.map { it.pitch }.average()
                val first = if (wantLower) v2 else v1
                val second = if (wantLower) v1 else v2
                when {
                    free(first, t) -> first += merged
                    free(second, t) -> second += merged
                    else -> { first.last().end = t; first += merged }
                }
            }
        }
        // Shortening a line above can leave nothing of a block that started at the same moment.
        return listOf(Line(1, v1.filter { it.end > it.start }), Line(2, v2.filter { it.end > it.start }))
    }
}
