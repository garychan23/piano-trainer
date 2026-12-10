package com.pianotrainer.app.ui.song

import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pianotrainer.app.ui.theme.PianoColors
import com.pianotrainer.model.Hand
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
fun SongScreen(songId: Long, onBack: () -> Unit, vm: SongViewModel = viewModel()) {
    LaunchedEffect(songId) { vm.load(songId) }
    GameScreenWindowSetup()
    val ui by vm.ui.collectAsStateWithLifecycle()

    Box(Modifier.fillMaxSize().background(PianoColors.Background)) {
        when (val s = ui) {
            SongUiState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            is SongUiState.Error -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Couldn't open this song", style = MaterialTheme.typography.titleMedium)
                Text(s.message, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = onBack) { Text("Back") }
            }
            is SongUiState.Ready -> ReadyContent(s, vm, onBack)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReadyContent(s: SongUiState.Ready, vm: SongViewModel, onBack: () -> Unit) {
    val player = s.player
    val timeline = s.timeline
    val transport by player.state.collectAsState()
    var showLoopDialog by remember { mutableStateOf(false) }

    // Low-rate UI clock for the seek bar and bar counter (the notes themselves are drawn per frame).
    var positionMs by remember { mutableDoubleStateOf(0.0) }
    var seeking by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(player) {
        while (true) {
            positionMs = player.positionMs()
            vm.notePosition(positionMs)
            player.syncPlayingFlag()
            delay(100)
        }
    }
    val measureCount = timeline.song.measures.size
    val currentMeasure = timeline.measureIndexAt(positionMs)

    Column(Modifier.fillMaxSize()) {
        // ---- Control bar
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp).height(52.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            IconButton(onClick = { player.pause(); onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text(
                s.title, Modifier.widthIn(max = 180.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.width(6.dp))
            IconButton(onClick = { player.restart() }) { Icon(Icons.Default.SkipPrevious, "Restart") }
            FilledIconButton(onClick = { player.togglePlay() }) {
                Icon(if (transport.playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (transport.playing) "Pause" else "Play")
            }
            Spacer(Modifier.width(8.dp))
            Text("Tempo ${(transport.speed * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(78.dp))
            var speedDrag by remember { mutableFloatStateOf(transport.speed) }
            LaunchedEffect(transport.speed) { speedDrag = transport.speed }
            Slider(
                value = speedDrag,
                onValueChange = { speedDrag = (it * 20).roundToInt() / 20f; player.setSpeed(speedDrag) }, // 5 % steps
                valueRange = 0.25f..1.5f,
                modifier = Modifier.width(150.dp),
            )
            Spacer(Modifier.weight(1f))
            FilterChip(
                selected = !transport.mutedRight, onClick = { player.setMuted(Hand.RIGHT, !transport.mutedRight) },
                label = { Text("Right") },
            )
            FilterChip(
                selected = !transport.mutedLeft, onClick = { player.setMuted(Hand.LEFT, !transport.mutedLeft) },
                label = { Text("Left") },
            )
            IconToggleButton(checked = transport.metronome, onCheckedChange = { player.setMetronome(it) }) {
                Icon(Icons.Default.Timer, "Metronome", tint = if (transport.metronome) PianoColors.LeftHand else MaterialTheme.colorScheme.onSurface)
            }
            IconToggleButton(checked = transport.loop != null, onCheckedChange = { showLoopDialog = true }) {
                Icon(Icons.Default.Repeat, "Loop", tint = if (transport.loop != null) PianoColors.RightHand else MaterialTheme.colorScheme.onSurface)
            }
        }

        // ---- Seek bar
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(28.dp), verticalAlignment = Alignment.CenterVertically) {
            val loopText = transport.loop?.let { "  ·  loop ${it.first + 1}–${it.last + 1}" } ?: ""
            Text("Bar ${currentMeasure + 1}/$measureCount$loopText", style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(150.dp))
            Slider(
                value = seeking ?: (positionMs / timeline.lengthMs).toFloat().coerceIn(0f, 1f),
                onValueChange = { seeking = it },
                onValueChangeFinished = {
                    seeking?.let { f ->
                        // Snap to the start of the measure for a clean restart point.
                        val m = timeline.measureIndexAt(f * timeline.lengthMs)
                        player.seek(timeline.measureStartMs.getOrElse(m) { 0.0 })
                    }
                    seeking = null
                },
                colors = SliderDefaults.colors(thumbColor = PianoColors.RightHand),
                modifier = Modifier.weight(1f),
            )
        }

        FallingNotesView(timeline, s.keyboard, player, Modifier.fillMaxWidth().weight(1f))
    }

    if (showLoopDialog) {
        val initial = transport.loop ?: currentMeasure..(currentMeasure + 3).coerceAtMost(measureCount - 1)
        var range by remember { mutableStateOf(initial.first.toFloat()..initial.last.toFloat()) }
        AlertDialog(
            onDismissRequest = { showLoopDialog = false },
            title = { Text("Loop bars ${range.start.roundToInt() + 1}–${range.endInclusive.roundToInt() + 1}") },
            text = {
                if (measureCount > 1) {
                    RangeSlider(
                        value = range,
                        onValueChange = { range = it },
                        valueRange = 0f..(measureCount - 1).toFloat(),
                        steps = (measureCount - 2).coerceAtLeast(0),
                    )
                } else Text("This song only has one bar.")
            },
            confirmButton = {
                TextButton(onClick = {
                    player.setLoop(range.start.roundToInt()..range.endInclusive.roundToInt())
                    showLoopDialog = false
                }) { Text("Loop") }
            },
            dismissButton = {
                TextButton(onClick = { player.setLoop(null); showLoopDialog = false }) { Text(if (transport.loop != null) "Stop looping" else "Cancel") }
            },
        )
    }
}

/** Landscape, full screen and screen-on while the game screen is visible. */
@Composable
private fun GameScreenWindowSetup() {
    val activity = LocalContext.current as? Activity ?: return
    DisposableEffect(activity) {
        val window = activity.window
        val previous = activity.requestedOrientation
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val insets = WindowCompat.getInsetsController(window, window.decorView)
        insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insets.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            insets.show(WindowInsetsCompat.Type.systemBars())
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity.requestedOrientation = previous
        }
    }
}
