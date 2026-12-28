package com.pianotrainer.game

import com.pianotrainer.model.Hand
import kotlin.math.abs
import kotlin.math.sqrt

/** Timing windows (spec defaults: Perfect ±50 ms, Good ±100 ms, Miss beyond). */
data class ScoringConfig(val perfectMs: Double = 50.0, val goodMs: Double = 100.0) {
    init { require(perfectMs in 0.0..goodMs) { "Perfect window must fit inside the Good window" } }
}

enum class Judgement { PERFECT, GOOD, MISS }

/** What happened when a key was pressed. */
sealed interface HitResult {
    data class Hit(val noteIndex: Int, val judgement: Judgement, val offsetMs: Double) : HitResult
    /** A key that matched no expected note (wrong pitch or nothing due). */
    data class Extra(val pitch: Int, val songMs: Double) : HitResult
}

data class ScoreStats(
    val perfect: Int,
    val good: Int,
    val miss: Int,
    val extra: Int,
    val combo: Int,
    val maxCombo: Int,
    val totalNotes: Int,
) {
    val judged: Int get() = perfect + good + miss
    /** Share of judged notes you hit (Perfect or Good), 0..100. */
    val accuracy: Double get() = if (judged == 0) 100.0 else (perfect + good) * 100.0 / judged
}

data class MeasureTrouble(val measureIndex: Int, val number: String, val misses: Int, val goods: Int, val extras: Int, val notes: Int) {
    val trouble: Double get() = misses + 0.4 * goods + 0.5 * extras
}

data class DynamicsComparison(
    val meanExpected: Double,
    val meanPlayed: Double,
    /** Pearson correlation between marked and played velocity; null when there's no variation to compare. */
    val correlation: Double?,
    /** Expected velocity level -> average velocity you played at that level. */
    val byLevel: Map<Int, Double>,
)

data class SongSummary(
    val stats: ScoreStats,
    /** Mean timing offset of hits in ms; negative = early, positive = late. */
    val meanOffsetMs: Double?,
    val offsetStdDevMs: Double?,
    val hardestMeasures: List<MeasureTrouble>,
    val dynamics: DynamicsComparison?,
)

/**
 * Judges played notes against the timeline. All times are song milliseconds (100 %
 * speed timeline) *as heard*, already corrected for input and output latency, so the
 * engine itself has no notion of devices or tempo.
 *
 * Not thread-safe: feed it from one thread (the app uses the main thread).
 */
class ScoringEngine(
    private val timeline: Timeline,
    val config: ScoringConfig = ScoringConfig(),
    hands: Set<Hand> = setOf(Hand.RIGHT, Hand.LEFT),
) {
    private val notes = timeline.notes
    /** The furthest any note's allowed time reaches from where it is drawn (rolled chords). */
    private val slack = notes.maxOfOrNull { maxOf(it.startMs - it.earliestMs, it.latestMs - it.startMs) } ?: 0.0

    /** How early (negative) or late a key press is; anywhere inside a roll's time is exactly right. */
    private fun offset(n: TimedNote, songMs: Double) = when {
        songMs < n.earliestMs -> songMs - n.earliestMs
        songMs > n.latestMs -> songMs - n.latestMs
        else -> 0.0
    }

    private val scored = BooleanArray(notes.size) { notes[it].hand in hands }

    /** Per-note judgement: -1 = not yet judged, otherwise [Judgement.ordinal]. Read by the renderer. */
    val judgements = IntArray(notes.size) { -1 }
    val offsets = DoubleArray(notes.size)
    val playedVelocity = IntArray(notes.size)
    private val extras = ArrayList<Pair<Int, Double>>()

    var combo = 0; private set
    var maxCombo = 0; private set
    /** Most recent judgement for the on-screen popup. */
    var lastJudgement: Judgement? = null; private set
    var lastJudgementAtMs = Double.NEGATIVE_INFINITY; private set

    /** Notes that need judging start at or after this index (all earlier ones are judged or unscored). */
    private var missCursor = 0

    val totalScoredNotes = scored.count { it }

    fun isScored(index: Int) = scored[index]

    /** A key was pressed at [songMs]. */
    fun onNoteOn(pitch: Int, velocity: Int, songMs: Double): HitResult {
        advance(songMs - config.goodMs) // anything already out of reach is a miss first
        var best = -1
        var bestDelta = Double.MAX_VALUE
        var i = timeline.firstNoteStartingAtOrAfter(songMs - config.goodMs - slack)
        while (i < notes.size) {
            val n = notes[i]
            if (n.startMs > songMs + config.goodMs + slack) break
            if (scored[i] && judgements[i] < 0 && n.pitch == pitch) {
                val d = abs(offset(n, songMs))
                if (d <= config.goodMs && d < bestDelta) { bestDelta = d; best = i }
            }
            i++
        }
        if (best < 0) {
            extras += pitch to songMs
            return HitResult.Extra(pitch, songMs)
        }
        val offset = offset(notes[best], songMs)
        val j = if (abs(offset) <= config.perfectMs) Judgement.PERFECT else Judgement.GOOD
        judgements[best] = j.ordinal
        offsets[best] = offset
        playedVelocity[best] = velocity
        combo++
        if (combo > maxCombo) maxCombo = combo
        lastJudgement = j
        lastJudgementAtMs = songMs
        return HitResult.Hit(best, j, offset)
    }

    /** Marks every scored note whose Good window has closed before [songMs] as a miss. */
    fun advance(songMs: Double): Int {
        var missed = 0
        while (missCursor < notes.size && notes[missCursor].latestMs + config.goodMs < songMs) {
            if (scored[missCursor] && judgements[missCursor] < 0) {
                judgements[missCursor] = Judgement.MISS.ordinal
                combo = 0
                lastJudgement = Judgement.MISS
                lastJudgementAtMs = notes[missCursor].latestMs + config.goodMs
                missed++
            }
            missCursor++
        }
        return missed
    }

    /** Forget everything from [songMs] on (seeking back or looping a section). */
    fun resetFrom(songMs: Double) {
        val from = timeline.firstNoteStartingAtOrAfter(songMs - config.goodMs)
        for (i in from until notes.size) { judgements[i] = -1; offsets[i] = 0.0; playedVelocity[i] = 0 }
        extras.removeAll { it.second >= songMs - config.goodMs }
        missCursor = minOf(missCursor, from)
        combo = 0
        lastJudgement = null
        lastJudgementAtMs = Double.NEGATIVE_INFINITY
    }

    fun stats(): ScoreStats {
        var p = 0; var g = 0; var m = 0
        for (i in judgements.indices) when (judgements[i]) {
            0 -> p++
            1 -> g++
            2 -> m++
        }
        return ScoreStats(p, g, m, extras.size, combo, maxCombo, totalScoredNotes)
    }

    fun summary(): SongSummary {
        val hits = judgements.indices.filter { judgements[it] == Judgement.PERFECT.ordinal || judgements[it] == Judgement.GOOD.ordinal }
        val mean = hits.takeIf { it.isNotEmpty() }?.map { offsets[it] }?.average()
        val sd = mean?.let { m -> sqrt(hits.map { (offsets[it] - m) * (offsets[it] - m) }.average()) }

        val byMeasure = HashMap<Int, IntArray>() // misses, goods, extras, notes
        for (i in notes.indices) {
            if (!scored[i] || judgements[i] < 0) continue
            val a = byMeasure.getOrPut(notes[i].measureIndex) { IntArray(4) }
            when (judgements[i]) { 2 -> a[0]++; 1 -> a[1]++ }
            a[3]++
        }
        for ((_, t) in extras) byMeasure.getOrPut(timeline.measureIndexAt(t)) { IntArray(4) }[2]++
        val measures = timeline.song.measures
        val hardest = byMeasure.map { (idx, a) ->
            MeasureTrouble(idx, measures.getOrNull(idx)?.number ?: "${idx + 1}", a[0], a[1], a[2], a[3])
        }.filter { it.trouble > 0 }.sortedByDescending { it.trouble }.take(3)

        val dyn = if (hits.size >= 4) {
            val exp = hits.map { notes[it].velocity.toDouble() }
            val played = hits.map { playedVelocity[it].toDouble() }
            DynamicsComparison(
                meanExpected = exp.average(),
                meanPlayed = played.average(),
                correlation = pearson(exp, played),
                byLevel = hits.groupBy { notes[it].velocity }.mapValues { (_, l) -> l.map { playedVelocity[it] }.average() }.toSortedMap(),
            )
        } else null

        return SongSummary(stats(), mean, sd, hardest, dyn)
    }

    private fun pearson(a: List<Double>, b: List<Double>): Double? {
        val ma = a.average(); val mb = b.average()
        var cov = 0.0; var va = 0.0; var vb = 0.0
        for (i in a.indices) { cov += (a[i] - ma) * (b[i] - mb); va += (a[i] - ma) * (a[i] - ma); vb += (b[i] - mb) * (b[i] - mb) }
        if (va < 1e-9 || vb < 1e-9) return null
        return cov / sqrt(va * vb)
    }
}
