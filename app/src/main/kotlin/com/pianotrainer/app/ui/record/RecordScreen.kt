package com.pianotrainer.app.ui.record

import android.app.Activity
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pianotrainer.app.ui.components.TempoDialog
import com.pianotrainer.app.ui.theme.PianoColors
import com.pianotrainer.game.KeyboardLayout
import com.pianotrainer.input.InputState
import com.pianotrainer.model.Pitch
import com.pianotrainer.model.TimeSignature
import kotlinx.coroutines.delay

internal val TIME_SIGNATURES = listOf(TimeSignature(4, 4), TimeSignature(3, 4), TimeSignature(2, 4), TimeSignature(6, 8), TimeSignature(12, 8))
private val RECORD_TEMPOS = 20..300

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordScreen(onBack: () -> Unit, onOpenSettings: () -> Unit, onSaved: (Long) -> Unit, vm: RecordViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val midi by vm.midiState.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val range by vm.range.collectAsStateWithLifecycle()
    val noteCount by vm.noteCount.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val recording = state == RecordState.Recording

    LaunchedEffect(state) { (state as? RecordState.Saved)?.let { onSaved(it.id) } }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); vm.messageShown() } }
    // Back while recording finishes the take instead of losing it.
    BackHandler(enabled = recording) { vm.stop() }
    if (recording) KeepScreenOn()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Record") },
                navigationIcon = { IconButton(onClick = { if (recording) vm.stop() else onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = { if (recording) TextButton(onClick = vm::discard) { Text("Start over") } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            when (val m = midi) {
                is InputState.Connected -> Text(
                    "● ${m.name}", Modifier.padding(horizontal = 16.dp), color = PianoColors.Perfect, style = MaterialTheme.typography.labelLarge,
                )
                else -> Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant).padding(start = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (m is InputState.Connecting) "Connecting to ${m.name}…" else "No piano connected. You can still tap the keys below.",
                        Modifier.weight(1f).padding(vertical = 10.dp), style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(onClick = onOpenSettings, enabled = !recording) { Text("Connect") }
                }
            }

            LiveRoll(vm, range, Modifier.fillMaxWidth().weight(1f).padding(top = 10.dp))

            if (!recording) MetronomeOptions(settings, enabled = state == RecordState.Ready, vm::updateSettings)

            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(Modifier.weight(1f)) { if (recording) Clock(vm) }
                if (state == RecordState.Saving || state is RecordState.Saved) {
                    CircularProgressIndicator(Modifier.size(72.dp))
                } else {
                    FilledIconButton(
                        onClick = { if (recording) vm.stop() else vm.start() },
                        modifier = Modifier.size(72.dp), shape = CircleShape,
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = PianoColors.HitLine, contentColor = Color.White),
                    ) {
                        Icon(if (recording) Icons.Default.Stop else Icons.Default.FiberManualRecord, if (recording) "Stop and write sheet music" else "Record", Modifier.size(38.dp))
                    }
                }
                Text(
                    when {
                        recording -> if (noteCount == 1) "1 note" else "$noteCount notes"
                        state == RecordState.Saving -> "Writing sheet music…"
                        else -> ""
                    },
                    Modifier.weight(1f), textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun KeepScreenOn() {
    val window = (LocalContext.current as? Activity)?.window
    DisposableEffect(window) {
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
}

@Composable
private fun Clock(vm: RecordViewModel) {
    var seconds by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { seconds = (vm.elapsedMs() / 1000).toInt().coerceAtLeast(0); delay(200) } }
    Text("%d:%02d".format(seconds / 60, seconds % 60), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun MetronomeOptions(s: RecordSettings, enabled: Boolean, update: ((RecordSettings) -> RecordSettings) -> Unit) {
    var typing by remember { mutableStateOf(false) }
    if (typing) TempoDialog(s.bpm, RECORD_TEMPOS, "How fast the metronome clicks. In 6/8 and 12/8 each click is a dotted quarter.", { typing = false }) { bpm ->
        update { it.copy(bpm = bpm) }
        typing = false
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Play with a metronome", style = MaterialTheme.typography.titleSmall)
                Text(
                    if (s.metronome) "One bar of clicks, then you play. Gives the cleanest rhythm."
                    else "Off: play freely, and the app works out the beat.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(s.metronome, { on -> update { it.copy(metronome = on) } }, enabled = enabled)
        }
        if (s.metronome) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { update { it.copy(bpm = (it.bpm - 4).coerceAtLeast(RECORD_TEMPOS.first)) } }, enabled = enabled) { Icon(Icons.Default.Remove, "Slower") }
                OutlinedButton(onClick = { typing = true }, enabled = enabled) { Text("${s.bpm} beats/min") }
                IconButton(onClick = { update { it.copy(bpm = (it.bpm + 4).coerceAtMost(RECORD_TEMPOS.last)) } }, enabled = enabled) { Icon(Icons.Default.Add, "Faster") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TIME_SIGNATURES.forEach { ts ->
                    FilterChip(s.timeSignature == ts, { update { it.copy(timeSignature = ts) } }, { Text("$ts") }, enabled = enabled)
                }
            }
        }
    }
}

/** Played notes rising from a keyboard you can also tap. */
@Composable
private fun LiveRoll(vm: RecordViewModel, range: IntRange, modifier: Modifier) {
    val kb = remember(range) { KeyboardLayout.forRange(range.first + 2, range.last - 2) }
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { while (true) withFrameNanos { frame = it } }
    val measurer = rememberTextMeasurer()
    val countStyle = remember { TextStyle(fontSize = 96.sp, fontWeight = FontWeight.Bold, color = Color.White) }
    val labelStyle = remember { TextStyle(fontSize = 10.sp, color = Color(0xFF6B7280)) }

    Canvas(
        modifier.background(PianoColors.Background).pointerInput(kb) {
            val keys = HashMap<PointerId, Int>()
            try {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        for (c in event.changes) {
                            val kbTop = size.height - KEYBOARD_DP.dp.toPx()
                            if (c.changedToDown() && c.position.y >= kbTop) {
                                val pitch = kb.pitchAt(c.position.x / size.width, c.position.y < kbTop + KEYBOARD_DP.dp.toPx() * 0.62f)
                                if (pitch != null && pitch !in keys.values) { keys[c.id] = pitch; vm.screenKey(pitch, true) }
                                c.consume()
                            } else if (!c.pressed) {
                                keys.remove(c.id)?.let { vm.screenKey(it, false) }
                            }
                        }
                    }
                }
            } finally {
                keys.values.forEach { vm.screenKey(it, false) } // the keyboard changed size under a held finger
            }
        },
    ) {
        @Suppress("UNUSED_EXPRESSION") frame
        val now = System.nanoTime()
        val kbTop = size.height - KEYBOARD_DP.dp.toPx()
        val pxPerNano = kbTop / 4e9f
        for (n in vm.live) {
            if (n.pitch !in kb) continue
            val bottom = kbTop - (n.endNanos?.let { (now - it) * pxPerNano } ?: 0f)
            if (bottom <= 0) continue
            val top = (kbTop - (now - n.startNanos) * pxPerNano).coerceAtLeast(0f)
            val color = if (Pitch.isBlackKey(n.pitch)) PianoColors.RightHandDark else PianoColors.RightHand
            drawRoundRect(color, Offset(kb.keyLeft(n.pitch) * size.width + 1, top), Size(kb.keyWidth(n.pitch) * size.width - 2, (bottom - top).coerceAtLeast(4f)), CornerRadius(6f))
        }
        keyboard(kb, kbTop, vm.pressed, measurer, labelStyle)
        vm.countInBeat()?.let { beat ->
            val t = measurer.measure("$beat", countStyle)
            if (kbTop > t.size.height) drawText(t, topLeft = Offset((size.width - t.size.width) / 2, (kbTop - t.size.height) / 2))
        }
    }
}

private const val KEYBOARD_DP = 120

private fun DrawScope.keyboard(kb: KeyboardLayout, top: Float, pressed: Set<Int>, measurer: TextMeasurer, labelStyle: TextStyle) {
    val w = size.width
    val h = size.height - top
    drawRect(Color.Black, Offset(0f, top), Size(w, h))
    for (p in kb.lowest..kb.highest) if (!Pitch.isBlackKey(p)) {
        val x = kb.keyLeft(p) * w
        val kw = kb.keyWidth(p) * w
        drawRoundRect(if (p in pressed) PianoColors.RightHand else PianoColors.WhiteKey, Offset(x + 1, top + 2), Size(kw - 2, h - 3), CornerRadius(4f))
        if (p % 12 == 0) {
            val t = measurer.measure(Pitch.name(p), labelStyle)
            drawText(t, topLeft = Offset(x + (kw - t.size.width) / 2, top + h - t.size.height - 4))
        }
    }
    for (p in kb.lowest..kb.highest) if (Pitch.isBlackKey(p)) {
        drawRoundRect(if (p in pressed) PianoColors.RightHandDark else PianoColors.BlackKey, Offset(kb.keyLeft(p) * w, top), Size(kb.keyWidth(p) * w, h * 0.62f), CornerRadius(3f))
    }
}
