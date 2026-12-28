package com.pianotrainer.transcribe

import com.pianotrainer.model.TimeSignature

/** Cuts lines of music into bars of printable notes, rests, ties, triplets and beams. */
internal class MeasureWriter(
    private val ts: TimeSignature,
    private val fifths: Int,
    private val tripletBeats: Set<Int>,
) {
    private class Piece(val start: Int, val end: Int, val block: Transcriber.Block?)

    /** One staff's voices between ticks [from] and [to]. */
    fun write(lines: List<Transcriber.Line>, from: Int, to: Int): List<VoiceLine> {
        val present = lines.filter { l -> l.blocks.any { it.start < to && it.end > from } }
        if (present.isEmpty()) {
            return listOf(VoiceLine(1, listOf(ScoreEvent(0, NoteValue(NoteType.WHOLE), to - from, measureRest = true))))
        }
        val written = present.map { line ->
            val pieces = mutableListOf<Piece>()
            var t = from
            for (b in line.blocks) {
                if (b.end <= from || b.start >= to) continue
                val s = maxOf(b.start, from)
                if (s > t) pieces += Piece(t, s, null)
                pieces += Piece(s, minOf(b.end, to), b)
                t = minOf(b.end, to)
            }
            if (t < to) pieces += Piece(t, to, null)
            val voice = if (present.size == 1) 1 else line.voice
            VoiceLine(voice, group(pieces.flatMap { events(it, from, to, hidden = voice == 2 && it.block == null) }, from, to))
        }
        return accidentals(written)
    }

    // ------------------------------------------------------------------ lengths

    private fun events(p: Piece, from: Int, to: Int, hidden: Boolean): List<ScoreEvent> {
        val rest = p.block == null
        val cuts = mutableListOf<Pair<Int, NoteValue>>()
        // Bar lines sit on beats, and a pickup bar is counted back from its end.
        val origin = if (to - from < ts.measureTicks) to - ts.measureTicks else from
        var a = p.start
        while (a < p.end) {
            val v = nextValue(a, p.end, origin, rest)
            cuts += a to v
            a += v.ticks
        }
        val begins = p.block != null && p.start == p.block.start // not tied over from the bar before
        return cuts.mapIndexed { i, (tick, value) ->
            ScoreEvent(
                tick = tick - from, value = value, ticks = value.ticks, hidden = hidden,
                notes = p.block?.notes.orEmpty().map { n ->
                    ScoreNote(
                        n.pitch, KeyFinder.spell(n.pitch, fifths), n.velocity, n.id,
                        tieStart = i < cuts.lastIndex || p.end < p.block!!.end,
                        tieStop = i > 0 || p.start > p.block!!.start,
                    )
                },
                accent = if (i == 0 && begins) p.block.accent else null,
                roll = if (i == 0 && begins) p.block.roll else null,
                graces = if (i == 0 && begins) {
                    p.block.graces.map { ScoreNote(it.pitch, KeyFinder.spell(it.pitch, fifths), it.velocity, it.id) }
                } else emptyList(),
            )
        }
    }

    /** The longest value that may start at [a], reach no further than [end], and still shows where the beats are. */
    private fun nextValue(a: Int, end: Int, origin: Int, rest: Boolean): NoteValue {
        val beat = ts.beatTicks
        val pos = a - origin
        val inBeat = pos.mod(beat)
        val toBeatEnd = beat - inBeat
        val length = end - a
        if (!ts.isCompound && a.floorDiv(TPQ) in tripletBeats && (a.mod(TPQ) % 12 != 0 || (length < toBeatEnd && (a + length).mod(TPQ) % 12 != 0))) {
            return if (minOf(length, toBeatEnd) >= 16) NoteValue(NoteType.QUARTER, triplet = true) else NoteValue(NoteType.EIGHTH, triplet = true)
        }
        if (inBeat == 0 && length >= beat) {
            for (v in LONG) {
                val stop = a + v.ticks
                val splitsTriplet = stop.mod(TPQ) != 0 && stop.floorDiv(TPQ) in tripletBeats
                if (v.ticks <= length && v.ticks >= beat && !splitsTriplet && longAllowed(v, pos, rest)) return v
            }
        }
        // An off-beat quarter (short-long-short) reads better than two tied eighths, except over the middle of the bar.
        if (!rest && !ts.isCompound && inBeat == 12 && length >= 24) {
            val crosses = pos + 12
            if (!(ts.numerator == 4 && crosses.mod(48) == 0) && crosses.mod(ts.measureTicks) != 0 && (a + 12).floorDiv(TPQ) !in tripletBeats) {
                return NoteValue(NoteType.QUARTER)
            }
        }
        val room = minOf(length, toBeatEnd)
        for (v in SHORT) {
            if (v.ticks > room) continue
            val ok = when {
                ts.isCompound -> if (v.dotted) v.ticks == 36 || inBeat.mod(12) == 0 && v.ticks == 18 && !rest else inBeat.mod(minOf(v.ticks, 12)) == 0
                v.dotted -> !rest && (inBeat == 0 || inBeat + v.ticks == beat)
                rest -> inBeat % v.ticks == 0
                else -> inBeat % v.ticks == 0 || (inBeat == 6 && v.ticks == 12)
            }
            if (ok) return v
        }
        return NoteValue(NoteType.THIRTY_SECOND)
    }

    private fun longAllowed(v: NoteValue, pos: Int, rest: Boolean): Boolean {
        val end = pos + v.ticks
        if (ts.isCompound) return when (v.ticks) {
            36 -> true
            // In 12/8 nothing hides the middle of the bar.
            72 -> pos % 72 == 0 || (!rest && ts.numerator != 12)
            144 -> !rest && pos == 0
            else -> false
        }
        return when (v.ticks) {
            24 -> true
            36 -> !rest && !(ts.numerator == 4 && pos.mod(96) == 24)
            48 -> !rest || (ts.numerator == 4 && pos % 48 == 0)
            72 -> !rest && (pos == 0 || end == ts.measureTicks)
            96 -> pos == 0
            else -> false
        }
    }

    // ------------------------------------------------------------------ beams and triplet signs

    private fun group(events: List<ScoreEvent>, from: Int, to: Int): List<ScoreEvent> {
        val out = events.toMutableList()
        val offset = if (to - from < ts.measureTicks) ts.measureTicks - (to - from) else 0
        var nextId = 0
        fun beam(range: List<Int>) {
            if (range.size < 2) return
            val id = nextId++
            range.forEach { out[it] = out[it].copy(beamGroup = id) }
        }
        // In 4/4, plain eighths are beamed four at a time; anything finer goes beat by beat.
        val half = 48
        fun span(e: ScoreEvent): Int {
            val p = e.tick + offset
            val window = p / half
            val plain = !ts.isCompound && ts.numerator != 3 && events.all { x ->
                (x.tick + offset) / half != window || (!x.isRest && x.value == NoteValue(NoteType.EIGHTH))
            }
            return if (plain) -1 - window else p / ts.beatTicks
        }
        var run = mutableListOf<Int>()
        for (i in events.indices) {
            val e = events[i]
            val beamable = !e.isRest && e.value.type.flags > 0
            if (run.isNotEmpty() && (!beamable || span(events[run.last()]) != span(e))) { beam(run); run = mutableListOf() }
            if (beamable) run += i
        }
        beam(run)
        // One "3" per beat.
        out.indices.filter { out[it].value.triplet }.groupBy { (out[it].tick + from).floorDiv(TPQ) }.values.forEachIndexed { id, idx ->
            idx.forEach { out[it] = out[it].copy(tupletGroup = id) }
        }
        return out
    }

    // ------------------------------------------------------------------ accidentals

    /** Prints a sign only where the pitch differs from the signature or from the last sign in the bar. */
    private fun accidentals(lines: List<VoiceLine>): List<VoiceLine> {
        val state = HashMap<Int, Int>()
        val events = lines.map { it.events.toMutableList() }
        val order = events.flatMapIndexed { v, list -> list.indices.map { v to it } }.sortedWith(compareBy({ events[it.first][it.second].tick }, { it.first }))
        fun mark(n: ScoreNote): ScoreNote {
            val s = n.spelling
            val current = state[s.diatonic] ?: KeyFinder.signatureAlter(s.step, fifths)
            if (current == s.alter) return n
            // A tie over the bar line carries its sign along without printing it again.
            if (n.tieStop) return n
            state[s.diatonic] = s.alter
            return n.copy(showAccidental = true)
        }
        for ((v, i) in order) {
            val e = events[v][i]
            events[v][i] = e.copy(graces = e.graces.map(::mark), notes = e.notes.map(::mark))
        }
        return lines.mapIndexed { v, l -> l.copy(events = events[v]) }
    }

    private companion object {
        val LONG = listOf(
            NoteValue(NoteType.WHOLE, dotted = true), // a whole bar of 12/8
            NoteValue(NoteType.WHOLE), NoteValue(NoteType.HALF, dotted = true), NoteValue(NoteType.HALF),
            NoteValue(NoteType.QUARTER, dotted = true), NoteValue(NoteType.QUARTER),
        )
        val SHORT = listOf(
            NoteValue(NoteType.QUARTER, dotted = true), NoteValue(NoteType.QUARTER), NoteValue(NoteType.EIGHTH, dotted = true),
            NoteValue(NoteType.EIGHTH), NoteValue(NoteType.SIXTEENTH, dotted = true), NoteValue(NoteType.SIXTEENTH), NoteValue(NoteType.THIRTY_SECOND),
        )
    }
}
