package com.pianotrainer.transcribe

import kotlin.math.sqrt

/** Guesses the key signature and spells pitches in it. */
object KeyFinder {
    // Krumhansl-Kessler key profiles: how strongly each scale degree suggests the key.
    private val MAJOR = doubleArrayOf(6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88)
    private val MINOR = doubleArrayOf(6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17)

    /** Sharps (positive) or flats (negative) in the most likely key signature. */
    fun fifths(notes: List<RecordedNote>): Int {
        if (notes.isEmpty()) return 0
        val weight = DoubleArray(12)
        for (n in notes) weight[n.pitch.mod(12)] += (n.endMs - n.startMs).coerceIn(80.0, 1500.0)
        var best = 0
        var bestScore = Double.NEGATIVE_INFINITY
        for (tonic in 0 until 12) {
            for (minor in listOf(false, true)) {
                val profile = if (minor) MINOR else MAJOR
                val r = correlation(DoubleArray(12) { weight[(tonic + it) % 12] }, profile)
                // Signature of the (relative) major: fifths is pitch class * 7 mod 12, folded to -5..6.
                val majorTonic = if (minor) (tonic + 3) % 12 else tonic
                val f = ((majorTonic * 7) % 12).let { if (it > 6) it - 12 else it }
                if (r > bestScore) { bestScore = r; best = f }
            }
        }
        return best
    }

    private fun correlation(a: DoubleArray, b: DoubleArray): Double {
        val ma = a.average()
        val mb = b.average()
        var sab = 0.0; var saa = 0.0; var sbb = 0.0
        for (i in a.indices) { val x = a[i] - ma; val y = b[i] - mb; sab += x * y; saa += x * x; sbb += y * y }
        return if (saa == 0.0) 0.0 else sab / sqrt(saa * sbb)
    }

    /**
     * Spells [pitch] for a signature of [fifths]: every pitch class has one place in a run of twelve
     * fifths around the key, which gives the usual accidentals (in C: Bb, Eb, but F#, C#, G#).
     */
    fun spell(pitch: Int, fifths: Int): Spelling {
        val lowest = fifths - 3
        // Position on the line of fifths with C = 0: pitch class = 7 * position (mod 12).
        var p = (pitch.mod(12) * 7).mod(12)
        while (p < lowest) p += 12
        while (p >= lowest + 12) p -= 12
        val step = (p * 4).mod(7)               // C G D A E B F -> 0 4 1 5 2 6 3
        val alter = Math.floorDiv(p + 1, 7)     // F..B is one run of natural notes
        val octave = Math.floorDiv(pitch - alter, 12) - 1
        return Spelling(step, alter, octave)
    }

    /** What the signature does to a letter: -1, 0 or +1. */
    fun signatureAlter(step: Int, fifths: Int): Int {
        val sharpOrder = intArrayOf(3, 0, 4, 1, 5, 2, 6) // F C G D A E B
        val i = sharpOrder.indexOf(step)
        return when {
            fifths > 0 && i < fifths -> 1
            fifths < 0 && 6 - i < -fifths -> -1
            else -> 0
        }
    }
}
