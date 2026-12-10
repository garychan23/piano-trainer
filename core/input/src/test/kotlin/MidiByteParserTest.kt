import com.pianotrainer.input.MidiByteParser
import com.pianotrainer.input.NoteEvent
import org.junit.Assert.assertEquals
import org.junit.Test

class MidiByteParserTest {
    private fun parse(vararg chunks: IntArray): List<NoteEvent> {
        val out = mutableListOf<NoteEvent>()
        val p = MidiByteParser { out += it }
        chunks.forEachIndexed { i, c -> val b = ByteArray(c.size) { c[it].toByte() }; p.feed(b, 0, b.size, i * 1000L) }
        return out
    }

    @Test fun runningStatusRealtimeAndSustain() {
        val events = parse(
            intArrayOf(0xFE, 0x90, 60, 100, 64, 90),        // active sensing, then two note-ons via running status
            intArrayOf(0x90, 60, 0xF8, 0),                   // clock byte in the middle of a message, vel 0 = off
            intArrayOf(0xB0, 64, 127, 0x80, 64, 40, 0xB0, 64, 0),
            intArrayOf(0xF0, 0x41, 0x10, 0x42, 0xF7, 0x91, 48, 70),
        )
        assertEquals(
            listOf(
                NoteEvent.On(60, 100, 0), NoteEvent.On(64, 90, 0),
                NoteEvent.Off(60, 1000),
                NoteEvent.Sustain(true, 2000), NoteEvent.Off(64, 2000), NoteEvent.Sustain(false, 2000),
                NoteEvent.On(48, 70, 3000),
            ),
            events,
        )
    }

    @Test fun messageSplitAcrossPackets() {
        assertEquals(listOf(NoteEvent.On(72, 80, 1000)), parse(intArrayOf(0x90, 72), intArrayOf(80)))
    }
}
