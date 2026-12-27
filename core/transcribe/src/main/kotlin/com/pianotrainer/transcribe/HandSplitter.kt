package com.pianotrainer.transcribe

import com.pianotrainer.model.Hand
import kotlin.math.abs
import kotlin.math.exp

/**
 * Decides which hand played each note. MIDI doesn't say, so this looks for the most comfortable way
 * to share the notes: each hand stays within reach, moves as little as it can, and doesn't cross.
 */
internal object HandSplitter {
    private const val BEAM = 40

    private class HandState(val center: Double, val timeMs: Double, val held: List<RecordedNote>)
    private class Path(val cost: Double, val left: HandState, val right: HandState, val prev: Path?, val leftCount: Int)

    /** [chords] are groups struck together, in time order. Returns the hand for every note id. */
    fun split(chords: List<List<RecordedNote>>): Map<Int, Hand> {
        if (chords.isEmpty()) return emptyMap()
        val start = HandState(0.0, Double.NEGATIVE_INFINITY, emptyList())
        var beam = listOf(Path(0.0, start, start, null, 0))
        val sorted = chords.map { c -> c.sortedBy { it.pitch } }
        for (chord in sorted) {
            val t = chord.minOf { it.startMs }
            val next = ArrayList<Path>(beam.size * (chord.size + 1))
            for (p in beam) for (k in 0..chord.size) {
                val l = chord.subList(0, k)
                val r = chord.subList(k, chord.size)
                val lHeld = p.left.held.filter { it.endMs > t + 40 }
                val rHeld = p.right.held.filter { it.endMs > t + 40 }
                var cost = p.cost + handCost(l, lHeld, p.left, t, Hand.LEFT) + handCost(r, rHeld, p.right, t, Hand.RIGHT)
                val leftTop = (l + lHeld).maxOfOrNull { it.pitch }
                val rightLow = (r + rHeld).minOfOrNull { it.pitch }
                if (leftTop != null && rightLow != null && leftTop >= rightLow) cost += 2.2
                // Notes close together usually belong to one hand.
                if (l.isNotEmpty() && r.isNotEmpty()) cost += 0.3 * (7 - (r.first().pitch - l.last().pitch)).coerceAtLeast(0)
                next += Path(cost, advance(p.left, l, lHeld, t), advance(p.right, r, rHeld, t), p, k)
            }
            next.sortBy { it.cost }
            beam = if (next.size > BEAM) next.subList(0, BEAM).toList() else next
        }
        val out = HashMap<Int, Hand>()
        var p: Path? = beam.first()
        for (i in sorted.indices.reversed()) {
            sorted[i].forEachIndexed { j, n -> out[n.id] = if (j < p!!.leftCount) Hand.LEFT else Hand.RIGHT }
            p = p!!.prev
        }
        return out
    }

    private fun advance(s: HandState, played: List<RecordedNote>, held: List<RecordedNote>, t: Double): HandState =
        if (played.isEmpty()) HandState(s.center, s.timeMs, held)
        else HandState(played.map { it.pitch }.average(), t, held + played)

    private fun handCost(played: List<RecordedNote>, held: List<RecordedNote>, s: HandState, t: Double, hand: Hand): Double {
        if (played.isEmpty()) return 0.0
        var cost = 0.0
        val all = played + held
        val span = all.maxOf { it.pitch } - all.minOf { it.pitch }
        cost += when {
            span > 16 -> 6.0 + (span - 16) * 0.5
            span > 12 -> 0.6 + (span - 12) * 0.6
            else -> 0.0
        }
        if (all.size > 5) cost += 4.0 * (all.size - 5)
        // Each hand prefers its own half of the keyboard.
        for (n in played) {
            cost += if (hand == Hand.RIGHT) (63 - n.pitch).coerceAtLeast(0) * 0.035 else (n.pitch - 63).coerceAtLeast(0) * 0.13
        }
        // Moving costs more the less time there is to do it.
        if (s.timeMs != Double.NEGATIVE_INFINITY) {
            val dist = abs(played.map { it.pitch }.average() - s.center)
            cost += dist * 0.10 * (0.5 + exp(-(t - s.timeMs) / 1800.0))
        }
        return cost
    }
}
