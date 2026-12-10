package com.pianotrainer.model

object Pitch {
    const val A0 = 21
    const val C4 = 60
    const val C8 = 108

    private val NAMES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
    private val STEP_SEMITONES = mapOf('C' to 0, 'D' to 2, 'E' to 4, 'F' to 5, 'G' to 7, 'A' to 9, 'B' to 11)

    /** MIDI number from a MusicXML-style step/alter/octave (C4 = 60). */
    fun fromStep(step: Char, alter: Int, octave: Int): Int {
        val semis = STEP_SEMITONES[step.uppercaseChar()] ?: throw IllegalArgumentException("Bad step: $step")
        return (octave + 1) * 12 + semis + alter
    }

    /** Parses names like "C4", "F#3", "Bb2". */
    fun parse(name: String): Int {
        val step = name[0]
        var i = 1
        var alter = 0
        while (i < name.length && (name[i] == '#' || name[i] == 'b')) {
            alter += if (name[i] == '#') 1 else -1
            i++
        }
        return fromStep(step, alter, name.substring(i).toInt())
    }

    fun name(pitch: Int): String = NAMES[pitch.mod(12)] + (pitch / 12 - 1)

    fun isBlackKey(pitch: Int): Boolean = when (pitch.mod(12)) {
        1, 3, 6, 8, 10 -> true
        else -> false
    }
}
