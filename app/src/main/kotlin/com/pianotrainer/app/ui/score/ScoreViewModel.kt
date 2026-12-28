package com.pianotrainer.app.ui.score

import android.app.Application
import android.content.ClipData
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pianotrainer.app.PianoApplication
import com.pianotrainer.app.data.RecordingData
import com.pianotrainer.app.data.SongSound
import com.pianotrainer.game.Timeline
import com.pianotrainer.model.Accent
import com.pianotrainer.model.Pitch
import com.pianotrainer.model.Song
import com.pianotrainer.playback.Player
import com.pianotrainer.transcribe.AccentChoice
import com.pianotrainer.transcribe.KeyFinder
import com.pianotrainer.transcribe.MusicXmlWriter
import com.pianotrainer.transcribe.NoteEdit
import com.pianotrainer.transcribe.RollChoice
import com.pianotrainer.transcribe.Score
import com.pianotrainer.transcribe.StaffPlace
import com.pianotrainer.transcribe.TPQ
import com.pianotrainer.transcribe.TranscribeOptions
import com.pianotrainer.transcribe.Transcriber
import com.pianotrainer.transcribe.add
import com.pianotrainer.transcribe.beatTicks
import com.pianotrainer.transcribe.corrected
import com.pianotrainer.transcribe.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

enum class Playing { NONE, WRITTEN, ORIGINAL }

enum class ExportFormat(val label: String, val extension: String, val mime: String) {
    PDF("PDF (to read or print)", "pdf", "application/pdf"),
    MUSICXML("MusicXML (for MuseScore and others)", "musicxml", "application/vnd.recordare.musicxml+xml"),
}

/** One recording as sheet music: re-writes it when choices change, plays it, and exports it. */
class ScoreViewModel(app: Application) : AndroidViewModel(app) {
    private val pianoApp = app as PianoApplication
    private val repo = pianoApp.repository

    private val _score = MutableStateFlow<Score?>(null)
    val score: StateFlow<Score?> = _score.asStateFlow()
    private val _options = MutableStateFlow(TranscribeOptions())
    val options: StateFlow<TranscribeOptions> = _options.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    /** Why the recording couldn't be opened. */
    val error: StateFlow<String?> = _error.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    private val _playing = MutableStateFlow(Playing.NONE)
    val playing: StateFlow<Playing> = _playing.asStateFlow()
    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()

    /** True when this was played to the metronome, so its tempo is known rather than guessed. */
    var hasClick = false
        private set

    private var data: RecordingData? = null
    private var loadedId = -1L
    @Volatile private var title = ""
    /** The song as last saved; null while a change is being written. */
    @Volatile private var written: Song? = null
    private var timeline: Timeline? = null
    private var player: Player? = null
    private var playerSpeed = 1f
    private val history = ArrayDeque<TranscribeOptions>()
    private var writeJob: Job? = null
    private val saving = Mutex()

    fun load(id: Long) {
        if (id == loadedId) return
        loadedId = id
        viewModelScope.launch { player = pianoApp.player.await() }
        viewModelScope.launch {
            try {
                val d = repo.loadRecording(id)
                title = d.entity.title
                hasClick = d.take.click != null
                _options.value = d.options
                _score.value = withContext(Dispatchers.Default) { Transcriber.transcribe(d.take, title, d.options) }
                written = repo.load(d.entity)
                data = d
            } catch (e: Exception) {
                _error.value = e.message ?: "Couldn't open this recording"
            }
        }
    }

    fun change(block: (TranscribeOptions) -> TranscribeOptions) {
        if (data == null) return
        val next = block(_options.value)
        if (next == _options.value) return
        history.addLast(_options.value)
        if (history.size > 50) history.removeFirst()
        _canUndo.value = true
        apply(next)
    }

    // ------------------------------------------------------------------ single notes

    /** Changes a note, and lets it be heard when its pitch changes. */
    fun editNote(id: Int, change: (NoteEdit) -> NoteEdit) {
        val before = _options.value.edits[id]?.pitch
        change { it.edit(id, change) }
        _options.value.edits[id]?.pitch?.takeIf { it != before }?.let(::preview)
    }

    /** Moves a note by a whole beat or one step of the grid; [direction] is -1 or 1. */
    fun moveNote(id: Int, direction: Int, wholeBeat: Boolean = false) {
        val s = _score.value ?: return
        val place = s.places[id] ?: return
        val step = direction * if (wholeBeat) s.timeSignature.beatTicks else if (s.eventOf(id)?.value?.triplet == true) TPQ / 3 else TPQ / 4
        if (place.tick + step >= 0) editNote(id) { it.copy(shift = it.shift + step) }
    }

    /** The notes one hand strikes together with [id], or both hands when a roll runs through them. */
    private fun chordOf(id: Int): List<Int> {
        val s = _score.value ?: return emptyList()
        val at = s.places[id] ?: return emptyList()
        val across = s.eventOf(id)?.roll?.acrossHands == true
        return s.places.filter { (_, p) -> p.tick == at.tick && p.ticks > 0 && (across || p.hand == at.hand) }.keys.toList()
    }

    /** No accent, then >, then ^, and round again. */
    fun nextAccent(id: Int) {
        val next = when (_score.value?.eventOf(id)?.accent) { null -> AccentChoice.NORMAL; Accent.NORMAL -> AccentChoice.STRONG; Accent.STRONG -> AccentChoice.NONE }
        change { it.edit(chordOf(id)) { e -> e.copy(accent = next) } }
    }

    /** Struck together, then rolled up, then rolled down, and round again. */
    fun nextRoll(id: Int) {
        val next = when (_score.value?.eventOf(id)?.roll?.down) { null -> RollChoice.UP; false -> RollChoice.DOWN; true -> RollChoice.NONE }
        change { it.edit(chordOf(id)) { e -> e.copy(roll = next) } }
    }

    fun canRoll(id: Int) = chordOf(id).size > 1

    /** Puts a new note on the staff and returns its id. */
    fun addNote(place: StaffPlace, ticks: Int): Int? {
        val d = data ?: return null
        val s = _score.value ?: return null
        val step = place.diatonic.mod(7)
        val pitch = Pitch.fromStep("CDEFGAB"[step], KeyFinder.signatureAlter(step, s.fifths), place.diatonic.floorDiv(7))
        if (pitch !in Pitch.A0..Pitch.C8) return null
        val tick = (s.measures.getOrNull(place.measure) ?: return null).start + place.tick
        val (next, id) = _options.value.add(d.take, s, tick, ticks, pitch, place.hand) ?: return null
        change { next }
        preview(pitch)
        return id
    }

    fun preview(pitch: Int) {
        val p = player ?: return
        viewModelScope.launch {
            p.previewNoteOn(pitch)
            delay(450)
            p.previewNoteOff(pitch)
        }
    }

    // ------------------------------------------------------------------ sound

    val settings = pianoApp.settings.settings
    val canSendToPiano = pianoApp.midi.canSendToPiano
    fun playOn(sound: SongSound) = pianoApp.settings.update { it.copy(songSound = sound) }

    fun undo() {
        val before = history.removeLastOrNull() ?: return
        _canUndo.value = history.isNotEmpty()
        apply(before)
    }

    fun rename(name: String) {
        if (data == null || name.isBlank()) return
        title = name.trim()
        apply(_options.value)
    }

    private fun apply(o: TranscribeOptions) {
        val d = data ?: return
        stop()
        written = null
        _options.value = o
        val name = title
        writeJob?.cancel()
        // Runs outside this screen's lifetime, so going back straight after a change still saves it.
        writeJob = pianoApp.appScope.launch(Dispatchers.Default) {
            val s = Transcriber.transcribe(d.take, name, o)
            saving.withLock {
                if (_options.value != o || title != name) return@withLock // a newer change is on its way
                _score.value = s
                try {
                    written = repo.updateRecording(d, o, s)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    _message.value = "Couldn't save the change: ${e.message}"
                }
            }
        }
    }

    // ------------------------------------------------------------------ playback

    fun play(which: Playing) {
        if (_playing.value == which) { stop(); return }
        val p = player ?: return
        val d = data ?: return
        val song = when (which) {
            Playing.WRITTEN -> written
            Playing.ORIGINAL -> d.take.corrected(_options.value, _score.value?.playedBpm ?: return).asPlayed(title)
            Playing.NONE -> null
        } ?: return
        if (_playing.value == Playing.NONE) playerSpeed = p.state.value.speed
        p.pause()
        val t = Timeline(song)
        timeline = t
        p.guideHands = emptySet()
        p.load(t) // also clears muted hands and loops left by another screen
        p.setSpeed(1f)
        p.playFrom(0.0, countInBars = 0, leadInMs = 150.0)
        _playing.value = which
    }

    fun stop() {
        if (_playing.value == Playing.NONE) return
        _playing.value = Playing.NONE
        player?.let { it.pause(); it.setSpeed(playerSpeed) }
    }

    /** The bar being heard, or null. Also notices the end of the music. */
    fun currentBar(): Int? {
        val p = player ?: return null
        val t = timeline ?: return null
        if (_playing.value == Playing.NONE) return null
        if (!p.isPlayingNow() && p.positionMs() >= t.lengthMs) { stop(); return null }
        return if (_playing.value == Playing.WRITTEN) t.measureIndexAt(p.heardNowMs().coerceAtLeast(0.0)) else null
    }

    // ------------------------------------------------------------------ sharing

    fun export(format: ExportFormat, onReady: (Intent) -> Unit) {
        val s = _score.value ?: return
        val context = getApplication<Application>()
        viewModelScope.launch {
            try {
                val uri = withContext(Dispatchers.IO) {
                    val dir = File(context.cacheDir, "share").apply { mkdirs() }
                    val name = s.title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "-").trim().take(80).ifBlank { "Sheet music" }
                    val file = File(dir, "$name.${format.extension}")
                    file.outputStream().use { out ->
                        when (format) {
                            ExportFormat.PDF -> ScorePainter.writePdf(context, s, out)
                            ExportFormat.MUSICXML -> out.write(MusicXmlWriter.write(s).toByteArray())
                        }
                    }
                    FileProvider.getUriForFile(context, "${context.packageName}.share", file)
                }
                val send = Intent(Intent.ACTION_SEND).setType(format.mime).putExtra(Intent.EXTRA_STREAM, uri)
                    .putExtra(Intent.EXTRA_SUBJECT, s.title).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                send.clipData = ClipData.newRawUri(s.title, uri) // lets the share sheet read it too
                onReady(Intent.createChooser(send, null))
            } catch (e: Exception) {
                _message.value = "Couldn't make the file: ${e.message}"
            }
        }
    }

    fun messageShown() { _message.value = null }

    override fun onCleared() = stop()
}
