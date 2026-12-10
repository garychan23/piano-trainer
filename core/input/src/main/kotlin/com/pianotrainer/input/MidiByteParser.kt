package com.pianotrainer.input

/**
 * Turns a raw MIDI byte stream (as delivered by android.media.midi, USB or BLE) into
 * [NoteEvent]s. Handles running status, note-on with velocity 0 as note-off, the sustain
 * pedal (CC64), and skips system-exclusive and real-time bytes (clock, active sensing),
 * which the FP-90X sends continuously.
 */
class MidiByteParser(private val emit: (NoteEvent) -> Unit) {
    private var status = 0
    private val data = IntArray(2)
    private var dataCount = 0
    private var inSysex = false

    fun feed(bytes: ByteArray, offset: Int, count: Int, timeNanos: Long) {
        for (i in offset until offset + count) feedByte(bytes[i].toInt() and 0xFF, timeNanos)
    }

    private fun feedByte(b: Int, t: Long) {
        when {
            b >= 0xF8 -> return                      // real-time: clock, start/stop, active sensing
            b == 0xF0 -> { inSysex = true; return }
            b == 0xF7 -> { inSysex = false; return }
            inSysex && b < 0x80 -> return
            b >= 0x80 -> {
                inSysex = false
                // System common messages cancel running status; we don't need their data.
                status = if (b in 0xF1..0xF6) 0 else b
                dataCount = 0
                return
            }
        }
        if (status == 0) return
        data[dataCount++] = b
        val type = status and 0xF0
        val needed = if (type == 0xC0 || type == 0xD0) 1 else 2
        if (dataCount < needed) return
        dataCount = 0 // keep status for running status
        when (type) {
            0x90 -> emit(if (data[1] > 0) NoteEvent.On(data[0], data[1], t) else NoteEvent.Off(data[0], t))
            0x80 -> emit(NoteEvent.Off(data[0], t))
            0xB0 -> if (data[0] == 64) emit(NoteEvent.Sustain(data[1] >= 64, t))
        }
    }
}
