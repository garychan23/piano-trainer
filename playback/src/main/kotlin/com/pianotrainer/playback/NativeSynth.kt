package com.pianotrainer.playback

/** Thin JNI wrapper around the native TinySoundFont + Oboe engine. Not thread-confined; calls are cheap. */
internal class NativeSynth private constructor(private var handle: Long) {

    val isAlive: Boolean get() = handle != 0L

    fun setEvents(times: DoubleArray, packed: IntArray, lengthMs: Double) = nativeSetEvents(handle, times, packed, lengthMs)
    fun play() = nativePlay(handle)
    fun pause() = nativePause(handle)
    fun seek(ms: Double) = nativeSeek(handle, ms)
    fun setSpeed(speed: Float) = nativeSetSpeed(handle, speed)
    fun setMuteMask(mask: Int) = nativeSetMuteMask(handle, mask)
    fun setMetronome(on: Boolean) = nativeSetMetronome(handle, on)
    fun setLoop(startMs: Double, endMs: Double) = nativeSetLoop(handle, startMs, endMs)
    fun setVolume(v: Float) = nativeSetVolume(handle, v)
    fun noteOn(channel: Int, key: Int, velocity: Int) = nativeNoteOn(handle, channel, key, velocity)
    fun noteOff(channel: Int, key: Int) = nativeNoteOff(handle, channel, key)
    fun positionMs(): Double = nativePosition(handle)
    fun isPlaying(): Boolean = nativeIsPlaying(handle)
    fun outputLatencyMs(): Double = nativeOutputLatency(handle)
    fun clock(out: DoubleArray) = nativeClock(handle, out)
    fun setWaitGate(ms: Double) = nativeSetWaitGate(handle, ms)
    fun setOutputDevice(id: Int) = nativeSetOutputDevice(handle, id)
    fun setSongMuted(muted: Boolean) = nativeSetSongMuted(handle, muted)
    fun setCountIn(times: DoubleArray, accents: BooleanArray, startMs: Double) = nativeSetCountIn(handle, times, accents, startMs)

    fun release() {
        if (handle != 0L) {
            nativeDestroy(handle)
            handle = 0L
        }
    }

    private external fun nativeDestroy(h: Long)
    private external fun nativeSetEvents(h: Long, times: DoubleArray, packed: IntArray, lengthMs: Double)
    private external fun nativePlay(h: Long)
    private external fun nativePause(h: Long)
    private external fun nativeSeek(h: Long, ms: Double)
    private external fun nativeSetSpeed(h: Long, s: Float)
    private external fun nativeSetMuteMask(h: Long, m: Int)
    private external fun nativeSetMetronome(h: Long, on: Boolean)
    private external fun nativeSetLoop(h: Long, a: Double, b: Double)
    private external fun nativeSetVolume(h: Long, v: Float)
    private external fun nativeNoteOn(h: Long, ch: Int, k: Int, v: Int)
    private external fun nativeNoteOff(h: Long, ch: Int, k: Int)
    private external fun nativePosition(h: Long): Double
    private external fun nativeIsPlaying(h: Long): Boolean
    private external fun nativeOutputLatency(h: Long): Double
    private external fun nativeClock(h: Long, out: DoubleArray)
    private external fun nativeSetWaitGate(h: Long, ms: Double)
    private external fun nativeSetOutputDevice(h: Long, id: Int)
    private external fun nativeSetSongMuted(h: Long, m: Boolean)
    private external fun nativeSetCountIn(h: Long, times: DoubleArray, accents: BooleanArray, startMs: Double)

    companion object {
        init {
            System.loadLibrary("pianosynth")
        }

        @JvmStatic private external fun nativeCreate(sf2Path: String): Long

        fun create(sf2Path: String): NativeSynth? = nativeCreate(sf2Path).takeIf { it != 0L }?.let { NativeSynth(it) }
    }
}
