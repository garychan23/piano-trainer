package com.pianotrainer.game

import com.pianotrainer.model.Hand
import org.junit.Assert.assertEquals
import org.junit.Test

class PianoKeySharingTest {
    private val held = HashSet<Int>()
    private val sent = ArrayList<String>()
    private val keys = PianoKeySharing({ it in held }) { on, p, v -> sent += if (on) "on $p $v" else "off $p" }

    @Test fun `plays and releases a note`() {
        keys.noteOn(Hand.LEFT, 48, 80)
        keys.noteOff(Hand.LEFT, 48)
        assertEquals(listOf("on 48 80", "off 48"), sent)
    }

    @Test fun `does not touch a key the player already holds`() {
        held += 60
        keys.noteOn(Hand.LEFT, 60, 80)
        keys.noteOff(Hand.LEFT, 60)
        held -= 60
        keys.poll()
        assertEquals(emptyList<String>(), sent)
    }

    @Test fun `waits for the player to let go before releasing a shared key`() {
        keys.noteOn(Hand.LEFT, 60, 80)
        held += 60
        keys.noteOff(Hand.LEFT, 60)
        keys.poll()
        assertEquals(listOf("on 60 80"), sent)
        held -= 60
        keys.poll()
        keys.poll()
        assertEquals(listOf("on 60 80", "off 60"), sent)
    }

    @Test fun `one hand ending does not cut the other hand's note`() {
        keys.noteOn(Hand.RIGHT, 60, 80)
        keys.noteOn(Hand.LEFT, 60, 70)
        keys.noteOff(Hand.LEFT, 60)
        assertEquals(listOf("on 60 80", "on 60 70"), sent)
        keys.noteOff(Hand.RIGHT, 60)
        assertEquals("off 60", sent.last())
    }

    @Test fun `a muted hand's note-off does not cut a sounding note`() {
        keys.noteOn(Hand.LEFT, 60, 80)
        keys.noteOff(Hand.RIGHT, 60)
        assertEquals(listOf("on 60 80"), sent)
    }

    @Test fun `pausing releases song notes but not held keys, switching off releases all`() {
        keys.noteOn(Hand.LEFT, 48, 80)
        keys.noteOn(Hand.LEFT, 52, 80)
        held += 52
        keys.releaseAll()
        assertEquals(listOf("on 48 80", "on 52 80", "off 48"), sent)
        keys.forceReleaseAll()
        assertEquals("off 52", sent.last())
        assertEquals(4, sent.size)
    }
}
