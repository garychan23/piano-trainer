package com.pianotrainer.midi

import com.pianotrainer.input.InputKind
import com.pianotrainer.input.InputState
import com.pianotrainer.input.NoteEvent
import com.pianotrainer.input.NoteInput
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** [NoteInput] backed by the Bluetooth or USB MIDI connection. */
class MidiNoteInput(private val manager: MidiConnectionManager) : NoteInput {
    override val kind: InputKind get() = manager.kind.value ?: InputKind.MIDI_BLUETOOTH
    override val state: StateFlow<InputState> get() = manager.state
    override val events: Flow<NoteEvent> get() = manager.events
    override suspend fun start() = manager.autoConnect()
    override suspend fun stop() { /* the connection is app-wide; it stays open between songs */ }
}
