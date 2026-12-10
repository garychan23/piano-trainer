package com.pianotrainer.app.ui.song

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pianotrainer.app.PianoApplication
import com.pianotrainer.game.KeyboardLayout
import com.pianotrainer.game.Timeline
import com.pianotrainer.playback.Player
import com.pianotrainer.playback.TransportState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface SongUiState {
    data object Loading : SongUiState
    data class Error(val message: String) : SongUiState
    data class Ready(val title: String, val timeline: Timeline, val keyboard: KeyboardLayout, val player: Player) : SongUiState
}

class SongViewModel(app: Application) : AndroidViewModel(app) {
    private val pianoApp = app as PianoApplication
    private val repo = pianoApp.repository

    private val _ui = MutableStateFlow<SongUiState>(SongUiState.Loading)
    val ui: StateFlow<SongUiState> = _ui.asStateFlow()

    private var songId: Long = -1
    private var player: Player? = null
    private var furthestMs = 0.0

    val transport: StateFlow<TransportState>? get() = player?.state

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
    }

    fun notePosition(ms: Double) {
        if (ms > furthestMs) furthestMs = ms
    }

    override fun onCleared() {
        player?.pause()
        val ready = _ui.value as? SongUiState.Ready
        if (ready != null && songId >= 0) {
            val progress = (furthestMs / ready.timeline.lengthMs).toFloat()
            pianoApp.appScope.launch { repo.markPlayed(songId, progress) }
        }
    }
}
