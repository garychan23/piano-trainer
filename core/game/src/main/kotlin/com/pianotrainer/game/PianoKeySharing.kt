package com.pianotrainer.game

import com.pianotrainer.model.Hand

/**
 * Decides which note messages go to the piano while the player is using the same keyboard.
 *
 * The song sounds on the same part of the piano as the player's own keys, so a key the player is
 * holding is left alone: it isn't struck again, and a song note on that key is only released once
 * the player lets go. Not thread-safe; the MIDI output thread owns it.
 */
class PianoKeySharing(
    private val isHeldByPlayer: (pitch: Int) -> Boolean,
    private val send: (on: Boolean, pitch: Int, velocity: Int) -> Unit,
) {
    /** Song notes sounding on the piano, as pitch * 2 + hand, so one hand can't cut the other's note. */
    private val sounding = HashSet<Int>()
    /** Keys whose release waits for the player to let go. */
    private val pendingRelease = HashSet<Int>()

    private fun id(hand: Hand?, pitch: Int) = pitch * 2 + (if (hand == Hand.LEFT) 1 else 0)
    private fun isSounding(pitch: Int) = pitch * 2 in sounding || pitch * 2 + 1 in sounding

    fun noteOn(hand: Hand?, pitch: Int, velocity: Int) {
        if (isHeldByPlayer(pitch)) return
        pendingRelease -= pitch
        sounding += id(hand, pitch)
        send(true, pitch, velocity.coerceIn(1, 127))
    }

    fun noteOff(hand: Hand?, pitch: Int) {
        if (!sounding.remove(id(hand, pitch)) || isSounding(pitch)) return
        release(pitch)
    }

    /** Call regularly: sends the releases that were waiting for the player to let go. */
    fun poll() {
        if (pendingRelease.isEmpty()) return
        val it = pendingRelease.iterator()
        while (it.hasNext()) {
            val pitch = it.next()
            if (!isHeldByPlayer(pitch)) { it.remove(); send(false, pitch, 0) }
        }
    }

    /** Release every song note (pause, seek, loop). */
    fun releaseAll() {
        val pitches = sounding.mapTo(HashSet()) { it / 2 }
        sounding.clear()
        pitches.forEach(::release)
    }

    /** Release everything at once, held or not (output switched off). */
    fun forceReleaseAll() {
        val pitches = sounding.mapTo(HashSet()) { it / 2 } + pendingRelease
        sounding.clear()
        pendingRelease.clear()
        pitches.forEach { send(false, it, 0) }
    }

    private fun release(pitch: Int) {
        if (isHeldByPlayer(pitch)) pendingRelease += pitch else send(false, pitch, 0)
    }
}
