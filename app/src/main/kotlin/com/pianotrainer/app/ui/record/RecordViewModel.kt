package com.pianotrainer.app.ui.record

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pianotrainer.app.PianoApplication
import com.pianotrainer.game.Timeline
import com.pianotrainer.input.InputState
import com.pianotrainer.input.NoteEvent
import com.pianotrainer.model.KeySignature
import com.pianotrainer.model.Measure
import com.pianotrainer.model.Song
import com.pianotrainer.model.TempoChange
import com.pianotrainer.model.TimeSignature
import com.pianotrainer.playback.Player
import com.pianotrainer.transcribe.ClickTrack
import com.pianotrainer.transcribe.Take
import com.pianotrainer.transcribe.TakeRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

data class RecordSettings(val metronome: Boolean, val bpm: Int, val timeSignature: TimeSignature)

sealed interface RecordState {
    data object Ready : RecordState
    data object Recording : RecordState
    /** Writing out the sheet music. */
    data object Saving : RecordState
    data class Saved(val id: Long) : RecordState
}

/** A key press on the scrolling display; [endNanos] is null while the key is down. */
class LiveNote(val pitch: Int, val startNanos: Long, var endNanos: Long? = null)

/** Records from the piano (or the on-screen keys). Everything here runs on the main thread. */
class RecordViewModel(app: Application) : AndroidViewModel(app) {
    private val pianoApp = app as PianoApplication
    private val prefs = app.getSharedPreferences("record", Context.MODE_PRIVATE)
    val midiState: StateFlow<InputState> = pianoApp.midi.state

    private val _settings = MutableStateFlow(
        RecordSettings(
            metronome = prefs.getBoolean("metronome", false),
            bpm = prefs.getInt("bpm", 90),
            timeSignature = TimeSignature(prefs.getInt("beats", 4), prefs.getInt("beatType", 4)),
        ),
    )
    val settings: StateFlow<RecordSettings> = _settings.asStateFlow()

    private val _state = MutableStateFlow<RecordState>(RecordState.Ready)
    val state: StateFlow<RecordState> = _state.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _noteCount = MutableStateFlow(0)
    val noteCount: StateFlow<Int> = _noteCount.asStateFlow()

    /** Lowest and highest key seen, so the on-screen keyboard can widen. */
    private val _range = MutableStateFlow(DEFAULT_RANGE)
    val range: StateFlow<IntRange> = _range.asStateFlow()

    /** Recent key presses for the display; read by the draw loop. */
    val live = ArrayDeque<LiveNote>()
    val pressed: Set<Int> get() = live.filter { it.endNanos == null }.mapTo(HashSet()) { it.pitch }

    private var player: Player? = null
    private var recorder: TakeRecorder? = null
    private var withClick = false
    private var startNanos = 0L
    private var restorePlayer: (() -> Unit)? = null

    init {
        viewModelScope.launch(Dispatchers.Main.immediate) { pianoApp.midi.events.collect(::onEvent) }
        viewModelScope.launch { player = pianoApp.player.await() }
        pianoApp.midi.autoConnect()
    }

    fun updateSettings(block: (RecordSettings) -> RecordSettings) {
        if (_state.value != RecordState.Ready) return
        _settings.update(block)
        val s = _settings.value
        prefs.edit().putBoolean("metronome", s.metronome).putInt("bpm", s.bpm)
            .putInt("beats", s.timeSignature.numerator).putInt("beatType", s.timeSignature.denominator).apply()
    }

    fun messageShown() { _message.value = null }

    private fun onEvent(ev: NoteEvent) {
        when (ev) {
            is NoteEvent.On -> {
                live.lastOrNull { it.pitch == ev.pitch && it.endNanos == null }?.endNanos = ev.timeNanos
                live.addLast(LiveNote(ev.pitch, ev.timeNanos))
                while (live.size > 400) live.removeFirst()
                if (ev.pitch !in _range.value) _range.update { minOf(it.first, ev.pitch)..maxOf(it.last, ev.pitch) }
            }
            is NoteEvent.Off -> live.lastOrNull { it.pitch == ev.pitch && it.endNanos == null }?.endNanos = ev.timeNanos
            is NoteEvent.Sustain -> {}
        }
        recorder?.let { r ->
            r.onEvent(ev, takeTimeMs(ev.timeNanos))
            _noteCount.value = r.noteCount
        }
    }

    /** On-screen keys: sound the note on the phone and treat it like a piano key. */
    fun screenKey(pitch: Int, down: Boolean) {
        val now = System.nanoTime()
        if (down) { player?.previewNoteOn(pitch); onEvent(NoteEvent.On(pitch, 80, now)) }
        else { player?.previewNoteOff(pitch); onEvent(NoteEvent.Off(pitch, now)) }
    }

    /** With the metronome, time runs on the audio clock (0 = beat 1 as heard); without, from pressing Record. */
    private fun takeTimeMs(nanos: Long): Double =
        if (withClick) player!!.heardSongMsAt(nanos) else (nanos - startNanos) / 1e6

    fun elapsedMs(): Double = if (_state.value == RecordState.Recording) takeTimeMs(System.nanoTime()) else 0.0

    /** During the count-in, which beat we're on (1, 2, ...); null once recording has reached bar 1. */
    fun countInBeat(): Int? {
        val c = player?.countIn ?: return null
        if (!withClick || _state.value != RecordState.Recording) return null
        val left = c.startMs - takeTimeMs(System.nanoTime())
        return if (left <= 0) null else c.beats - kotlin.math.ceil(left / c.beatMs).toInt().coerceIn(1, c.beats) + 1
    }

    fun start() {
        if (_state.value != RecordState.Ready) return
        val s = _settings.value
        live.clear()
        _noteCount.value = 0
        withClick = false
        if (s.metronome) {
            val p = player ?: run { _message.value = "The metronome isn't ready yet. Try again in a moment."; return }
            startClick(p, s)
            withClick = true
        } else {
            player?.pause()
        }
        startNanos = System.nanoTime()
        recorder = TakeRecorder(if (withClick) ClickTrack(s.bpm.toQuarterBpm(s.timeSignature), s.timeSignature) else null)
        _state.value = RecordState.Recording
    }

    private fun startClick(p: Player, s: RecordSettings) {
        val before = p.state.value
        val ts = s.timeSignature
        val bpm = s.bpm.toQuarterBpm(ts)
        val bars = (MAX_MINUTES * bpm / ts.beatsPerMeasure).toInt() + 1
        val measures = List(bars) { Measure(it, it, "${it + 1}", it * ts.beatsPerMeasure, ts.beatsPerMeasure, ts, KeySignature(0)) }
        p.load(Timeline(Song("Metronome", null, emptyList(), measures, listOf(TempoChange(0.0, bpm)))))
        p.setSpeed(1f)
        p.setMetronome(true)
        restorePlayer = {
            p.pause()
            p.setSpeed(before.speed)
            p.setMetronome(before.metronome)
        }
        p.playFrom(0.0, countInBars = 1, leadInMs = 0.0)
    }

    /** The tempo is counted in beats, and a beat of 6/8 is a dotted quarter. */
    private fun Int.toQuarterBpm(ts: TimeSignature) = if (ts.denominator == 8) this * 1.5 else toDouble()

    private fun finishTake(): Take? {
        val r = recorder ?: return null
        val take = r.finish(takeTimeMs(System.nanoTime()))
        recorder = null
        restorePlayer?.invoke()
        restorePlayer = null
        return take.takeIf { it.notes.isNotEmpty() }
    }

    fun stop() {
        if (_state.value != RecordState.Recording) return
        val take = finishTake()
        if (take == null) {
            _message.value = "Nothing was played, so there's nothing to save."
            _state.value = RecordState.Ready
            return
        }
        _state.value = RecordState.Saving
        viewModelScope.launch {
            // Saving continues even if this screen is closed meanwhile.
            val job = pianoApp.appScope.launch(Dispatchers.IO) {
                val result = runCatching { pianoApp.repository.saveRecording(take, defaultTitle()) }
                launch(Dispatchers.Main) {
                    result.onSuccess { _state.value = RecordState.Saved(it) }.onFailure {
                        _message.value = "Couldn't save the recording: ${it.message}"
                        _state.value = RecordState.Ready
                    }
                }
            }
            job.join()
        }
    }

    /** Start over without keeping this take. */
    fun discard() {
        if (_state.value != RecordState.Recording) return
        finishTake()
        live.clear()
        _noteCount.value = 0
        _state.value = RecordState.Ready
    }

    private fun defaultTitle() =
        "Recording " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date())

    override fun onCleared() {
        // Leaving in the middle of a take keeps it.
        val take = finishTake() ?: return
        pianoApp.appScope.launch(Dispatchers.IO) { runCatching { pianoApp.repository.saveRecording(take, defaultTitle()) } }
    }

    companion object {
        private const val MAX_MINUTES = 60
        private val DEFAULT_RANGE = 48..84
    }
}
