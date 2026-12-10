package com.pianotrainer.app.audio

import com.pianotrainer.game.Timeline
import com.pianotrainer.game.TimelineEvent
import com.pianotrainer.midi.MidiConnectionManager
import com.pianotrainer.model.Hand
import com.pianotrainer.playback.Player
import java.util.concurrent.locks.LockSupport

/**
 * Plays the song through the FP-90X instead of the phone: a small real-time thread follows
 * the song clock and sends each note over MIDI [linkLatencyMs] before it should sound.
 * The phone's synth keeps rendering the metronome but skips the song notes.
 */
class PianoOutput(private val player: Player, private val midi: MidiConnectionManager) {

    /** Typical Bluetooth LE MIDI delay (connection interval + piano processing). */
    var linkLatencyMs: Double = 20.0

    @Volatile private var thread: Thread? = null
    @Volatile private var events: List<TimelineEvent> = emptyList()
    @Volatile private var timeline: Timeline? = null

    val isActive: Boolean get() = thread != null

    fun start() {
        if (thread != null) return
        player.setSongMuted(true)
        player.latencyOverrideMs = linkLatencyMs
        thread = Thread(::run, "PianoMidiOut").apply {
            priority = Thread.MAX_PRIORITY
            isDaemon = true
            start()
        }
    }

    fun stop() {
        val t = thread ?: return
        thread = null
        t.interrupt()
        runCatching { t.join(200) }
        player.setSongMuted(false)
        player.latencyOverrideMs = null
        midi.silencePiano()
    }

    private fun run() {
        val msg = ByteArray(3)
        var cursor = 0
        var lastHeard = Double.NaN
        var wasPlaying = false
        val sounding = HashSet<Int>()
        fun allOff() {
            for (p in sounding) { msg[0] = 0x80.toByte(); msg[1] = p.toByte(); msg[2] = 0; midi.sendToPiano(msg) }
            sounding.clear()
        }
        while (thread === Thread.currentThread()) {
            val tl = player.timeline
            if (tl !== timeline) {
                timeline = tl
                events = tl?.events(includeClicks = false) ?: emptyList()
                cursor = 0
                lastHeard = Double.NaN
                allOff()
            }
            val playing = player.isPlayingNow()
            if (!playing) {
                if (wasPlaying) { allOff(); midi.silencePiano() }
                wasPlaying = false
                LockSupport.parkNanos(5_000_000)
                continue
            }
            wasPlaying = true
            // The song time that will be audible when a message sent now reaches the piano.
            val heard = player.heardSongMsAt(System.nanoTime() + (linkLatencyMs * 1e6).toLong())
            if (lastHeard.isNaN() || heard < lastHeard - 30.0 || heard > lastHeard + 1000.0) {
                // Started, seeked or looped: jump the cursor and release anything still held.
                allOff()
                cursor = lowerBound(events, heard)
            }
            lastHeard = heard
            val st = player.state.value
            while (cursor < events.size && events[cursor].timeMs < heard) {
                val e = events[cursor++]
                val muted = (e.hand == Hand.RIGHT && st.mutedRight) || (e.hand == Hand.LEFT && st.mutedLeft)
                when (e.type) {
                    TimelineEvent.Type.NOTE_ON -> if (!muted && player.isSongEventAudible(e.timeMs)) {
                        msg[0] = 0x90.toByte(); msg[1] = e.pitch.toByte(); msg[2] = e.velocity.coerceIn(1, 127).toByte()
                        if (midi.sendToPiano(msg)) sounding += e.pitch
                    }
                    TimelineEvent.Type.NOTE_OFF -> if (e.pitch in sounding) {
                        msg[0] = 0x80.toByte(); msg[1] = e.pitch.toByte(); msg[2] = 0
                        midi.sendToPiano(msg)
                        sounding -= e.pitch
                    }
                    TimelineEvent.Type.CLICK -> {}
                }
            }
            LockSupport.parkNanos(1_000_000)
        }
        allOff()
    }

    private fun lowerBound(list: List<TimelineEvent>, ms: Double): Int {
        var lo = 0; var hi = list.size
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (list[mid].timeMs < ms) lo = mid + 1 else hi = mid }
        return lo
    }
}
