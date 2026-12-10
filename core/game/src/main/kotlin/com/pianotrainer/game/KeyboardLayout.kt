package com.pianotrainer.game

import com.pianotrainer.model.Pitch

/**
 * Horizontal layout of an on-screen keyboard spanning [lowest]..[highest] (inclusive,
 * both white keys). Positions are normalised to 0..1 of the keyboard width so the
 * same layout drives both the keyboard and the falling-note lanes.
 */
class KeyboardLayout(val lowest: Int, val highest: Int) {
    init {
        require(lowest <= highest) { "Empty keyboard range" }
        require(!Pitch.isBlackKey(lowest) && !Pitch.isBlackKey(highest)) { "Range must start and end on white keys" }
    }

    val whiteKeyCount: Int = (lowest..highest).count { !Pitch.isBlackKey(it) }
    val whiteKeyWidth: Float = 1f / whiteKeyCount
    val blackKeyWidth: Float = whiteKeyWidth * BLACK_KEY_RATIO

    private val whiteIndex = IntArray(highest - lowest + 1).also { arr ->
        var w = 0
        for (p in lowest..highest) {
            if (!Pitch.isBlackKey(p)) { arr[p - lowest] = w; w++ } else arr[p - lowest] = w // index of white key to the right
        }
    }

    operator fun contains(pitch: Int) = pitch in lowest..highest

    /** Left edge of a key, 0..1. */
    fun keyLeft(pitch: Int): Float {
        val i = whiteIndex[pitch - lowest]
        return if (Pitch.isBlackKey(pitch)) i * whiteKeyWidth - blackKeyWidth / 2f else i * whiteKeyWidth
    }

    fun keyWidth(pitch: Int): Float = if (Pitch.isBlackKey(pitch)) blackKeyWidth else whiteKeyWidth

    fun keyCenter(pitch: Int): Float = keyLeft(pitch) + keyWidth(pitch) / 2f

    /** Which key is under normalised x, preferring black keys in their top part. */
    fun pitchAt(x: Float, inBlackKeyZone: Boolean): Int? {
        if (x < 0f || x > 1f) return null
        if (inBlackKeyZone) {
            for (p in lowest..highest) if (Pitch.isBlackKey(p) && x >= keyLeft(p) && x < keyLeft(p) + blackKeyWidth) return p
        }
        val w = (x / whiteKeyWidth).toInt().coerceAtMost(whiteKeyCount - 1)
        return (lowest..highest).firstOrNull { !Pitch.isBlackKey(it) && whiteIndex[it - lowest] == w }
    }

    companion object {
        const val BLACK_KEY_RATIO = 0.62f
        private const val MIN_WHITE_KEYS = 15 // about two octaves, so simple songs aren't absurdly zoomed

        /** Fit a keyboard to a song's range, with a little margin, snapped to C/E..B/F boundaries nicely. */
        fun forRange(low: Int?, high: Int?): KeyboardLayout {
            if (low == null || high == null) return KeyboardLayout(Pitch.parse("C3"), Pitch.parse("C6"))
            var lo = (low - 2).coerceAtLeast(Pitch.A0)
            var hi = (high + 2).coerceAtMost(Pitch.C8)
            while (Pitch.isBlackKey(lo)) lo--
            while (Pitch.isBlackKey(hi)) hi++
            fun whites() = (lo..hi).count { !Pitch.isBlackKey(it) }
            var growLow = true
            while (whites() < MIN_WHITE_KEYS && (lo > Pitch.A0 || hi < Pitch.C8)) {
                if ((growLow && lo > Pitch.A0) || hi >= Pitch.C8) { lo--; while (Pitch.isBlackKey(lo)) lo-- }
                else { hi++; while (Pitch.isBlackKey(hi)) hi++ }
                growLow = !growLow
            }
            return KeyboardLayout(lo.coerceAtLeast(Pitch.A0), hi.coerceAtMost(Pitch.C8))
        }
    }
}
