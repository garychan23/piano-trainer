package com.pianotrainer.transcribe

import com.pianotrainer.model.Roll

/**
 * Finds rolled chords: three or more keys struck one after another, straight up or down, quickly,
 * and all left sounding together. A fast run looks similar but lets go of its first keys, or goes on.
 */
internal object RollFinder {
    /** Longest wait between two notes of a roll. */
    private const val MAX_GAP = 130.0
    /** Longest average wait. */
    private const val MAX_MEAN_GAP = 95.0
    private const val MAX_NOTES = 12
    /** Notes this close are struck together, whatever their order. */
    private const val TOGETHER = 15.0

    fun find(notes: List<RecordedNote>): List<Chord> {
        val s = notes.sortedBy { it.startMs }
        val out = mutableListOf<Chord>()
        var i = 0
        while (i < s.size) {
            var end = i
            while (end + 1 < s.size && end - i + 1 < MAX_NOTES && s[end + 1].startMs - s[end].startMs <= MAX_GAP) end++
            val found = (end downTo i + 2).firstNotNullOfOrNull { j -> roll(s, i, j)?.let { j to it } }
            if (found == null) { i++; continue }
            val (j, r) = found
            out += Chord(s[i].startMs, s.subList(i, j + 1).toList(), r)
            i = j + 1
        }
        return out
    }

    private fun roll(s: List<RecordedNote>, from: Int, to: Int): Roll? {
        val g = s.subList(from, to + 1)
        val last = g.last().startMs
        val spread = last - g[0].startMs
        val strikes = 1 + g.zipWithNext().count { (a, b) -> b.startMs - a.startMs > 12 }
        if (strikes < 3 || spread < maxOf(60.0, 20.0 * (g.size - 1))) return null
        val gap = spread / (strikes - 1)
        if (gap > MAX_MEAN_GAP) return null
        if (g.distinctBy { it.pitch }.size < g.size) return null
        // Everything has to ring together once the last note is down.
        if (g.any { it.endMs < last + maxOf(80.0, gap * 1.2) }) return null
        // Part of a longer run, not a chord.
        val apart = maxOf(60.0, gap * 1.6)
        if (to + 1 < s.size && s[to + 1].startMs - last < apart) return null
        if (from > 0 && g[0].startMs - s[from - 1].startMs < apart) return null

        for (down in listOf(false, true)) {
            if (inOrder(g, down) && even(g)) return Roll(down)
            // Both hands at once: each has to be in order by itself.
            val byPitch = g.sortedBy { it.pitch }
            for (k in 1 until byPitch.size) {
                val low = byPitch.subList(0, k)
                val high = byPitch.subList(k, byPitch.size)
                if ((isRoll(low, down) || isRoll(high, down)) && (isRoll(low, down) || isStruck(low)) && (isRoll(high, down) || isStruck(high))) {
                    return Roll(down)
                }
            }
        }
        return null
    }

    /** The notes come at an even pace; one note before a struck chord doesn't. */
    private fun even(g: List<RecordedNote>): Boolean {
        val t = g.map { it.startMs }.sorted()
        return t.zipWithNext { x, y -> y - x }.max() <= (t.last() - t.first()) * 0.66
    }

    private fun inOrder(g: List<RecordedNote>, down: Boolean): Boolean = g.all { a ->
        g.all { b -> b.startMs - a.startMs <= TOGETHER || (if (down) b.pitch < a.pitch else b.pitch > a.pitch) }
    }

    private fun spread(g: List<RecordedNote>) = g.maxOf { it.startMs } - g.minOf { it.startMs }
    private fun isRoll(g: List<RecordedNote>, down: Boolean) = g.size >= 3 && spread(g) >= 20.0 * (g.size - 1) && inOrder(g, down) && even(g)
    private fun isStruck(g: List<RecordedNote>) = spread(g) <= 35

    /** The part of a rolled chord that one hand plays: whether that hand rolls too. */
    fun handRolls(mine: List<RecordedNote>): Boolean = mine.size >= 2 && spread(mine) >= 18.0 * (mine.size - 1)

    /** One roll that starts in one hand and finishes in the other. */
    fun crossesHands(left: List<RecordedNote>, right: List<RecordedNote>, down: Boolean): Boolean {
        if (left.isEmpty() || right.isEmpty()) return false
        val (first, second) = if (down) right to left else left to right
        val all = left + right
        val gap = spread(all) / (all.size - 1)
        // The second hand comes in where the next note of the roll is due, not together with the first.
        return second.minOf { it.startMs } - first.maxOf { it.startMs } > maxOf(22.0, gap * 0.6)
    }
}
