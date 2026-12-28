package com.pianotrainer.app.audio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneSpeakerTest {
    @Test fun `the piano is recognised by its audio name`() {
        assertTrue(PhoneSpeaker.isPiano("FP-90X Audio", null))
        assertTrue(PhoneSpeaker.isPiano("Clavinova BT Audio", "Clavinova MIDI"))
    }

    @Test fun `headphones are left alone`() {
        assertFalse(PhoneSpeaker.isPiano("Pixel Buds Pro", "FP-90X MIDI"))
        assertFalse(PhoneSpeaker.isPiano("", "FP-90X MIDI"))
    }
}
