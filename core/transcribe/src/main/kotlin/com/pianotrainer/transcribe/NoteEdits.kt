package com.pianotrainer.transcribe

import com.pianotrainer.model.Accent
import com.pianotrainer.model.Hand
import com.pianotrainer.model.Roll
import kotlin.math.abs
import kotlin.math.roundToInt

/** A person's say on accents, overruling what was heard. */
enum class AccentChoice(val accent: Accent?) { NONE(null), NORMAL(Accent.NORMAL), STRONG(Accent.STRONG) }

/** A person's say on whether a chord is rolled. */
enum class RollChoice(val roll: Roll?) { NONE(null), UP(Roll()), DOWN(Roll(down = true)) }

/** What a person changed about one note. Null means "as recorded". */
data class NoteEdit(
    val pitch: Int? = null,
    /** Ticks moved from where it was heard. */
    val shift: Int = 0,
    /** Written length in ticks. */
    val ticks: Int? = null,
    val accent: AccentChoice? = null,
    val roll: RollChoice? = null,
)

/**
 * A note that wasn't played but put in by hand. It is placed relative to a played note, so it stays
 * in the right spot when the tempo, bar lines or time signature are read differently.
 */
data class AddedNote(
    val id: Int,
    /** The [RecordedNote.id] it is placed from. */
    val anchor: Int,
    /** Ticks after (or before) the anchor's own place. */
    val offset: Int,
    val ticks: Int,
    val pitch: Int,
    val hand: Hand,
    val velocity: Int,
) {
    companion object {
        /** Ids of added notes start here, well clear of recorded ones. */
        const val FIRST_ID = 1_000_000
    }
}

/** Changes note [id]; edits on several notes at once go through the list version. */
fun TranscribeOptions.edit(id: Int, change: (NoteEdit) -> NoteEdit) = edit(listOf(id), change)

fun TranscribeOptions.edit(ids: Collection<Int>, change: (NoteEdit) -> NoteEdit): TranscribeOptions =
    copy(edits = edits + ids.associateWith { change(edits[it] ?: NoteEdit()) })

/** Puts a new note at [tick] (counted like [NotePlace.tick]) and returns it with its id. */
fun TranscribeOptions.add(take: Take, score: Score, tick: Int, ticks: Int, pitch: Int, hand: Hand): Pair<TranscribeOptions, Int>? {
    val anchor = take.notes.mapNotNull { n -> score.places[n.id]?.let { n to it.playedTick } }.minByOrNull { abs(it.second - tick) }
        // Every played note was deleted: the first one still says where the music starts.
        ?: take.notes.firstOrNull()?.let { it to 0 } ?: return null
    val id = (added.maxOfOrNull { it.id } ?: (AddedNote.FIRST_ID - 1)) + 1
    val near = score.places.values.filter { it.hand == hand }.minByOrNull { abs(it.tick - tick) }
    val note = AddedNote(id, anchor.first.id, tick - anchor.second, ticks, pitch, hand, near?.velocity ?: anchor.first.velocity)
    return copy(added = added + note) to id
}

/** Writes everything with note values [factor] times as long, as if the beat were that much faster. */
fun TranscribeOptions.withBeatScaled(factor: Double, playedBpm: Double): TranscribeOptions {
    fun Int.scaled() = (this * factor).roundToInt()
    return copy(
        quarterBpm = (playedBpm * factor).coerceIn(20.0, 400.0),
        markedBpm = markedBpm?.let { (it * factor).coerceIn(MIN_BPM, MAX_BPM) },
        edits = edits.mapValues { (_, e) -> e.copy(shift = e.shift.scaled(), ticks = e.ticks?.scaled()?.coerceAtLeast(3)) },
        added = added.map { it.copy(offset = it.offset.scaled(), ticks = it.ticks.scaled().coerceAtLeast(3)) },
    )
}

/** The slowest and fastest tempo, in quarter notes per minute, that can be typed in. */
const val MIN_BPM = 10.0
const val MAX_BPM = 500.0

/** The recording with its own timing but with wrong notes put right, for listening to it as it was played. */
fun Take.corrected(options: TranscribeOptions, playedBpm: Double): Take {
    val msPerTick = 60_000.0 / playedBpm / TPQ
    val byId = notes.associateBy { it.id }
    val all = notes + options.added.mapNotNull { a ->
        val start = (byId[a.anchor] ?: return@mapNotNull null).startMs + a.offset * msPerTick
        RecordedNote(a.id, a.pitch, a.velocity, start, start + a.ticks * msPerTick)
    }
    return copy(notes = all.filter { it.id !in options.removed }.map { n ->
        val e = options.edits[n.id] ?: return@map n
        val start = n.startMs + e.shift * msPerTick
        n.copy(
            pitch = e.pitch ?: n.pitch,
            velocity = e.accent?.accent?.applyTo(n.velocity) ?: n.velocity,
            startMs = start,
            endMs = if (e.ticks != null) start + e.ticks * msPerTick else n.endMs + e.shift * msPerTick,
        )
    }.sortedBy { it.startMs })
}
