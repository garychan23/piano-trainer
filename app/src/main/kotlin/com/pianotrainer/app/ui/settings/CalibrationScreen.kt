package com.pianotrainer.app.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pianotrainer.app.PianoApplication
import com.pianotrainer.app.ui.theme.PianoColors
import com.pianotrainer.game.Timeline
import com.pianotrainer.input.InputState
import com.pianotrainer.input.NoteEvent
import com.pianotrainer.model.KeySignature
import com.pianotrainer.model.Measure
import com.pianotrainer.model.Song
import com.pianotrainer.model.TempoChange
import com.pianotrainer.model.TimeSignature
import com.pianotrainer.playback.Player
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private const val CAL_BPM = 100.0
private const val COUNT_IN_BEATS = 4

/** Clicks only: [bars] bars of 4/4 at 100 bpm. */
private fun clickTimeline(bars: Int): Timeline {
    val ts = TimeSignature.COMMON
    val measures = (0 until bars).map { Measure(it, it, "${it + 1}", it * 4.0, 4.0, ts, KeySignature(0)) }
    return Timeline(Song("Calibration", null, emptyList(), measures, listOf(TempoChange(0.0, CAL_BPM))))
}

private sealed interface PianoCal {
    data object Idle : PianoCal
    data class Running(val taps: Int) : PianoCal
    data class Done(val offsetMs: Double, val spreadMs: Double, val taps: Int) : PianoCal
    data class Failed(val reason: String) : PianoCal
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalibrationScreen(onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext as PianoApplication
    val player by produceState<Player?>(null) { value = app.player.await() }
    val settings by app.settings.settings.collectAsStateWithLifecycle()
    val midiState by app.midi.state.collectAsStateWithLifecycle()
    var syncRunning by remember { mutableStateOf(false) }
    var pianoCal by remember { mutableStateOf<PianoCal>(PianoCal.Idle) }

    // Put the shared player back the way we found it.
    DisposableEffect(player) {
        val p = player
        val speed = p?.state?.value?.speed ?: 1f
        val metronome = p?.state?.value?.metronome ?: false
        onDispose {
            p?.pause()
            p?.setSpeed(speed)
            p?.setMetronome(metronome)
            app.midi.inputOffsetMs = app.settings.settings.value.midiOffsetMs
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Calibrate") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        val p = player
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (p == null) { Text("Starting audio…"); return@Column }

            // ---------------- Step 1: sound vs picture
            Text("1. Sound and picture", style = MaterialTheme.typography.titleMedium)
            Text(
                "Use the speakers or headphones you'll practise with. Press Start, then move the slider until each " +
                    "click lands exactly when a block hits the line. Bluetooth headphones usually need 150–250 ms.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    if (syncRunning) { p.pause(); syncRunning = false } else {
                        pianoCal = PianoCal.Idle
                        p.load(clickTimeline(bars = 200))
                        p.setSpeed(1f)
                        p.setMetronome(true)
                        p.seek(0.0)
                        p.play()
                        syncRunning = true
                    }
                }) { Text(if (syncRunning) "Stop" else "Start") }
            }
            if (syncRunning) SyncVisual(p, Modifier.fillMaxWidth().height(160.dp))
            Text("Extra sound delay: ${settings.outputLatencyAdjustMs.roundToInt()} ms (Android reports ${(p.outputLatencyMs() - settings.outputLatencyAdjustMs).roundToInt()} ms)")
            Slider(
                value = settings.outputLatencyAdjustMs.toFloat(),
                valueRange = -100f..400f, steps = 99,
                onValueChange = { v -> app.settings.update { it.copy(outputLatencyAdjustMs = (v / 5f).roundToInt() * 5.0) } },
            )

            HorizontalDivider()

            // ---------------- Step 2: piano input
            Text("2. Piano timing", style = MaterialTheme.typography.titleMedium)
            Text(
                "Do this after step 1. You'll hear 4 count-in clicks, then play any key on your piano exactly with each of " +
                    "the next 16 clicks. The app measures how late the notes arrive and corrects for it when scoring.",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (midiState !is InputState.Connected) {
                Text("Connect your piano first (Piano & settings).", color = PianoColors.Good)
            } else {
                Button(
                    enabled = pianoCal !is PianoCal.Running,
                    onClick = { syncRunning = false; pianoCal = PianoCal.Running(0) },
                ) { Text("Start piano calibration") }
            }
            when (val c = pianoCal) {
                is PianoCal.Running -> {
                    Text("Play with the clicks… ${c.taps} notes so far")
                    PianoCalibrationRun(p, app, onProgress = { pianoCal = PianoCal.Running(it) }, onResult = { pianoCal = it })
                }
                is PianoCal.Done -> {
                    Text(
                        "Measured: notes arrive ${c.offsetMs.roundToInt()} ms after the click (consistency ±${c.spreadMs.roundToInt()} ms, ${c.taps} notes).",
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (c.spreadMs > 60) Text("That was quite uneven; consider running it again.", color = PianoColors.Good)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            app.settings.update { it.copy(midiOffsetMs = c.offsetMs, midiCalibrated = true) }
                            pianoCal = PianoCal.Idle
                        }) { Text("Save") }
                        OutlinedButton(onClick = { pianoCal = PianoCal.Running(0) }) { Text("Try again") }
                    }
                }
                is PianoCal.Failed -> Text(c.reason, color = PianoColors.Miss)
                PianoCal.Idle -> if (settings.midiCalibrated) Text("Current setting: ${settings.midiOffsetMs.roundToInt()} ms")
            }
        }
    }
}

/** Blocks falling onto a line on every beat, with a flash as each one lands. */
@Composable
private fun SyncVisual(player: Player, modifier: Modifier) {
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { while (true) withFrameNanos { frame = it } }
    val beatMs = 60_000.0 / CAL_BPM
    Canvas(modifier) {
        @Suppress("UNUSED_EXPRESSION") frame
        val now = player.heardNowMs()
        val lineY = size.height * 0.8f
        val look = beatMs * 2.5
        val sinceBeat = ((now % beatMs) + beatMs) % beatMs
        val flash = sinceBeat < 90.0
        drawRect(if (flash) Color(0xFF2E7D32) else PianoColors.Background)
        drawLine(PianoColors.HitLine, Offset(0f, lineY), Offset(size.width, lineY), strokeWidth = 4f)
        var k = Math.floor(now / beatMs).toInt()
        while (k * beatMs < now + look) {
            val t = k * beatMs
            if (t >= now - 1) {
                val y = lineY - ((t - now) / look * lineY).toFloat()
                drawRoundRect(PianoColors.RightHand, Offset(size.width / 2f - 30f, y - 24f), Size(60f, 24f), CornerRadius(6f, 6f))
            }
            k++
        }
    }
}

/** Runs the 4 + 16 click piano calibration and reports the median delay. */
@Composable
private fun PianoCalibrationRun(player: Player, app: PianoApplication, onProgress: (Int) -> Unit, onResult: (PianoCal) -> Unit) {
    LaunchedEffect(Unit) {
        val beats = COUNT_IN_BEATS + 16
        val tl = clickTimeline(bars = beats / 4 + 1)
        val beatMs = 60_000.0 / CAL_BPM
        app.midi.inputOffsetMs = 0.0 // measure the raw delay
        player.load(tl)
        player.setSpeed(1f)
        player.setMetronome(true)
        player.seek(-1000.0)
        player.play()
        val offsets = mutableListOf<Double>()
        val collector = launch {
            app.midi.events.collect { ev ->
            if (ev is NoteEvent.On) {
                val t = player.heardSongMsAt(ev.timeNanos)
                val k = Math.round(t / beatMs).toInt()
                val d = t - k * beatMs
                if (k >= COUNT_IN_BEATS && k < beats && abs(d) < beatMs * 0.45) {
                    offsets += d
                    onProgress(offsets.size)
                }
            }
            }
        }
        while (player.positionMs() < beats * beatMs + 300) delay(50)
        player.pause()
        collector.cancel()
        app.midi.inputOffsetMs = app.settings.settings.value.midiOffsetMs
        if (offsets.size < 8) {
            onResult(PianoCal.Failed("Only ${offsets.size} notes landed near the clicks. Try again and play one note per click."))
        } else {
            val sorted = offsets.sorted()
            val median = sorted[sorted.size / 2]
            val spread = sorted.map { abs(it - median) }.sorted()[sorted.size / 2] * 1.4826 // robust std dev
            onResult(PianoCal.Done(median, spread, offsets.size))
        }
    }
}
