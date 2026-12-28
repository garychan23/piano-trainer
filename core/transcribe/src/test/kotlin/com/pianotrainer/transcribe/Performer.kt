package com.pianotrainer.transcribe

import com.pianotrainer.model.Song
import java.util.Random
import kotlin.math.sin

/** Plays a song the way a person would: uneven timing, drifting tempo, notes let go early or late. */
internal class Performer(
    seed: Long, private val jitterMs: Double = 12.0, private val drift: Double = 0.05,
    /** Plays written accents and rolled chords; otherwise every chord is struck and evenly loud. */
    private val expressive: Boolean = false,
) {
    private val rnd = Random(seed)

    class Performance(val take: Take, /** For each recorded note id, the note of the song it came from. */ val source: List<Int>)

    fun play(song: Song, bpm: Double, click: ClickTrack? = null, fromBeat: Double = 0.0, beats: Double = 200.0): Performance {
        val phase = rnd.nextDouble() * 6
        // Tempo wanders slowly when there's no metronome.
        fun ms(beat: Double): Double {
            val t = (beat - fromBeat) * 60_000.0 / bpm
            return if (click != null) t else t + drift * 60_000.0 / bpm * 4 * (sin((beat - fromBeat) / 8 * 1.0 + phase) - sin(phase))
        }
        val order = song.notes.filter { it.roll != null }.groupBy { Triple(it.startBeat, it.roll, if (it.roll!!.acrossHands) null else it.hand) }
            .values.flatMap { c -> val step = 35 + rnd.nextDouble() * 40; c.sortedBy { if (it.roll!!.down) -it.pitch else it.pitch }.mapIndexed { i, n -> n to i * step } }.toMap()
        val raw = song.notes.withIndex().filter { it.value.startBeat >= fromBeat && it.value.startBeat < fromBeat + beats }.map { (i, n) ->
            val start = ms(n.startBeat) + rnd.nextGaussian() * jitterMs + if (expressive) order[n] ?: 0.0 else 0.0
            val full = ms(n.endBeat) - ms(n.startBeat)
            val end = start + full * (0.72 + rnd.nextDouble() * 0.33)
            i to RecordedNote(0, n.pitch, (70 + rnd.nextGaussian() * 8 + if (expressive && n.accent != null) 26 else 0).toInt().coerceIn(20, 120), start, maxOf(end, start + 40))
        }.sortedWith(compareBy({ it.second.startMs }, { it.second.pitch }))
        return Performance(Take(raw.mapIndexed { i, (_, n) -> n.copy(id = i) }, click = click), raw.map { it.first })
    }
}
