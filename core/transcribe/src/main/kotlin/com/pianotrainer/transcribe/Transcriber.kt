package com.pianotrainer.transcribe

import com.pianotrainer.model.Accent
import com.pianotrainer.model.Hand
import com.pianotrainer.model.Roll
import com.pianotrainer.model.TimeSignature
import kotlin.math.abs
import kotlin.math.roundToInt

/** The choices a person can make about how a take is written out. Null means "work it out". */
data class TranscribeOptions(
    val timeSignature: TimeSignature? = null,
    /** Quarter notes per minute to look for when working out the beat. Takes played to the metronome ignore this. */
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
    /** The tempo to print and play at, in quarter notes per minute, whatever it was played at. */
    val markedBpm: Double? = null,
    val lowerClef: Clef = Clef.BASS,
    /** Write the upper staff an octave lower, under an 8va line. It sounds the same. */
    val ottava: Boolean = false,
    /** Write accents on notes struck clearly harder than those around them. */
    val findAccents: Boolean = true,
    /** Write quickly spread chords as rolled chords. */
    val findRolls: Boolean = true,
    /** Changes to single notes, by id. */
    val edits: Map<Int, NoteEdit> = emptyMap(),
    /** Notes put in by hand. */
    val added: List<AddedNote> = emptyList(),
)

/** Turns a recording into written music. */
object Transcriber {
    fun transcribe(take: Take, title: String, options: TranscribeOptions = TranscribeOptions(), composer: String? = null): Score {
        // Beat, key and hands are worked out from what was really played, so correcting a note
        // doesn't rewrite the music around it.
        val present = take.notes.filter { it.pitch in 0..127 }
        val added = options.added.filter { it.id !in options.removed }
        val notes = present.filter { it.id !in options.removed }.ifEmpty { if (added.isEmpty()) emptyList() else present }
        val fifths = options.fifths ?: KeyFinder.fifths(notes)
        val click = take.click
        val clickOrChosen = options.timeSignature ?: click?.timeSignature
        if (notes.isEmpty()) {
            val ts = clickOrChosen ?: TimeSignature.COMMON
            val played = click?.quarterBpm ?: options.quarterBpm ?: 100.0
            return Score(title, composer, options.markedBpm ?: played, fifths, ts, listOf(emptyMeasure(ts)), options.lowerClef, played, ottava = options.ottava)
        }
        val chords = RhythmFinder.chords(notes, options.findRolls)
        val compound = clickOrChosen?.isCompound == true
        val grid = BeatGrid.of(compound, options.finest, options.triplets && !compound)
        val quartersPerBeat = grid.ticks.toDouble() / TPQ
        val rhythm = if (click != null) {
            // Written in another kind of time than it was clicked in (say 12/8 over a 4/4 click), a click
            // may stand for the new beat, or eighth notes may stay eighth notes. Keep what fits.
            val quarterMs = 60_000.0 / click.quarterBpm
            val clicked = if (click.timeSignature.isCompound) 1.5 else 1.0
            listOf(quarterMs * quartersPerBeat, quarterMs * clicked).distinct()
                .map { RhythmFinder.withClick(chords, grid, it) }.minBy { it.cost }
        } else {
            RhythmFinder.free(chords, grid, options.quarterBpm?.let { 60_000.0 / it * quartersPerBeat })
        }
        val ts = clickOrChosen ?: TimeSignature(RhythmFinder.beatsPerBar(chords, rhythm), 4)
        val beatsPerBar = ts.measureTicks / ts.beatTicks
        // With the metronome bar 1 is where the count-in ended; otherwise look for the strong beats.
        val sameMeter = click != null &&
            abs(ts.measureTicks / rhythm.quarterBpm - click.timeSignature.measureTicks / click.quarterBpm) < 1e-6
        val firstDown = (if (sameMeter) 0 else RhythmFinder.downbeat(chords, rhythm, beatsPerBar)) + options.barShift
        // Ticks to add so that every multiple of the bar length is a bar line.
        val pickupTicks = firstDown.mod(beatsPerBar) * ts.beatTicks

        val hands = handsFor(chords, options)
        val base = chords.flatMapIndexed { i, c -> c.notes.map { it.id to rhythm.ticks[i] } }.toMap()
        val inserted = added.map { a ->
            val at = base[a.anchor] ?: take.notes.firstOrNull { it.id == a.anchor }?.let { snapStart(rhythm.tickAt(it.startMs).roundToInt(), emptySet()) } ?: 0
            Inserted(RecordedNote(a.id, a.pitch, a.velocity, 0.0, 0.0), at + a.offset, options.hands[a.id] ?: a.hand, a.ticks)
        }
        val places = HashMap<Int, NotePlace>()
        val placed = place(chords, rhythm, hands, take.pedals, options, inserted, places)
        if (placed.isEmpty()) return Score(title, composer, options.markedBpm ?: rhythm.quarterBpm, fifths, ts, listOf(emptyMeasure(ts)), options.lowerClef, rhythm.quarterBpm, ottava = options.ottava)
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
                start = from,
            )
        }
        // Round what people count: the beat, which is a dotted quarter in 6/8 or 12/8.
        val played = (rhythm.quarterBpm / quartersPerBeat).roundToInt() * quartersPerBeat
        return Score(title, composer, options.markedBpm ?: played, fifths, ts, measures, options.lowerClef, played, places, options.ottava)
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
    internal class Block(
        val start: Int, var end: Int, val hand: Hand, val notes: List<RecordedNote>, val graces: List<RecordedNote>,
        val accent: Accent? = null, val roll: Roll? = null,
    )

    /** A note put in by hand, at [tick]. */
    private class Inserted(val note: RecordedNote, val tick: Int, val hand: Hand, val ticks: Int)

    private class Onset(val tick: Int, val notes: MutableList<RecordedNote>, val graces: MutableList<RecordedNote>, var lastMs: Double, var roll: Roll?)

    /** How hard a chord was struck as a whole. */
    private fun strength(o: Onset): Int = o.notes.map { it.velocity }.average().roundToInt()

    /** Puts every note on the grid with a readable length, grouped by hand, and notes in [places] where each went. */
    private fun place(
        chords: List<Chord>, rhythm: Rhythm, hands: Map<Int, Hand>, pedals: List<PedalSpan>, options: TranscribeOptions,
        inserted: List<Inserted>, places: MutableMap<Int, NotePlace>,
    ): List<Block> {
        val out = mutableListOf<Block>()
        val tripletBeats = if (rhythm.beatTicks == TPQ) tripletBeats(rhythm) else emptySet()
        val finest = options.finest.ticks
        val edits = options.edits
        fun edited(n: RecordedNote) = edits[n.id]?.pitch?.let { n.copy(pitch = it) } ?: n
        for (hand in Hand.entries) {
            val onsets = mutableListOf<Onset>()
            val lengths = HashMap<Int, Int>() // set by hand, by note id
            val shifts = HashMap<Int, Int>()
            val loose = mutableListOf<Triple<Int, Int, RecordedNote>>() // tick, tick as played, note
            for ((i, c) in chords.withIndex()) {
                val tick = rhythm.ticks[i]
                val (stay, moved) = c.notes.filter { hands[it.id] == hand && it.id !in options.removed }.partition { (edits[it.id]?.shift ?: 0) == 0 }
                for (n in moved) {
                    val to = snapStart(tick + edits.getValue(n.id).shift, tripletBeats)
                    shifts[n.id] = to - tick
                    loose += Triple(to, tick, n)
                }
                if (stay.isEmpty()) continue
                stay.forEach { places[it.id] = NotePlace(it.pitch, hand, it.velocity, tick, 0, tick) }
                val roll = c.roll?.takeIf { RollFinder.handRolls(stay) || acrossHands(c, hands) }?.copy(acrossHands = acrossHands(c, hands))
                val prev = onsets.lastOrNull()
                if (prev != null && prev.tick == tick) {
                    // Two strikes on one grid position: a quick crushed note before the main one, or a slowly spread chord.
                    val crushed = c.timeMs - prev.lastMs < 160 && prev.notes.size <= 2 && prev.notes.all { it.endMs < c.timeMs + 90 }
                    if (crushed) { prev.graces += prev.notes; prev.notes.clear() }
                    val have = prev.notes.mapTo(HashSet()) { it.pitch }
                    prev.notes += stay.filter { it.pitch !in have }
                    prev.lastMs = c.timeMs
                    prev.roll = prev.roll ?: roll
                } else {
                    onsets += Onset(tick, stay.toMutableList(), mutableListOf(), c.timeMs, roll)
                }
            }
            for (a in inserted) if (a.hand == hand) {
                val to = snapStart(a.tick + (edits[a.note.id]?.shift ?: 0), tripletBeats)
                lengths[a.note.id] = a.ticks
                loose += Triple(to, to, a.note)
            }
            for ((tick, from, n) in loose) {
                places[n.id] = NotePlace(n.pitch, hand, n.velocity, tick, 0, from)
                val o = onsets.firstOrNull { it.tick == tick } ?: Onset(tick, mutableListOf(), mutableListOf(), Double.NEGATIVE_INFINITY, null).also { onsets += it }
                o.notes += n
            }
            onsets.sortBy { it.tick }
            for (o in onsets) for (n in o.notes) edits[n.id]?.ticks?.let { lengths[n.id] = it }

            val heard = if (options.findAccents) Accents.find(onsets.map(::strength)) else BooleanArray(onsets.size)
            for ((i, o) in onsets.withIndex()) {
                val next = onsets.getOrNull(i + 1)?.tick
                val choices = o.notes.mapNotNull { edits[it.id]?.accent }
                val accent = if (choices.isEmpty()) (if (heard[i]) Accent.NORMAL else null) else choices.mapNotNull { it.accent }.maxOrNull()
                val rolls = o.notes.mapNotNull { edits[it.id]?.roll }
                val roll = (if (rolls.isEmpty()) o.roll else rolls.firstNotNullOfOrNull { it.roll }).takeIf { o.notes.size > 1 || o.roll?.acrossHands == true }
                fun loudness(n: RecordedNote) = when {
                    accent != null && !heard[i] -> accent.applyTo(n.velocity)
                    accent == null && heard[i] && choices.isNotEmpty() -> minOf(n.velocity, Accents.usual(onsets.map(::strength), i))
                    else -> n.velocity
                }
                val byEnd = o.notes.groupBy { n ->
                    lengths[n.id]?.let { snapLength(o.tick, it, tripletBeats) } ?: endTick(n, o.tick, next, rhythm, pedals, tripletBeats, finest, shifts[n.id] ?: 0)
                }
                byEnd.entries.sortedBy { it.key }.forEachIndexed { k, (end, notes) ->
                    val written = notes.map { edited(it).copy(velocity = loudness(it)) }.sortedBy { it.pitch }
                    written.forEach { n -> places[n.id] = places.getValue(n.id).copy(pitch = n.pitch, velocity = n.velocity, ticks = end - o.tick) }
                    out += Block(
                        o.tick, end, hand, written.distinctBy { it.pitch },
                        if (k == 0) o.graces.sortedBy { it.startMs }.map(::edited) else emptyList(), accent, roll,
                    )
                }
            }
            for (o in onsets) for (g in o.graces) places[g.id]?.let { places[g.id] = it.copy(pitch = edited(g).pitch) }
        }
        return out
    }

    private fun acrossHands(c: Chord, hands: Map<Int, Hand>): Boolean {
        val roll = c.roll ?: return false
        val (left, right) = c.notes.partition { hands[it.id] == Hand.LEFT }
        return RollFinder.crossesHands(left, right, roll.down)
    }

    /** The nearest place a note moved by hand can start: sixteenths, or thirds of a beat written in triplets. */
    private fun snapStart(tick: Int, tripletBeats: Set<Int>): Int {
        val unit = if (tick.floorDiv(TPQ) in tripletBeats) 8 else 6
        return ((tick.toDouble() / unit).roundToInt() * unit).coerceAtLeast(0)
    }

    /** Where a note from [start] with a length chosen by hand ends. */
    private fun snapLength(start: Int, ticks: Int, tripletBeats: Set<Int>): Int {
        val end = start + ticks
        // The very end of a beat is always a good place to stop.
        val unit = if (end % TPQ == 0) 1 else if (end.floorDiv(TPQ) in tripletBeats) 8 else if (start % 3 != 0 || ticks % 3 != 0) 6 else 3
        var e = (end.toDouble() / unit).roundToInt() * unit
        while (e <= start) e += unit
        return e
    }

    private fun endTick(
        n: RecordedNote, start: Int, next: Int?, rhythm: Rhythm, pedals: List<PedalSpan>, tripletBeats: Set<Int>, finest: Int, shift: Int,
    ): Int {
        val released = rhythm.tickAt(n.endMs) + shift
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
                Block(t, short.end, short.hand, sorted.dropLast(1).flatMap { it.notes }.sortedBy { it.pitch }, short.graces, short.accent, short.roll)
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
