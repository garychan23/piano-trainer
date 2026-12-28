package com.pianotrainer.app.data

import android.app.Application
import android.content.Context
import com.pianotrainer.model.Accent
import com.pianotrainer.model.EditedNote
import com.pianotrainer.model.Hand
import com.pianotrainer.model.Roll
import com.pianotrainer.model.ScoreCorrections
import com.pianotrainer.model.TimeSignature
import com.pianotrainer.transcribe.AccentChoice
import com.pianotrainer.transcribe.AddedNote
import com.pianotrainer.transcribe.Clef
import com.pianotrainer.transcribe.NoteEdit
import com.pianotrainer.transcribe.RecordedNote
import com.pianotrainer.transcribe.RollChoice
import com.pianotrainer.transcribe.Take
import com.pianotrainer.transcribe.TranscribeOptions
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Choices and corrections have to survive being saved, also in files from older versions. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RecordingJsonTest {
    @get:Rule val dir = TemporaryFolder()
    private val take = Take(listOf(RecordedNote(0, 60, 80, 0.0, 500.0), RecordedNote(1, 64, 90, 500.0, 1000.0)))

    @Test fun `every choice comes back as it was`() {
        val options = TranscribeOptions(
            timeSignature = TimeSignature(12, 8), markedBpm = 133.5, lowerClef = Clef.TREBLE, ottava = true, findAccents = false, findRolls = false,
            hands = mapOf(1 to Hand.LEFT), removed = setOf(0),
            edits = mapOf(0 to NoteEdit(pitch = 61, shift = -6), 1 to NoteEdit(ticks = 36, accent = AccentChoice.STRONG, roll = RollChoice.DOWN)),
            added = listOf(AddedNote(AddedNote.FIRST_ID, 1, 12, 24, 67, Hand.RIGHT, 72)),
        )
        RecordingJson.write(dir.root, take, options)
        assertEquals(take to options, RecordingJson.read(dir.root))
    }

    @Test fun `a recording from version 0_6 opens with the usual settings`() {
        RecordingJson.write(dir.root, take, TranscribeOptions())
        val file = dir.root.listFiles()!!.single()
        val o = JSONObject(file.readText())
        val inner = o.optJSONObject("options") ?: o
        listOf("markedBpm", "lowerClef", "ottava", "findAccents", "findRolls", "edits", "added").forEach(inner::remove)
        file.writeText(o.toString())
        assertEquals(take to TranscribeOptions(), RecordingJson.read(dir.root))
    }

    @Test fun `accents and rolls in a corrected score are saved`() {
        val c = ScoreCorrections(mapOf(2 to listOf(
            EditedNote(60, 0.0, 1.0, Hand.RIGHT, 96, accent = Accent.STRONG, roll = Roll(down = true, acrossHands = true)),
            EditedNote(64, 0.0, 1.0, Hand.RIGHT, 80, roll = Roll()),
        )), null, emptySet())
        CorrectionsJson.write(dir.root, c)
        assertEquals(c, CorrectionsJson.read(dir.root))
    }

    @Test fun `the old piano switch carries over`() {
        val app = RuntimeEnvironment.getApplication()
        assertEquals(SongSound.PIANO, SettingsStore(app).settings.value.songSound)
        SettingsStore(app).update { it.copy(songSound = SongSound.BOTH) }
        assertEquals(SongSound.BOTH, SettingsStore(app).settings.value.songSound)
        val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
        prefs.edit().remove("songSound").putBoolean("songOnPiano", false).commit()
        assertEquals(SongSound.PHONE, SettingsStore(app).settings.value.songSound)
    }
}
