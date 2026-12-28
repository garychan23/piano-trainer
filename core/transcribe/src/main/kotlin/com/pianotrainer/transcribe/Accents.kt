package com.pianotrainer.transcribe

import kotlin.math.abs

/** Finds notes struck clearly harder than the ones around them in the same hand. */
internal object Accents {
    /** How many strikes before and after a note it is compared with. */
    private const val REACH = 6
    /** With fewer neighbours than this there's nothing to compare with. */
    private const val ENOUGH = 5

    /** [velocities] are the strikes of one hand in order; true marks an accent. */
    fun find(velocities: List<Int>): BooleanArray = BooleanArray(velocities.size) { i ->
        val near = around(velocities, i)
        if (near.size < ENOUGH) return@BooleanArray false
        val usual = median(near)
        val uneven = median(near.map { abs(it - usual) }) * 1.5
        // Someone who plays unevenly has to stand out more.
        velocities[i] - usual >= maxOf(18.0, usual * 0.22, uneven * 2.8)
    }

    /** The loudness strike [i] would have had without its accent. */
    fun usual(velocities: List<Int>, i: Int): Int = around(velocities, i).ifEmpty { listOf(velocities[i]) }.let(::median).toInt()

    private fun around(v: List<Int>, i: Int) = (maxOf(0, i - REACH)..minOf(v.lastIndex, i + REACH)).filter { it != i }.map { v[it] }
    private fun median(v: List<Int>): Double = v.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2.0 }
    private fun median(v: Iterable<Double>): Double = v.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2.0 }
}
