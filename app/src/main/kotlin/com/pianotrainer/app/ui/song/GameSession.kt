package com.pianotrainer.app.ui.song

import com.pianotrainer.game.ScoreStats
import com.pianotrainer.game.ScoringConfig
import com.pianotrainer.game.ScoringEngine
import com.pianotrainer.game.Timeline
import com.pianotrainer.input.NoteEvent
import com.pianotrainer.model.Hand
import com.pianotrainer.playback.Player
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * One run of game mode: feeds played notes into the scoring engine and keeps the HUD
 * numbers. Everything runs on the main thread (input events are collected there and
 * [onFrame] is called from the frame loop), so the engine needs no locking.
 */
class GameSession(
    val timeline: Timeline,
    private val player: Player,
    config: ScoringConfig,
    val hands: Set<Hand>,
) {
    val engine = ScoringEngine(timeline, config, hands)

    /** Keys currently held on the piano (drawn on the on-screen keyboard). */
    val pressedKeys = HashSet<Int>()

    private val _stats = MutableStateFlow(engine.stats())
    val stats: StateFlow<ScoreStats> = _stats.asStateFlow()

    private var lastNowMs = Double.NaN

    fun onInput(ev: NoteEvent) {
        when (ev) {
            is NoteEvent.On -> {
                pressedKeys += ev.pitch
                if (player.isPlayingNow()) {
                    val songMs = player.heardSongMsAt(ev.timeNanos)
                    engine.onNoteOn(ev.pitch, ev.velocity, songMs)
                    publish()
                }
            }
            is NoteEvent.Off -> pressedKeys -= ev.pitch
            is NoteEvent.Sustain -> {}
        }
    }

    /** Called every frame: expire missed notes, and start over if the song jumped back (loop or seek). */
    fun onFrame() {
        val now = player.heardNowMs()
        if (!lastNowMs.isNaN() && now < lastNowMs - 250.0) engine.resetFrom(now)
        lastNowMs = now
        if (engine.advance(now) > 0) publish()
    }

    fun restart(fromMs: Double) {
        engine.resetFrom(fromMs)
        lastNowMs = Double.NaN
        publish()
    }

    private fun publish() { _stats.value = engine.stats() }
}
