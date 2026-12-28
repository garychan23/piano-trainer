package com.pianotrainer.app.audio

import com.pianotrainer.game.PianoKeySharing
import com.pianotrainer.game.Timeline
import com.pianotrainer.game.TimelineEvent
import com.pianotrainer.midi.MidiConnectionManager
import com.pianotrainer.model.Hand
import com.pianotrainer.playback.Player
import java.util.concurrent.locks.LockSupport

/**
 * Plays the song through the FP-90X: a small real-time thread follows
 * the song clock and sends each note over MIDI [linkLatencyMs] before it should sound.
 * The phone's synth keeps rendering the metronome but skips the song notes, unless [phoneToo].
 */
class PianoOutput(private val player: Player, private val midi: MidiConnectionManager) {

    /** Typical Bluetooth LE MIDI delay (connection interval + piano processing). */
    var linkLatencyMs: Double = 20.0

    /** MIDI channel (1..16) the song is sent on. */
    @Volatile var channel: Int = 4

    /** The phone plays the song's notes as well. */
    var phoneToo: Boolean = false
        set(on) { field = on; if (isActive) shareWithPhone() }

    private fun shareWithPhone() {
        player.phonePlaysToo = phoneToo
        player.setSongMuted(!phoneToo)
    }

    @Volatile private var thread: Thread? = null
    @Volatile private var events: List<TimelineEvent> = emptyList()
    @Volatile private var timeline: Timeline? = null

    val isActive: Boolean get() = thread != null

    fun start() {
        if (thread != null) return
        shareWithPhone()
        player.pianoLinkMs = linkLatencyMs
        midi.silencePiano() // in case an earlier connection dropped in the middle of a note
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
        player.phonePlaysToo = false
        player.pianoLinkMs = null
    }

    private fun run() {
        var ch = channel
        val keys = PianoKeySharing(midi::isKeyHeld) { on, pitch, velocity -> midi.sendNote(ch, on, pitch, velocity) }
        var cursor = 0
        var lastHeard = Double.NaN
        var wasPlaying = false
        while (thread === Thread.currentThread()) {
            if (ch != channel) { keys.forceReleaseAll(); ch = channel }
            keys.poll()
            val tl = player.timeline
            if (tl !== timeline) {
                timeline = tl
                events = tl?.events(includeClicks = false) ?: emptyList()
                cursor = 0
                lastHeard = Double.NaN
                keys.releaseAll()
            }
            val playing = player.isPlayingNow()
            if (!playing) {
                if (wasPlaying) keys.releaseAll()
                wasPlaying = false
                lastHeard = Double.NaN // a seek while paused must not play the notes in between
                LockSupport.parkNanos(5_000_000)
                continue
            }
            wasPlaying = true
            // The song time that will be audible when a message sent now reaches the piano.
            val heard = player.heardSongMsAt(System.nanoTime() + (linkLatencyMs * 1e6).toLong())
            if (lastHeard.isNaN() || heard < lastHeard - 30.0 || heard > lastHeard + 1000.0) {
                // Started, seeked or looped: jump the cursor and release anything still held.
                keys.releaseAll()
                cursor = lowerBound(events, heard)
            }
            lastHeard = heard
            val st = player.state.value
            while (cursor < events.size && events[cursor].timeMs < heard) {
                val e = events[cursor++]
                val muted = (e.hand == Hand.RIGHT && st.mutedRight) || (e.hand == Hand.LEFT && st.mutedLeft)
                when (e.type) {
                    TimelineEvent.Type.NOTE_ON -> if (!muted && player.isSongEventAudible(e.timeMs)) {
                        val guide = e.hand in player.guideHands
                        keys.noteOn(e.hand, e.pitch, if (guide) (e.velocity * GUIDE_LEVEL).toInt() else e.velocity)
                    }
                    TimelineEvent.Type.NOTE_OFF -> keys.noteOff(e.hand, e.pitch)
                    TimelineEvent.Type.CLICK -> {}
                }
            }
            LockSupport.parkNanos(1_000_000)
        }
        keys.forceReleaseAll()
    }

    private fun lowerBound(list: List<TimelineEvent>, ms: Double): Int {
        var lo = 0; var hi = list.size
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (list[mid].timeMs < ms) lo = mid + 1 else hi = mid }
        return lo
    }

    private companion object {
        /** Guide notes are softer than written, so you can still hear your own playing. */
        const val GUIDE_LEVEL = 0.6f
    }
}
