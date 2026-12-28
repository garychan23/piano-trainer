package com.pianotrainer.transcribe

import com.pianotrainer.model.Roll
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln

/** Notes struck together, or rolled: then [timeMs] is the first note's time and [lastMs] the last one's. */
internal class Chord(val timeMs: Double, val notes: List<RecordedNote>, val roll: Roll? = null) {
    val lastMs: Double get() = if (roll == null) timeMs else notes.maxOf { it.startMs }
}

/** Where each chord falls in musical time, counted in ticks from the first beat. */
internal class Rhythm(
    val ticks: IntArray, val beatMs: Double, val beatTicks: Int, private val times: DoubleArray,
    /** How badly the notes fit (lower is better); only comparable between readings of the same take. */
    val cost: Double = 0.0,
) {
    val quarterBpm: Double get() = 60_000.0 / (beatMs * TPQ / beatTicks)

    /** Musical position of any moment, following the tempo the person actually played at. */
    fun tickAt(ms: Double): Double {
        val perMs = beatTicks / beatMs
        if (times.isEmpty()) return ms * perMs
        if (ms <= times.first()) return ticks.first() - (times.first() - ms) * perMs
        if (ms >= times.last()) return ticks.last() + (ms - times.last()) * perMs
        var lo = 0
        var hi = times.size - 1
        while (hi - lo > 1) { val mid = (lo + hi) ushr 1; if (times[mid] <= ms) lo = mid else hi = mid }
        val span = times[hi] - times[lo]
        return ticks[lo] + (ticks[hi] - ticks[lo]) * ((ms - times[lo]) / span)
    }
}

/**
 * The places inside a beat where a note may start. Plainer places cost less, so sloppy timing is
 * read as a simple rhythm unless a finer one explains it clearly better.
 */
internal class BeatGrid private constructor(val ticks: Int, val phases: IntArray, val cost: DoubleArray, private val family: IntArray) {
    /** Triplets and sixteenths don't mix inside one beat. */
    fun compatible(a: Int, b: Int): Boolean = family[a] == ANY || family[b] == ANY || family[a] == family[b]

    companion object {
        private const val ANY = 0
        private const val STRAIGHT = 1
        private const val TRIPLET = 2

        fun of(compound: Boolean, finest: NoteType, triplets: Boolean): BeatGrid {
            val list = mutableListOf(Triple(0, 0.0, ANY))
            if (compound) {
                list += listOf(Triple(12, 0.6, STRAIGHT), Triple(24, 0.6, STRAIGHT))
                if (finest.ticks <= 6) list += listOf(6, 18, 30).map { Triple(it, 1.7, STRAIGHT) }
                if (finest.ticks <= 3) list += (3 until 36 step 6).map { Triple(it, 3.2, STRAIGHT) }
            } else {
                list += Triple(12, 0.8, STRAIGHT)
                if (finest.ticks <= 6) list += listOf(6, 18).map { Triple(it, 1.7, STRAIGHT) }
                if (finest.ticks <= 3) list += listOf(3, 9, 15, 21).map { Triple(it, 3.2, STRAIGHT) }
                if (triplets) list += listOf(8, 16).map { Triple(it, 1.8, TRIPLET) }
            }
            list.sortBy { it.first }
            return BeatGrid(
                if (compound) 36 else 24,
                IntArray(list.size) { list[it].first },
                DoubleArray(list.size) { list[it].second },
                IntArray(list.size) { list[it].third },
            )
        }
    }
}

internal object RhythmFinder {
    /** Groups notes struck (nearly) together; people never hit all keys of a chord at the same instant. */
    fun chords(notes: List<RecordedNote>, findRolls: Boolean = true): List<Chord> {
        val rolls = if (findRolls) RollFinder.find(notes) else emptyList()
        if (rolls.isEmpty()) return struck(notes)
        val rolled = rolls.flatMapTo(HashSet()) { r -> r.notes.map { it.id } }
        return (struck(notes.filter { it.id !in rolled }) + rolls).sortedBy { it.timeMs }
    }

    private fun struck(notes: List<RecordedNote>): List<Chord> {
        val out = mutableListOf<Chord>()
        var cur = mutableListOf<RecordedNote>()
        for (n in notes.sortedBy { it.startMs }) {
            if (cur.isNotEmpty() && (n.startMs - cur.last().startMs > 35 || n.startMs - cur.first().startMs > 80 || cur.any { it.pitch == n.pitch })) {
                out += Chord(cur.map { it.startMs }.average(), cur)
                cur = mutableListOf()
            }
            cur += n
        }
        if (cur.isNotEmpty()) out += Chord(cur.map { it.startMs }.average(), cur)
        return out
    }

    private const val SAME_TICK = 3.5

    // ------------------------------------------------------------------ played to the metronome

    /** The beat is known, so each chord only has to find its place in it. */
    fun withClick(chords: List<Chord>, grid: BeatGrid, beatMs: Double): Rhythm {
        val times = DoubleArray(chords.size) { chords[it].timeMs }
        val last = DoubleArray(chords.size) { chords[it].lastMs }
        // Playing steadily behind (or ahead of) the click is common, and an uncalibrated phone adds
        // its own delay, so remove whatever constant shift makes the rhythm simplest.
        var best: Pair<Double, IntArray>? = null
        val reach = minOf(140.0, beatMs / 5)
        var shift = -reach
        while (shift <= reach + 1e-9) {
            val (c, ticks) = snap(times, last, grid, beatMs, shift)
            val cost = c + abs(shift) / 40.0
            if (best == null || cost < best.first) best = cost to ticks
            shift += reach / 12
        }
        return Rhythm(best!!.second, beatMs, grid.ticks, times, best.first)
    }

    private fun snap(times: DoubleArray, last: DoubleArray, grid: BeatGrid, beatMs: Double, shiftMs: Double): Pair<Double, IntArray> {
        class Cell(val beat: Int, val phase: Int, val cost: Double, val prev: Cell?)
        val sigma = (beatMs * 0.045).coerceIn(16.0, 34.0)
        var cells = emptyList<Cell>()
        for ((i, time) in times.withIndex()) {
            val x = (time - shiftMs) / beatMs * grid.ticks
            // Some people start a rolled chord on the beat, others end it there.
            val xLast = (last[i] - shiftMs) / beatMs * grid.ticks
            val next = ArrayList<Cell>()
            val b0 = floor(x / grid.ticks).toInt()
            for (beat in b0 - 1..floor(xLast / grid.ticks).toInt() + 1) for (ph in grid.phases.indices) {
                val tick = beat * grid.ticks + grid.phases[ph]
                if (tick < 0 || minOf(abs(tick - x), abs(tick - xLast)) > grid.ticks * 0.55) continue
                fun misfit(at: Double) = ((tick - at) / grid.ticks * beatMs / sigma).let { it * it / 2 }.coerceAtMost(12.0)
                val local = minOf(misfit(x), if (last[i] > times[i]) misfit(xLast) + 0.5 else 12.0) + grid.cost[ph]
                if (i == 0) { next += Cell(beat, ph, local, null); continue }
                var bestPrev: Cell? = null
                var bestCost = Double.POSITIVE_INFINITY
                for (p in cells) {
                    if (p.beat > beat || (p.beat == beat && p.phase > ph)) continue
                    if (p.beat == beat && !grid.compatible(p.phase, ph)) continue
                    val c = p.cost + if (p.beat == beat && p.phase == ph) SAME_TICK else 0.0
                    if (c < bestCost) { bestCost = c; bestPrev = p }
                }
                if (bestPrev != null) next += Cell(beat, ph, bestCost + local, bestPrev)
            }
            // Only possible for a note long before beat 1: pin it to the start.
            if (next.isEmpty()) next += cells.minByOrNull { it.cost }?.let { Cell(it.beat, it.phase, it.cost + 12, it) } ?: Cell(0, 0, 12.0, null)
            cells = next
        }
        var c: Cell? = cells.minBy { it.cost }
        val total = c!!.cost
        val ticks = IntArray(times.size)
        for (i in times.indices.reversed()) { ticks[i] = c!!.beat * grid.ticks + grid.phases[c.phase]; c = c.prev }
        return total to ticks
    }

    // ------------------------------------------------------------------ played freely

    /**
     * No metronome: finds the beat and the rhythm together. Walks through the chords keeping every
     * plausible combination of tempo and position in the beat, and picks the reading where the timing
     * fits, the rhythm is simple and the tempo drifts smoothly (Viterbi over tempo x phase).
     */
    fun free(chords: List<Chord>, grid: BeatGrid, targetBeatMs: Double?): Rhythm {
        val n = chords.size
        val times = DoubleArray(n) { chords[it].timeMs }
        val compound = grid.ticks != TPQ
        val typical = targetBeatMs ?: if (compound) 850.0 else 600.0
        val lowest = if (targetBeatMs != null) typical * 0.72 else if (compound) 420.0 else 290.0
        val highest = if (targetBeatMs != null) typical * 1.39 else if (compound) 2000.0 else 1450.0
        val stepLn = 0.035
        val bins = ceil(ln(highest / lowest) / stepLn).toInt() + 1
        val period = DoubleArray(bins) { lowest * Math.exp(it * stepLn) }
        val prior = DoubleArray(bins) { ln(period[it] / typical).let { d -> TEMPO_PRIOR * d * d } }
        val phases = grid.phases.size
        val states = bins * phases

        var cost = DoubleArray(states) { s -> prior[s / phases] + grid.cost[s % phases] * 1.5 }
        val back = Array(n) { IntArray(states) }
        val advance = Array(n) { IntArray(states) } // ticks moved since the previous chord
        for (i in 1 until n) {
            val d = times[i] - times[i - 1]
            val sigma = 14.0 + 0.05 * d.coerceAtMost(2000.0)
            // The longer the gap, the more the tempo may have changed across it.
            val tau = 0.032 + 0.02 * (d / 1000).coerceAtMost(2.0)
            val next = DoubleArray(states) { Double.POSITIVE_INFINITY }
            for (pb in 0 until bins) for (ph in 0 until phases) {
                val from = pb * phases + ph
                val base = cost[from]
                if (base == Double.POSITIVE_INFINITY) continue
                for (nb in maxOf(0, pb - 3)..minOf(bins - 1, pb + 3)) {
                    val drift = (nb - pb) * stepLn / tau
                    val c0 = base + drift * drift / 2 + prior[nb]
                    val x = grid.phases[ph] + d / period[nb] * grid.ticks // expected position from this beat
                    val b0 = floor(x / grid.ticks).toInt()
                    for (beat in maxOf(0, b0 - 1)..b0 + 1) {
                        val beatCost = c0 + BEAT_COST * beat
                        for (q in 0 until phases) {
                            val move = beat * grid.ticks + grid.phases[q] - grid.phases[ph]
                            if (move < 0 || (beat == 0 && !grid.compatible(ph, q))) continue
                            val dev = (beat * grid.ticks + grid.phases[q] - x) / grid.ticks * period[nb] / sigma
                            val c = beatCost + (dev * dev / 2).coerceAtMost(25.0) + grid.cost[q] + if (move == 0) SAME_TICK else 0.0
                            val to = nb * phases + q
                            if (c < next[to]) { next[to] = c; back[i][to] = from; advance[i][to] = move }
                        }
                    }
                }
            }
            cost = next
        }
        var s = cost.indices.minBy { cost[it] }
        val ticks = IntArray(n)
        val used = DoubleArray(n)
        val moves = IntArray(n)
        for (i in n - 1 downTo 0) {
            used[i] = period[s / phases]
            if (i > 0) { moves[i] = advance[i][s]; s = back[i][s] } else ticks[0] = grid.phases[s % phases]
        }
        for (i in 1 until n) ticks[i] = ticks[i - 1] + moves[i]
        // The printed tempo: overall time over overall beats, ignoring big pauses.
        var ms = 0.0
        var tk = 0
        val median = used.sorted()[n / 2]
        for (i in 1 until n) if (moves[i] in 1..grid.ticks * 4) { ms += times[i] - times[i - 1]; tk += moves[i] }
        val beatMs = if (tk >= grid.ticks * 2) (ms / tk * grid.ticks).coerceIn(median * 0.8, median * 1.25) else median
        return Rhythm(ticks, beatMs, grid.ticks, times)
    }

    private const val TEMPO_PRIOR = 1.2
    private const val BEAT_COST = 1.0

    // ------------------------------------------------------------------ bars

    /** How strongly each beat sounds like the start of something. */
    private fun accents(chords: List<Chord>, r: Rhythm): DoubleArray {
        val beats = (r.ticks.maxOrNull() ?: 0) / r.beatTicks + 1
        val a = DoubleArray(beats)
        val lows = chords.map { c -> c.notes.minOf { it.pitch } }
        val low = lows.sorted()[lows.size / 4]
        for ((i, c) in chords.withIndex()) {
            if (r.ticks[i] % r.beatTicks != 0) continue
            val gap = (if (i + 1 < chords.size) r.ticks[i + 1] - r.ticks[i] else r.beatTicks * 2).toDouble() / r.beatTicks
            val longest = c.notes.maxOf { r.tickAt(it.endMs) - r.ticks[i] } / r.beatTicks
            a[r.ticks[i] / r.beatTicks] = 1.0 +
                (if (lows[i] <= low) 1.2 else 0.0) +
                0.5 * gap.coerceAtMost(2.0) + 0.4 * longest.coerceAtMost(3.0) +
                0.25 * (c.notes.size - 1).coerceAtMost(4) + c.notes.maxOf { it.velocity } / 127.0
        }
        return a
    }

    /** Contrast between the first beats of bars and the rest, for bars of [per] beats starting at [offset]. */
    private fun contrast(a: DoubleArray, per: Int, offset: Int): Double {
        val mean = a.average()
        val sd = kotlin.math.sqrt(a.sumOf { (it - mean) * (it - mean) } / a.size).coerceAtLeast(1e-6)
        val downs = a.indices.filter { it % per == offset }
        if (downs.isEmpty()) return 0.0
        return (downs.sumOf { a[it] } / downs.size - mean) / sd * kotlin.math.sqrt(downs.size.toDouble())
    }

    /** Which beat (0 until [beatsPerBar]) the first full bar starts on. */
    fun downbeat(chords: List<Chord>, r: Rhythm, beatsPerBar: Int): Int {
        val a = accents(chords, r)
        if (a.size < beatsPerBar * 2) return 0
        // Most recordings start on beat 1, so another beat has to be clearly stronger.
        return (0 until beatsPerBar).maxBy { contrast(a, beatsPerBar, it) + if (it == 0) 1.0 else 0.0 }
    }

    /** 3 or 4 beats in a bar. */
    fun beatsPerBar(chords: List<Chord>, r: Rhythm): Int {
        val a = accents(chords, r)
        if (a.size < 12) return 4
        fun best(per: Int) = (0 until per).maxOf { contrast(a, per, it) }
        return if (best(3) > maxOf(best(4), best(2)) + 0.8) 3 else 4
    }

}
