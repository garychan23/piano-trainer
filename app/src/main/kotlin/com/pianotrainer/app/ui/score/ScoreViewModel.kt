package com.pianotrainer.app.ui.score

import android.app.Application
import android.content.ClipData
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pianotrainer.app.PianoApplication
import com.pianotrainer.app.data.RecordingData
import com.pianotrainer.game.Timeline
import com.pianotrainer.model.Song
import com.pianotrainer.playback.Player
import com.pianotrainer.transcribe.MusicXmlWriter
import com.pianotrainer.transcribe.Score
import com.pianotrainer.transcribe.TranscribeOptions
import com.pianotrainer.transcribe.Transcriber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
        val removed = _options.value.removed
        val song = when (which) {
            Playing.WRITTEN -> written
            Playing.ORIGINAL -> d.take.copy(notes = d.take.notes.filter { it.id !in removed }).asPlayed(title)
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
