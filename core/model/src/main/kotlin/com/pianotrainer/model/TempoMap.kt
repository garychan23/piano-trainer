package com.pianotrainer.model

/**
 * Converts between quarter-note beats and milliseconds for a piecewise-constant
 * tempo track. Both directions are O(log n) in the number of tempo changes.
 */
class TempoMap(changes: List<TempoChange>) {
    private val segments: List<TempoChange>
    /** Millisecond position at which each segment starts. */
    private val segmentStartMs: DoubleArray

    init {
        require(changes.isNotEmpty()) { "TempoMap needs at least one tempo" }
        require(changes.all { it.bpm > 0.0 }) { "Tempo must be positive" }
        // Sort, drop duplicates at the same beat (last one wins), and make sure we start at beat 0.
        val sorted = changes.sortedBy { it.beat }
            .groupBy { it.beat }.map { it.value.last() }
            .toMutableList()
        if (sorted.first().beat > 0.0) sorted.add(0, TempoChange(0.0, sorted.first().bpm))
        segments = sorted
        segmentStartMs = DoubleArray(segments.size)
        for (i in 1 until segments.size) {
            val prev = segments[i - 1]
            segmentStartMs[i] = segmentStartMs[i - 1] + (segments[i].beat - prev.beat) * msPerBeat(prev.bpm)
        }
    }

    val changes: List<TempoChange> get() = segments

    fun bpmAt(beat: Double): Double = segments[segmentIndexForBeat(beat)].bpm

    fun beatToMs(beat: Double): Double {
        val i = segmentIndexForBeat(beat)
        val s = segments[i]
        return segmentStartMs[i] + (beat - s.beat) * msPerBeat(s.bpm)
    }

    fun msToBeat(ms: Double): Double {
        val i = segmentIndexForMs(ms)
        val s = segments[i]
        return s.beat + (ms - segmentStartMs[i]) / msPerBeat(s.bpm)
    }

    /** Duration in ms of a span of beats, honouring tempo changes inside it. */
    fun durationMs(startBeat: Double, durationBeats: Double): Double =
        beatToMs(startBeat + durationBeats) - beatToMs(startBeat)

    private fun segmentIndexForBeat(beat: Double): Int {
        var lo = 0
        var hi = segments.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (segments[mid].beat <= beat) lo = mid else hi = mid - 1
        }
        return lo
    }

    private fun segmentIndexForMs(ms: Double): Int {
        var lo = 0
        var hi = segments.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (segmentStartMs[mid] <= ms) lo = mid else hi = mid - 1
        }
        return lo
    }

    companion object {
        fun msPerBeat(bpm: Double) = 60_000.0 / bpm
    }
}
