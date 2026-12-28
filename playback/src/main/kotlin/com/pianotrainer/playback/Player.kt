package com.pianotrainer.playback

import com.pianotrainer.game.Timeline
import com.pianotrainer.game.TimelineEvent
import com.pianotrainer.model.Hand
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** A count-in in progress: [beats] clicks [beatMs] apart, ending at [startMs] (song time). */
data class CountIn(val startMs: Double, val beatMs: Double, val beats: Int)

data class TransportState(
    val loaded: Boolean = false,
    val playing: Boolean = false,
    val speed: Float = 1f,
    val mutedRight: Boolean = false,
    val mutedLeft: Boolean = false,
    val metronome: Boolean = false,
    /** Inclusive measure range for looping, or null when not looping. */
    val loop: IntRange? = null,
)

/**
 * Song transport on top of the native synth: play/pause, seek, tempo 25–200 %, hand
 * muting, metronome and measure looping. Position is read straight from the audio
 * clock (no polling flows), so the game screen can call [positionMs] every frame.
 */
class Player internal constructor(private val synth: NativeSynth) {

    private val _state = MutableStateFlow(TransportState())
    val state: StateFlow<TransportState> = _state.asStateFlow()

    var timeline: Timeline? = null
        private set

    fun load(timeline: Timeline) {
        this.timeline = timeline
        waitGateMs = Double.POSITIVE_INFINITY // the native side resets its gate and count-in with new events
        silenceBeforeMs = Double.NEGATIVE_INFINITY
        countIn = null
        val events = timeline.events(includeClicks = true)
        val times = DoubleArray(events.size)
        val packed = IntArray(events.size)
        events.forEachIndexed { i, e ->
            times[i] = e.timeMs
            val type = when (e.type) {
                TimelineEvent.Type.NOTE_ON -> 0
                TimelineEvent.Type.NOTE_OFF -> 1
                TimelineEvent.Type.CLICK -> 2
            }
            val hand = when (e.hand) { Hand.RIGHT -> 0; Hand.LEFT -> 1; null -> 2 }
            packed[i] = (type shl 24) or (e.pitch shl 16) or (e.velocity shl 8) or hand
        }
        synth.setEvents(times, packed, timeline.lengthMs)
        synth.setLoop(0.0, -1.0)
        _state.update { TransportState(loaded = true, speed = it.speed, metronome = it.metronome) }
        synth.setSpeed(_state.value.speed)
        synth.setMetronome(_state.value.metronome)
        synth.setMuteMask(0)
    }

    /** Current song position in ms (100 % speed timeline) of the audio being rendered right now. */
    fun positionMs(): Double = synth.positionMs()

    /** Extra output delay measured by calibration (e.g. Bluetooth headphones), added to the HAL estimate. */
    @Volatile var outputLatencyAdjustMs: Double = 0.0

    private var cachedHalLatencyMs = 0.0
    private var halLatencyCheckedAt = 0L

    /**
     * Delay of the MIDI link while the song is sent to the piano, or null when the phone plays it.
     * See [outputLatencyMs].
     */
    @Volatile var pianoLinkMs: Double? = null

    /** True while the phone and the piano both play the song. */
    @Volatile var phonePlaysToo: Boolean = false

    /** Hands you play yourself that the piano also plays, softly, as a guide. */
    @Volatile var guideHands: Set<Hand> = emptySet()

    /**
     * Delay between rendering a moment of the song and hearing it. For phone audio that's what the
     * audio system reports plus the calibrated adjustment. When the piano plays the song it's the
     * MIDI link's delay, unless the phone is clicking or playing along: then the piano is held back to the
     * phone's delay so everything lands together.
     */
    fun outputLatencyMs(): Double {
        val link = pianoLinkMs ?: return phoneLatencyMs()
        val st = _state.value
        val pianoPlays = timeline?.notes?.isNotEmpty() == true && !(st.mutedRight && st.mutedLeft)
        if (!pianoPlays) return phoneLatencyMs()
        return if (st.metronome || countIn != null || phonePlaysToo) maxOf(link, phoneLatencyMs()) else link
    }

    private fun phoneLatencyMs(): Double {
        val now = System.nanoTime()
        if (now - halLatencyCheckedAt > 1_000_000_000L) { // the HAL query isn't free; refresh once a second
            synth.outputLatencyMs().takeIf { it >= 0 }?.let { cachedHalLatencyMs = it }
            halLatencyCheckedAt = now
        }
        return (cachedHalLatencyMs + outputLatencyAdjustMs).coerceAtLeast(0.0)
    }

    private val clockBuf = DoubleArray(4)

    /**
     * Song time (ms) that is *audible* at the System.nanoTime() instant [nanos]. Used both to
     * draw the falling notes in sync with the sound and to place played notes on the song timeline.
     */
    fun heardSongMsAt(nanos: Long): Double {
        synth.clock(clockBuf)
        val pos = clockBuf[0]
        if (clockBuf[3] == 0.0) return pos - outputLatencyMs() * clockBuf[2]
        val elapsedMs = (nanos - clockBuf[1].toLong()) / 1e6
        // In wait mode the clock stops at the gate, so the extrapolation must too.
        return minOf(pos + (elapsedMs - outputLatencyMs()) * clockBuf[2], waitGateMs)
    }

    /** Wait mode gate (song ms); [Double.POSITIVE_INFINITY] when off. */
    @Volatile var waitGateMs: Double = Double.POSITIVE_INFINITY
        private set

    fun setWaitGate(ms: Double?) {
        waitGateMs = ms ?: Double.POSITIVE_INFINITY
        synth.setWaitGate(ms ?: 1.0e18)
    }

    /** True while the clock is held at the wait-mode gate. */
    fun isWaiting(): Boolean = waitGateMs.isFinite() && positionMs() >= waitGateMs - 0.5

    /** Sends the phone's sound to one audio device (an Android device id), or 0 for the usual one. */
    fun setOutputDevice(id: Int) = synth.setOutputDevice(id)

    fun setSongMuted(muted: Boolean) = synth.setSongMuted(muted)

    /** Song notes before the point a count-in or lead-in starts from are skipped (mirrors the native rule). */
    fun isSongEventAudible(timeMs: Double): Boolean = timeMs >= silenceBeforeMs

    @Volatile private var silenceBeforeMs = Double.NEGATIVE_INFINITY

    /** The count-in of the current start, for the on-screen countdown. */
    @Volatile var countIn: CountIn? = null
        private set

    /**
     * Start playing from [startMs]. With [countInBars] > 0 the metronome counts that many bars in
     * first (at the tempo and meter of the bar you start in); otherwise a silent [leadInMs] lets the
     * first notes fall into view.
     */
    fun playFrom(startMs: Double, countInBars: Int, leadInMs: Double) {
        val tl = timeline ?: return
        synth.pause()
        silenceBeforeMs = startMs
        if (countInBars > 0 && tl.song.measures.isNotEmpty()) {
            val m = tl.song.measures[tl.measureIndexAt(startMs)]
            val ts = m.timeSignature
            val compound = ts.denominator == 8 && ts.numerator % 3 == 0 && ts.numerator > 3
            val beatsPerBar = if (compound) ts.numerator / 3 else ts.numerator
            val beatQuarters = if (compound) 1.5 else 4.0 / ts.denominator
            val beatMs = beatQuarters * com.pianotrainer.model.TempoMap.msPerBeat(tl.song.tempoMap.bpmAt(m.startBeat))
            val n = beatsPerBar * countInBars
            val times = DoubleArray(n) { startMs - (n - it) * beatMs }
            val accents = BooleanArray(n) { it % beatsPerBar == 0 }
            synth.setCountIn(times, accents, startMs)
            countIn = CountIn(startMs, beatMs, n)
            synth.seek(times.first() - 20.0)
        } else {
            synth.setCountIn(DoubleArray(0), BooleanArray(0), startMs)
            countIn = null
            synth.seek(startMs - leadInMs)
        }
        synth.play()
        _state.update { it.copy(playing = true) }
    }

    fun heardNowMs(): Double = heardSongMsAt(System.nanoTime())

    fun isPlayingNow(): Boolean = synth.isPlaying()

    fun play() {
        val loop = _state.value.loop
        val tl = timeline
        if (loop != null && tl != null) {
            val start = tl.measureStartMs[loop.first]
            val pos = positionMs()
            if (pos < start || pos >= tl.measureEndMs(loop.last)) synth.seek(start)
        }
        synth.play()
        _state.update { it.copy(playing = true) }
    }

    fun pause() {
        synth.pause()
        _state.update { it.copy(playing = false) }
    }

    fun togglePlay() = if (_state.value.playing && synth.isPlaying()) pause() else play()

    /** Negative positions give a lead-in before the first note. */
    fun seek(ms: Double) {
        if (ms >= silenceBeforeMs) silenceBeforeMs = Double.NEGATIVE_INFINITY
        synth.seek(ms.coerceAtLeast(-10_000.0))
    }

    fun restart() {
        val start = _state.value.loop?.let { timeline?.measureStartMs?.get(it.first) } ?: 0.0
        seek(start)
    }

    fun setSpeed(speed: Float) {
        val s = speed.coerceIn(MIN_SPEED, MAX_SPEED)
        synth.setSpeed(s)
        _state.update { it.copy(speed = s) }
    }

    fun setMuted(hand: Hand, muted: Boolean) {
        _state.update { if (hand == Hand.RIGHT) it.copy(mutedRight = muted) else it.copy(mutedLeft = muted) }
        val st = _state.value
        synth.setMuteMask((if (st.mutedRight) 1 else 0) or (if (st.mutedLeft) 2 else 0))
    }

    fun setMetronome(on: Boolean) {
        synth.setMetronome(on)
        _state.update { it.copy(metronome = on) }
    }

    /** Loop an inclusive range of performance-order measures, or pass null to stop looping. */
    fun setLoop(measures: IntRange?) {
        val tl = timeline ?: return
        if (measures == null || tl.measureStartMs.isEmpty()) {
            synth.setLoop(0.0, -1.0)
            _state.update { it.copy(loop = null) }
            return
        }
        val first = measures.first.coerceIn(0, tl.measureStartMs.lastIndex)
        val last = measures.last.coerceIn(first, tl.measureStartMs.lastIndex)
        val startMs = tl.measureStartMs[first]
        synth.setLoop(startMs, tl.measureEndMs(last))
        _state.update { it.copy(loop = first..last) }
        val pos = positionMs()
        if (pos < startMs || pos >= tl.measureEndMs(last)) synth.seek(startMs)
    }

    /** Called by the UI each frame-ish to notice the song reaching its end. */
    fun syncPlayingFlag() {
        val actual = synth.isPlaying()
        if (_state.value.playing != actual) _state.update { it.copy(playing = actual) }
    }

    fun previewNoteOn(pitch: Int, velocity: Int = 90) = synth.noteOn(2, pitch, velocity)
    fun previewNoteOff(pitch: Int) = synth.noteOff(2, pitch)

    fun release() = synth.release()

    companion object {
        const val MIN_SPEED = 0.25f
        const val MAX_SPEED = 2f

        /** Creates the audio engine. Returns null if the SoundFont couldn't be loaded or audio couldn't start. */
        fun create(soundFontPath: String): Player? = NativeSynth.create(soundFontPath)?.let { Player(it) }
    }
}
