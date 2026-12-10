package com.pianotrainer.input

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** A key press or release from the player, from MIDI or from pitch detection. */
sealed interface NoteEvent {
    /** Monotonic time in nanoseconds (System.nanoTime base), already latency-corrected by the source. */
    val timeNanos: Long

    data class On(val pitch: Int, val velocity: Int, override val timeNanos: Long) : NoteEvent
    data class Off(val pitch: Int, override val timeNanos: Long) : NoteEvent
    data class Sustain(val down: Boolean, override val timeNanos: Long) : NoteEvent
}

enum class InputKind { MIDI_BLUETOOTH, MIDI_USB, MICROPHONE }

sealed interface InputState {
    data object Disconnected : InputState
    data class Connecting(val name: String) : InputState
    data class Connected(val name: String) : InputState
    data class Failed(val reason: String) : InputState
}

/**
 * Single input abstraction for the game engine (spec: MIDI and mic behind one interface).
 * Implementations arrive in milestone 2 (Bluetooth/USB MIDI) and milestone 5 (microphone).
 */
interface NoteInput {
    val kind: InputKind
    val state: StateFlow<InputState>
    val events: Flow<NoteEvent>
    /** Hint for score-informed detectors (mic): which pitches are expected right now. */
    fun setExpectedPitches(pitches: Set<Int>) {}
    suspend fun start()
    suspend fun stop()
}
