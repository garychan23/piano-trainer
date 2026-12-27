package com.pianotrainer.app.ui.song

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pianotrainer.app.PianoApplication
import com.pianotrainer.game.KeyboardLayout
import com.pianotrainer.game.SongSummary
import com.pianotrainer.game.Timeline
import com.pianotrainer.input.InputState
import com.pianotrainer.model.Hand
import com.pianotrainer.playback.Player
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

sealed interface SongUiState {
    data object Loading : SongUiState
    data class Error(val message: String) : SongUiState
    data class Ready(val title: String, val timeline: Timeline, val keyboard: KeyboardLayout, val player: Player) : SongUiState
}

enum class Mode { LISTEN, PLAY }

class SongViewModel(app: Application) : AndroidViewModel(app) {
    private val pianoApp = app as PianoApplication
    private val repo = pianoApp.repository
    val midiState: StateFlow<InputState> = pianoApp.midi.state

    private val _ui = MutableStateFlow<SongUiState>(SongUiState.Loading)
    val ui: StateFlow<SongUiState> = _ui.asStateFlow()

    private val _mode = MutableStateFlow(Mode.LISTEN)
    val mode: StateFlow<Mode> = _mode.asStateFlow()

    /** Hands the player plays in game mode; the app plays the others. */
    private val _playHands = MutableStateFlow(setOf(Hand.RIGHT, Hand.LEFT))
    val playHands: StateFlow<Set<Hand>> = _playHands.asStateFlow()

    private val _session = MutableStateFlow<GameSession?>(null)
    val session: StateFlow<GameSession?> = _session.asStateFlow()

    private val _summary = MutableStateFlow<SongSummary?>(null)
    val summary: StateFlow<SongSummary?> = _summary.asStateFlow()
    /** The finished run used wait mode (timing isn't meaningful then). */
    var summaryWasWaitMode = false
        private set

    val settings = pianoApp.settings.settings
    val canSendToPiano = pianoApp.midi.canSendToPiano

    fun updateSettings(block: (com.pianotrainer.app.data.AppSettings) -> com.pianotrainer.app.data.AppSettings) {
        val before = settings.value
        pianoApp.settings.update(block)
        // Wait mode is part of a run, so changing it starts the run again.
        if (before.waitMode != settings.value.waitMode || before.guideMyPart != settings.value.guideMyPart) applyHandMutes()
        if (_session.value != null && before.waitMode != settings.value.waitMode) startGame()
    }

    private var songId: Long = -1
    private var player: Player? = null
    private var furthestMs = 0.0
    /** True while a game run started from the top without looping, so it can set a best score. */
    private var fullRun = false

    init {
        viewModelScope.launch(Dispatchers.Main.immediate) {
            pianoApp.midi.events.collect { ev -> _session.value?.onInput(ev) }
        }
    }

    fun load(id: Long) {
        if (id == songId) return
        songId = id
        viewModelScope.launch {
            try {
                val entity = repo.get(id) ?: throw IllegalStateException("Song not found")
                val song = repo.load(entity)
                val timeline = Timeline(song)
                val keyboard = KeyboardLayout.forRange(song.lowestPitch, song.highestPitch)
                val p = pianoApp.player.await()
                    ?: throw IllegalStateException("Couldn't start the audio engine")
                p.load(timeline)
                player = p
                _ui.value = SongUiState.Ready(entity.title, timeline, keyboard, p)
            } catch (e: Exception) {
                _ui.value = SongUiState.Error(e.message ?: e.javaClass.simpleName)
            }
        }
        pianoApp.midi.autoConnect()
    }

    /** Make sure the shared player still holds this song (another screen may have used it). */
    fun ensureLoaded() {
        val r = _ui.value as? SongUiState.Ready ?: return
        if (r.player.timeline !== r.timeline) {
            r.player.load(r.timeline)
            _session.value = null
            applyHandMutes()
        }
    }

    fun setMode(m: Mode) {
        val p = player ?: return
        p.pause()
        _mode.value = m
        _session.value?.end()
        _session.value = null
        applyHandMutes()
    }

    fun togglePlayHand(hand: Hand) {
        val cur = _playHands.value
        val next = if (hand in cur) cur - hand else cur + hand
        if (next.isEmpty()) return
        _playHands.value = next
        applyHandMutes()
        if (_session.value != null) startGame() // hands changed: start the run again
    }

    private fun applyHandMutes() {
        val p = player ?: return
        val playing = if (_mode.value == Mode.PLAY) _playHands.value else emptySet()
        // In wait mode a guide note would only sound after you'd already played it.
        val guide = settings.value.guideMyPart && !settings.value.waitMode
        p.guideHands = if (guide) playing else emptySet()
        p.setMuted(Hand.RIGHT, Hand.RIGHT in playing && !guide)
        p.setMuted(Hand.LEFT, Hand.LEFT in playing && !guide)
    }

    /** Start (or restart) a scored run with a lead-in so the first notes fall from the top. */
    fun startGame() {
        val r = _ui.value as? SongUiState.Ready ?: return
        val p = r.player
        p.pause()
        val start = p.state.value.loop?.let { r.timeline.measureStartMs[it.first] } ?: 0.0
        fullRun = p.state.value.loop == null
        val leadIn = LEAD_IN_MS * p.state.value.speed
        val s = pianoApp.settings.settings.value
        _summary.value = null
        _session.value?.end()
        _session.value = GameSession(r.timeline, p, s.scoring, _playHands.value, waitMode = s.waitMode)
        if (s.waitMode) fullRun = false
        applyHandMutes()
        p.playFrom(start, countInBars = if (s.countIn) 1 else 0, leadInMs = leadIn)
    }

    /** Called by the screen when playback stops at the end of the song. */
    fun onSongFinished() {
        val s = _session.value ?: return
        s.engine.advance(Double.MAX_VALUE)
        val summary = s.engine.summary()
        summaryWasWaitMode = s.waitMode
        s.end()
        _summary.value = summary
        if (fullRun && summary.stats.judged > 0) {
            val score = summary.stats.accuracy.roundToInt()
            viewModelScope.launch { repo.updateBestScore(songId, score) }
        }
        _session.value = null
    }

    fun dismissSummary() { _summary.value = null }

    fun notePosition(ms: Double) {
        if (ms > furthestMs) furthestMs = ms
    }

    fun onLoopChanged() { fullRun = false }

    override fun onCleared() {
        _session.value?.end()
        player?.pause()
        player?.guideHands = emptySet()
        player?.setMuted(Hand.RIGHT, false)
        player?.setMuted(Hand.LEFT, false)
        val ready = _ui.value as? SongUiState.Ready
        if (ready != null && songId >= 0) {
            val progress = (furthestMs / ready.timeline.lengthMs).toFloat()
            pianoApp.appScope.launch { repo.markPlayed(songId, progress) }
        }
    }

    companion object {
        const val LEAD_IN_MS = 2500.0
    }
}
