package com.pianotrainer.app.data

import com.pianotrainer.model.Hand
import com.pianotrainer.model.TimeSignature
import com.pianotrainer.transcribe.AccentChoice
import com.pianotrainer.transcribe.AddedNote
import com.pianotrainer.transcribe.Clef
import com.pianotrainer.transcribe.ClickTrack
import com.pianotrainer.transcribe.NoteEdit
import com.pianotrainer.transcribe.NoteType
import com.pianotrainer.transcribe.PedalSpan
import com.pianotrainer.transcribe.RecordedNote
import com.pianotrainer.transcribe.RollChoice
import com.pianotrainer.transcribe.Take
import com.pianotrainer.transcribe.TranscribeOptions
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.roundToLong

/** Replaces [file] in one step, so being interrupted can't leave half a file behind. */
internal fun writeSafely(file: File, bytes: ByteArray) {
    val tmp = File(file.parentFile, file.name + ".tmp")
    tmp.writeBytes(bytes)
    if (!tmp.renameTo(file)) { file.writeBytes(bytes); tmp.delete() }
}

/** Reads and writes take.json: every key press as played, plus how the person chose to write it out. */
object RecordingJson {
    private const val FILE = "take.json"

    fun write(dir: File, take: Take, options: TranscribeOptions) {
        val root = JSONObject().put("version", 1)
        root.put("notes", JSONArray().apply {
            take.notes.forEach { put(JSONArray().put(it.id).put(it.pitch).put(it.velocity).put(round(it.startMs)).put(round(it.endMs))) }
        })
        root.put("pedals", JSONArray().apply { take.pedals.forEach { put(JSONArray().put(round(it.downMs)).put(round(it.upMs))) } })
        take.click?.let { root.put("click", JSONObject().put("bpm", it.quarterBpm).put("time", it.timeSignature.toString())) }
        root.put("options", JSONObject().apply {
            options.timeSignature?.let { put("time", it.toString()) }
            options.quarterBpm?.let { put("bpm", it) }
            put("barShift", options.barShift)
            put("finest", options.finest.name)
            put("triplets", options.triplets)
            options.fifths?.let { put("fifths", it) }
            options.splitAt?.let { put("splitAt", it) }
            put("removed", JSONArray(options.removed.sorted()))
            options.markedBpm?.let { put("markedBpm", it) }
            put("lowerClef", options.lowerClef.name)
            put("ottava", options.ottava)
            put("findAccents", options.findAccents)
            put("findRolls", options.findRolls)
            put("edits", JSONObject().apply { options.edits.forEach { (id, e) -> put(id.toString(), write(e)) } })
            put("added", JSONArray().apply {
                options.added.forEach { put(JSONArray().put(it.id).put(it.anchor).put(it.offset).put(it.ticks).put(it.pitch).put(it.hand.name).put(it.velocity)) }
            })
            put("hands", JSONObject().apply { options.hands.forEach { (id, h) -> put(id.toString(), h.name) } })
        })
        writeSafely(File(dir, FILE), root.toString().toByteArray())
    }

    fun read(dir: File): Pair<Take, TranscribeOptions> {
        val root = JSONObject(File(dir, FILE).readText())
        val notes = root.getJSONArray("notes").arrays().map { RecordedNote(it.getInt(0), it.getInt(1), it.getInt(2), it.getDouble(3), it.getDouble(4)) }
        val pedals = root.getJSONArray("pedals").arrays().map { PedalSpan(it.getDouble(0), it.getDouble(1)) }
        val click = root.optJSONObject("click")?.let { ClickTrack(it.getDouble("bpm"), time(it.getString("time"))) }
        val o = root.getJSONObject("options")
        val hands = o.getJSONObject("hands")
        val removed = o.getJSONArray("removed")
        return Take(notes, pedals, click) to TranscribeOptions(
            timeSignature = if (o.has("time")) time(o.getString("time")) else null,
            quarterBpm = if (o.has("bpm")) o.getDouble("bpm") else null,
            barShift = o.getInt("barShift"),
            finest = NoteType.valueOf(o.getString("finest")),
            triplets = o.getBoolean("triplets"),
            fifths = if (o.has("fifths")) o.getInt("fifths") else null,
            splitAt = if (o.has("splitAt")) o.getInt("splitAt") else null,
            removed = (0 until removed.length()).mapTo(HashSet()) { removed.getInt(it) },
            // The rest came with version 0.9, so older recordings don't have it.
            markedBpm = if (o.has("markedBpm")) o.getDouble("markedBpm") else null,
            lowerClef = Clef.entries.firstOrNull { it.name == o.optString("lowerClef") } ?: Clef.BASS,
            ottava = o.optBoolean("ottava"),
            findAccents = o.optBoolean("findAccents", true),
            findRolls = o.optBoolean("findRolls", true),
            edits = o.optJSONObject("edits")?.let { e -> e.keys().asSequence().associate { it.toInt() to readEdit(e.getJSONObject(it)) } } ?: emptyMap(),
            added = o.optJSONArray("added")?.arrays()?.map {
                AddedNote(it.getInt(0), it.getInt(1), it.getInt(2), it.getInt(3), it.getInt(4), Hand.valueOf(it.getString(5)), it.getInt(6))
            } ?: emptyList(),
            hands = hands.keys().asSequence().associate { it.toInt() to Hand.valueOf(hands.getString(it)) },
        )
    }

    private fun write(e: NoteEdit) = JSONObject().apply {
        e.pitch?.let { put("pitch", it) }
        if (e.shift != 0) put("shift", e.shift)
        e.ticks?.let { put("ticks", it) }
        e.accent?.let { put("accent", it.name) }
        e.roll?.let { put("roll", it.name) }
    }

    private fun readEdit(o: JSONObject) = NoteEdit(
        pitch = if (o.has("pitch")) o.getInt("pitch") else null,
        shift = o.optInt("shift"),
        ticks = if (o.has("ticks")) o.getInt("ticks") else null,
        accent = if (o.has("accent")) AccentChoice.valueOf(o.getString("accent")) else null,
        roll = if (o.has("roll")) RollChoice.valueOf(o.getString("roll")) else null,
    )

    private fun round(ms: Double) = (ms * 10).roundToLong() / 10.0
    private fun time(s: String) = s.split('/').let { TimeSignature(it[0].toInt(), it[1].toInt()) }
    private fun JSONArray.arrays() = (0 until length()).map { getJSONArray(it) }
}
