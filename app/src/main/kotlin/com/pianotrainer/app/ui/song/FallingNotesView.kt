package com.pianotrainer.app.ui.song

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import com.pianotrainer.app.ui.theme.PianoColors
import androidx.compose.ui.text.font.FontWeight
import com.pianotrainer.game.Judgement
import com.pianotrainer.game.KeyboardLayout
import com.pianotrainer.game.Timeline
import com.pianotrainer.model.Hand
import com.pianotrainer.model.Pitch
import com.pianotrainer.playback.Player

/**
 * Falling-notes view. Drawn entirely in the draw phase: a frame clock bumps a single
 * state that only the Canvas reads, so each frame redraws without recomposing anything.
 */
@Composable
fun FallingNotesView(
    timeline: Timeline,
    keyboard: KeyboardLayout,
    player: Player,
    modifier: Modifier = Modifier,
    /** How much song time is visible above the keyboard. */
    lookAheadMs: Double = 2500.0,
    /** Game mode: colours notes by judgement and shows the keys you're holding. */
    session: GameSession? = null,
) {
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) withFrameNanos { frame = it }
    }
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = remember { TextStyle(color = Color(0xFF8A93A8), fontSize = 11.sp) }
    val keyLabelStyle = remember { TextStyle(color = Color(0xFF6B7280), fontSize = 10.sp) }
    val activeKeys = remember { HashMap<Int, Hand>() }
    val popupStyle = remember { TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold) }
    val noteNameStyle = remember { TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xE6000000)) }
    // Measured once per pitch, not every frame: full name ("C#4") where it fits, else just the letter ("C#").
    val noteNames = remember { HashMap<Int, Pair<androidx.compose.ui.text.TextLayoutResult, androidx.compose.ui.text.TextLayoutResult>>() }
    val countStyle = remember { TextStyle(fontSize = 72.sp, fontWeight = FontWeight.Bold, color = Color(0xCCFFFFFF)) }

    Canvas(
        modifier.pointerInput(keyboard) {
            // Tap the on-screen keys to hear a pitch.
            awaitEachGesture {
                val down = awaitFirstDown()
                val kbTop = size.height * (1f - KEYBOARD_FRACTION)
                if (down.position.y < kbTop) return@awaitEachGesture
                val inBlackZone = down.position.y < kbTop + size.height * KEYBOARD_FRACTION * BLACK_KEY_HEIGHT
                val pitch = keyboard.pitchAt(down.position.x / size.width, inBlackZone) ?: return@awaitEachGesture
                player.previewNoteOn(pitch)
                waitForUpOrCancellation()
                player.previewNoteOff(pitch)
            }
        },
    ) {
        @Suppress("UNUSED_EXPRESSION") frame // subscribe this draw pass to the frame clock

        val now = player.heardNowMs()
        val w = size.width
        val kbHeight = size.height * KEYBOARD_FRACTION
        val kbTop = size.height - kbHeight
        val pxPerMs = (kbTop / lookAheadMs).toFloat()
        fun yOf(t: Double) = kbTop - ((t - now) * pxPerMs).toFloat()

        drawRect(PianoColors.Background)
        drawLanes(keyboard, kbTop)

        clipRect(bottom = kbTop) {
            // Bar lines with measure numbers.
            // Only bar lines still above the keyboard; a line that has already passed the
            // keyboard would put its label below the canvas, which drawText rejects.
            var mi = timeline.measureIndexAt(now)
            while (mi < timeline.measureStartMs.size) {
                val t = timeline.measureStartMs[mi]
                if (t > now + lookAheadMs) break
                mi++
                if (t < now) continue
                val y = yOf(t)
                drawLine(PianoColors.BarLine, Offset(0f, y), Offset(w, y), strokeWidth = 1.5f)
                val label = textMeasurer.measure(timeline.song.measures[mi - 1].number, labelStyle)
                val labelY = y - label.size.height - 2f
                if (labelY >= 0f) drawText(label, topLeft = Offset(6f, labelY))
            }

            // Notes.
            activeKeys.clear()
            var i = timeline.firstNoteStartingAtOrAfter(now - timeline.maxNoteMs)
            val notes = timeline.notes
            val radius = CornerRadius(6f, 6f)
            while (i < notes.size) {
                val n = notes[i++]
                if (n.startMs > now + lookAheadMs) break
                if (n.endMs < now) continue
                if (n.pitch !in keyboard) continue
                val black = Pitch.isBlackKey(n.pitch)
                val active = n.startMs <= now && now < n.endMs
                if (active) activeKeys[n.pitch] = n.hand
                val x = keyboard.keyLeft(n.pitch) * w
                val kw = keyboard.keyWidth(n.pitch) * w
                val top = yOf(n.endMs)
                val bottom = yOf(n.startMs)
                val base = when (n.hand) {
                    Hand.RIGHT -> if (black) PianoColors.RightHandDark else PianoColors.RightHand
                    Hand.LEFT -> if (black) PianoColors.LeftHandDark else PianoColors.LeftHand
                }
                val judged = session?.engine?.judgements?.get(n.index) ?: -1
                val color = when {
                    session != null && !session.engine.isScored(n.index) -> base.copy(alpha = 0.35f) // the app plays this hand
                    judged == Judgement.PERFECT.ordinal -> PianoColors.Perfect
                    judged == Judgement.GOOD.ordinal -> PianoColors.Good
                    judged == Judgement.MISS.ordinal -> PianoColors.Miss
                    active -> lerpWhite(base, 0.35f)
                    else -> base
                }
                drawRoundRect(color, Offset(x + 2f, top), Size(kw - 4f, (bottom - top).coerceAtLeast(6f)), radius)
                if (n.accent != null) {
                    // Accented notes arrive with a bright edge.
                    val edge = 5f.coerceAtMost(bottom - top)
                    drawRoundRect(Color.White, Offset(x + 2f, bottom - edge), Size(kw - 4f, edge), CornerRadius(3f, 3f))
                }
                val (full, short) = noteNames.getOrPut(n.pitch) {
                    val name = Pitch.name(n.pitch)
                    textMeasurer.measure(name, noteNameStyle) to textMeasurer.measure(name.trimEnd { it.isDigit() || it == '-' }, noteNameStyle)
                }
                val label = if (full.size.width <= kw - 4f) full else short
                val labelTop = bottom - label.size.height - if (n.accent != null) 7f else 3f
                if (label.size.width <= kw && labelTop >= top && labelTop >= 0f && bottom - top >= label.size.height + 4f) {
                    drawText(label, topLeft = Offset(x + (kw - label.size.width) / 2f, labelTop))
                }
            }
        }

        // Hit line glow.
        drawRect(
            Brush.verticalGradient(listOf(Color.Transparent, PianoColors.HitLine.copy(alpha = 0.35f)), startY = kbTop - 24f, endY = kbTop),
            topLeft = Offset(0f, kbTop - 24f), size = Size(w, 24f),
        )
        drawKeyboard(keyboard, kbTop, kbHeight, activeKeys, textMeasurer, keyLabelStyle, session?.pressedKeys)

        // Count-in: big beat numbers until the song starts.
        player.countIn?.let { c ->
            if (now < c.startMs && now > c.startMs - c.beats * c.beatMs - 200) {
                val beatsLeft = kotlin.math.ceil((c.startMs - now) / c.beatMs).toInt().coerceIn(1, c.beats)
                val label = textMeasurer.measure("${c.beats - beatsLeft + 1}", countStyle)
                drawText(label, topLeft = Offset((w - label.size.width) / 2f, (kbTop - label.size.height) / 2f))
            }
        }

        // Judgement popup just above the hit line, fading out over 600 ms.
        session?.engine?.let { e ->
            val j = e.lastJudgement
            val age = now - e.lastJudgementAtMs
            if (j != null && age in 0.0..600.0) {
                val (text, color) = when (j) {
                    Judgement.PERFECT -> "Perfect" to PianoColors.Perfect
                    Judgement.GOOD -> "Good" to PianoColors.Good
                    Judgement.MISS -> "Miss" to PianoColors.Miss
                }
                val layout = textMeasurer.measure(text, popupStyle.copy(color = color.copy(alpha = (1.0 - age / 600.0).toFloat())))
                val y = kbTop - 60f - (age / 600.0 * 30).toFloat()
                if (y >= 0f) drawText(layout, topLeft = Offset((w - layout.size.width) / 2f, y))
            }
        }
    }
}

const val KEYBOARD_FRACTION = 0.22f
private const val BLACK_KEY_HEIGHT = 0.62f

private fun DrawScope.drawLanes(kb: KeyboardLayout, kbTop: Float) {
    val w = size.width
    for (p in kb.lowest..kb.highest) {
        if (Pitch.isBlackKey(p)) {
            drawRect(PianoColors.Lane, Offset(kb.keyLeft(p) * w, 0f), Size(kb.keyWidth(p) * w, kbTop))
        }
        if (p % 12 == 0 || p % 12 == 5) { // C and F boundaries
            val x = kb.keyLeft(p) * w
            drawLine(Color(0xFF242B3B), Offset(x, 0f), Offset(x, kbTop), strokeWidth = if (p % 12 == 0) 2f else 1f)
        }
    }
}

private fun DrawScope.drawKeyboard(
    kb: KeyboardLayout,
    top: Float,
    height: Float,
    active: Map<Int, Hand>,
    textMeasurer: androidx.compose.ui.text.TextMeasurer,
    labelStyle: TextStyle,
    pressed: Set<Int>?,
) {
    val w = size.width
    drawRect(Color.Black, Offset(0f, top), Size(w, height))
    for (p in kb.lowest..kb.highest) {
        if (Pitch.isBlackKey(p)) continue
        val x = kb.keyLeft(p) * w
        val kw = kb.keyWidth(p) * w
        val color = when (active[p]) {
            Hand.RIGHT -> PianoColors.RightHand
            Hand.LEFT -> PianoColors.LeftHand
            null -> PianoColors.WhiteKey
        }
        drawRoundRect(color, Offset(x + 1f, top + 2f), Size(kw - 2f, height - 3f), CornerRadius(4f, 4f))
        if (pressed != null && p in pressed) {
            drawRoundRect(PianoColors.Pressed, Offset(x + 1f, top + height * 0.7f), Size(kw - 2f, height * 0.3f - 1f), CornerRadius(4f, 4f))
        }
        if (p % 12 == 0) {
            val label = textMeasurer.measure(Pitch.name(p), labelStyle)
            drawText(label, topLeft = Offset(x + (kw - label.size.width) / 2f, top + height - label.size.height - 4f))
        }
    }
    val bh = height * BLACK_KEY_HEIGHT
    for (p in kb.lowest..kb.highest) {
        if (!Pitch.isBlackKey(p)) continue
        val color = when (active[p]) {
            Hand.RIGHT -> PianoColors.RightHandDark
            Hand.LEFT -> PianoColors.LeftHandDark
            null -> PianoColors.BlackKey
        }
        drawRoundRect(color, Offset(kb.keyLeft(p) * w, top), Size(kb.keyWidth(p) * w, bh), CornerRadius(3f, 3f))
        if (pressed != null && p in pressed) {
            drawRoundRect(PianoColors.Pressed, Offset(kb.keyLeft(p) * w, top + bh * 0.6f), Size(kb.keyWidth(p) * w, bh * 0.4f), CornerRadius(3f, 3f))
        }
    }
}

private fun lerpWhite(c: Color, t: Float) = Color(
    red = c.red + (1f - c.red) * t,
    green = c.green + (1f - c.green) * t,
    blue = c.blue + (1f - c.blue) * t,
    alpha = 1f,
)
