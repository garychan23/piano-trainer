package com.pianotrainer.model

/**
 * A note as the correction editor stores it: relative to the start of its written measure,
 * so the same fix applies to every time that measure is played (repeats, D.C., codas).
 */
data class EditedNote(
    val pitch: Int,
    /** Quarter-note beats from the start of the measure. */
    val offsetBeats: Double,
    val durationBeats: Double,
    val hand: Hand,
    val velocity: Int = Note.DEFAULT_VELOCITY,
    val accent: Accent? = null,
    val roll: Roll? = null,
) {
    init {
        require(pitch in 0..127) { "pitch $pitch out of range" }
        require(durationBeats > 0) { "duration must be positive" }
    }
}

/**
 * Everything the person fixed in an OMR'd score, kept separately from the recognised
 * MusicXML so it survives re-opening the song (and could be re-applied if the PDF is
 * converted again). Applied on load, after parsing.
 */
data class ScoreCorrections(
    /** Written measure index -> the measure's full, corrected note list (replaces the original). */
    val measures: Map<Int, List<EditedNote>> = emptyMap(),
    /** New starting tempo in quarter notes per minute; later tempo changes scale with it. */
    val startBpm: Double? = null,
    /** Written measures the person has looked at and accepted (edited ones count too). */
    val reviewed: Set<Int> = emptySet(),
) {
    val isEmpty: Boolean get() = measures.isEmpty() && startBpm == null && reviewed.isEmpty()

    fun withMeasure(writtenIndex: Int, notes: List<EditedNote>) =
        copy(measures = measures + (writtenIndex to notes.sortedWith(NOTE_ORDER)), reviewed = reviewed + writtenIndex)

    /** Where a moved note ended up. */
    data class Moved(val corrections: ScoreCorrections, val measure: Int, val note: EditedNote)

    /**
     * Moves [note] of written measure [from] by [beats], into a neighbouring bar if it passes the bar line.
     * Null when there is no bar there. Only the bar the note came from counts as checked.
     */
    fun moveNote(song: Song, from: Int, note: EditedNote, beats: Double): Moved? {
        fun length(w: Int) = song.measures.firstOrNull { it.writtenIndex == w }?.durationBeats
        var to = from
        var offset = note.offsetBeats + beats
        while (offset < -1e-6) { to--; offset += length(to) ?: return null }
        while (offset >= (length(to) ?: return null) - 1e-6) { offset -= length(to)!!; to++ }
        val moved = note.copy(offsetBeats = offset.coerceAtLeast(0.0))
        val source = (measures[from] ?: notesOf(song, from)).toMutableList()
        if (!source.remove(note)) return null
        val next = if (to == from) withMeasure(from, source + moved)
        else withMeasure(from, source).withMeasure(to, (measures[to] ?: notesOf(song, to)) + moved)
        return Moved(next.copy(reviewed = reviewed + from), to, moved)
    }

    fun withoutMeasure(writtenIndex: Int) = copy(measures = measures - writtenIndex)

    fun markReviewed(writtenIndex: Int, done: Boolean = true) =
        copy(reviewed = if (done) reviewed + writtenIndex else reviewed - writtenIndex)

    /** Returns [song] with these corrections applied. */
    fun applyTo(song: Song): Song {
        if (measures.isEmpty() && startBpm == null) return song
        var notes = song.notes
        if (measures.isNotEmpty()) {
            val replaced = song.measures.filter { it.writtenIndex in measures }
            val replacedIdx = replaced.mapTo(HashSet()) { it.index }
            val kept = notes.filter { it.measureIndex !in replacedIdx }
            val added = replaced.flatMap { m ->
                measures.getValue(m.writtenIndex).map { e ->
                    Note(e.pitch, m.startBeat + e.offsetBeats, e.durationBeats, e.hand, e.velocity, m.index, accent = e.accent, roll = e.roll)
                }
            }
            notes = (kept + added).sortedWith(compareBy<Note> { it.startBeat }.thenBy { it.pitch })
        }
        val tempos = startBpm?.let { bpm ->
            val first = song.tempos.minByOrNull { it.beat }?.bpm ?: Song.DEFAULT_BPM
            val scale = bpm / first
            song.tempos.map { it.copy(bpm = it.bpm * scale) }
        } ?: song.tempos
        return song.copy(notes = notes, tempos = tempos)
    }

    companion object {
        val NOTE_ORDER = compareBy<EditedNote> { it.offsetBeats }.thenBy { it.pitch }

        /** The notes of written measure [writtenIndex] as the editor shows them (first time it's played). */
        fun notesOf(song: Song, writtenIndex: Int): List<EditedNote> {
            val m = song.measures.firstOrNull { it.writtenIndex == writtenIndex } ?: return emptyList()
            return song.notes.filter { it.measureIndex == m.index }
                .map { EditedNote(it.pitch, it.startBeat - m.startBeat, it.durationBeats, it.hand, it.velocity, it.accent, it.roll) }
                .sortedWith(NOTE_ORDER)
        }
    }
}
