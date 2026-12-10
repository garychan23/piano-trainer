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

    /**
     * What a person types: "c#5", "Bb3", "F♯4", "eb 4". Returns null for anything else,
     * or a note outside the piano. A missing octave means octave 4.
     */
    fun parseOrNull(text: String): Int? {
        val t = text.trim().replace("♯", "#").replace("♭", "b").replace(" ", "")
        val m = Regex("^([A-Ga-g])([#b]*)(-?\\d)?$").find(t) ?: return null
        val alter = m.groupValues[2].count { it == '#' } - m.groupValues[2].count { it == 'b' }
        val octave = m.groupValues[3].ifEmpty { "4" }.toInt()
        val p = fromStep(m.groupValues[1][0], alter, octave)
        return p.takeIf { it in A0..C8 }
    }

    fun name(pitch: Int): String = NAMES[pitch.mod(12)] + (pitch / 12 - 1)

    fun isBlackKey(pitch: Int): Boolean = when (pitch.mod(12)) {
        1, 3, 6, 8, 10 -> true
        else -> false
    }
}
