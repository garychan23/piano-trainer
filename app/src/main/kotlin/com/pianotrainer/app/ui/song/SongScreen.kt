package com.pianotrainer.app.ui.song

import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Piano
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Switch
import com.pianotrainer.playback.Player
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
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import com.pianotrainer.app.data.SongSound
import com.pianotrainer.app.ui.components.SongSoundPicker
import com.pianotrainer.app.ui.components.TempoDialog
import com.pianotrainer.game.Timeline
import com.pianotrainer.game.SongSummary
import com.pianotrainer.importer.MusicXmlParser
import com.pianotrainer.input.InputState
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
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

@Composable
fun SongScreen(songId: Long, onBack: () -> Unit, onOpenSettings: () -> Unit, vm: SongViewModel = viewModel()) {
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
            is SongUiState.Ready -> ReadyContent(s, vm, onBack, onOpenSettings)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReadyContent(s: SongUiState.Ready, vm: SongViewModel, onBack: () -> Unit, onOpenSettings: () -> Unit) {
    val player = s.player
    val timeline = s.timeline
    val transport by player.state.collectAsState()
    val mode by vm.mode.collectAsStateWithLifecycle()
    val playHands by vm.playHands.collectAsStateWithLifecycle()
    val session by vm.session.collectAsStateWithLifecycle()
    val summary by vm.summary.collectAsStateWithLifecycle()
    val midiState by vm.midiState.collectAsStateWithLifecycle()
    var showLoopDialog by remember { mutableStateOf(false) }
    var showOptions by remember { mutableStateOf(false) }
    var showTempo by remember { mutableStateOf(false) }
    val writtenTempo = remember(timeline) { writtenTempo(timeline) }
    val settings by vm.settings.collectAsStateWithLifecycle()
    val canSendToPiano by vm.canSendToPiano.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { vm.ensureLoaded() }

    // Game frame loop: expire missed notes in step with the display.
    LaunchedEffect(session) {
        val sess = session ?: return@LaunchedEffect
        while (true) withFrameNanos { sess.onFrame() }
    }

    // Low-rate UI clock for the seek bar, bar counter and end-of-song detection.
    var positionMs by remember { mutableDoubleStateOf(0.0) }
    var seeking by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(player) {
        var wasPlaying = false
        while (true) {
            positionMs = player.positionMs()
            vm.notePosition(positionMs)
            player.syncPlayingFlag()
            val playing = player.isPlayingNow()
            if (wasPlaying && !playing && positionMs >= timeline.lengthMs) vm.onSongFinished()
            wasPlaying = playing
            delay(100)
        }
    }
    val measureCount = timeline.song.measures.size
    val currentMeasure = timeline.measureIndexAt(positionMs.coerceAtLeast(0.0))

    Column(Modifier.fillMaxSize()) {
        // ---- Control bar
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp).height(52.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            IconButton(onClick = { player.pause(); onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text(s.title, Modifier.widthIn(max = 130.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(4.dp))
            SingleChoiceSegmentedButtonRow {
                SegmentedButton(mode == Mode.LISTEN, { vm.setMode(Mode.LISTEN) }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Listen") }
                SegmentedButton(mode == Mode.PLAY, { vm.setMode(Mode.PLAY) }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Play") }
            }
            if (mode == Mode.PLAY) {
                FilledIconButton(onClick = { if (session == null) vm.startGame() else player.togglePlay() }) {
                    Icon(if (transport.playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (transport.playing) "Pause" else "Start")
                }
                IconButton(onClick = { vm.startGame() }) { Icon(Icons.Default.Replay, "Start over") }
            } else {
                IconButton(onClick = { player.restart() }) { Icon(Icons.Default.SkipPrevious, "Restart") }
                FilledIconButton(onClick = { player.togglePlay() }) {
                    Icon(if (transport.playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (transport.playing) "Pause" else "Play")
                }
            }
            Column(
                Modifier.width(56.dp).clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Type a tempo") { showTempo = true }.padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("${beatSign(timeline)}=${(writtenTempo * transport.speed).roundToInt()}", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                Text("${(transport.speed * 100).roundToInt()}%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            var speedDrag by remember { mutableFloatStateOf(transport.speed) }
            LaunchedEffect(transport.speed) { speedDrag = transport.speed }
            Slider(
                value = speedDrag,
                onValueChange = { speedDrag = (it * 20).roundToInt() / 20f; player.setSpeed(speedDrag) }, // 5 % steps
                valueRange = Player.MIN_SPEED..Player.MAX_SPEED,
                modifier = Modifier.width(120.dp),
            )
            Spacer(Modifier.weight(1f))
            if (mode == Mode.PLAY) {
                Text("You play", style = MaterialTheme.typography.labelSmall)
                FilterChip(selected = Hand.RIGHT in playHands, onClick = { vm.togglePlayHand(Hand.RIGHT) }, label = { Text("R") })
                FilterChip(selected = Hand.LEFT in playHands, onClick = { vm.togglePlayHand(Hand.LEFT) }, label = { Text("L") })
            } else {
                FilterChip(selected = !transport.mutedRight, onClick = { player.setMuted(Hand.RIGHT, !transport.mutedRight) }, label = { Text("Right") })
                FilterChip(selected = !transport.mutedLeft, onClick = { player.setMuted(Hand.LEFT, !transport.mutedLeft) }, label = { Text("Left") })
            }
            IconToggleButton(checked = transport.metronome, onCheckedChange = { player.setMetronome(it) }) {
                Icon(Icons.Default.Timer, "Metronome", tint = if (transport.metronome) PianoColors.LeftHand else MaterialTheme.colorScheme.onSurface)
            }
            IconToggleButton(checked = transport.loop != null, onCheckedChange = { showLoopDialog = true }) {
                Icon(Icons.Default.Repeat, "Loop", tint = if (transport.loop != null) PianoColors.RightHand else MaterialTheme.colorScheme.onSurface)
            }
            IconButton(onClick = { showOptions = true }) {
                Icon(Icons.Default.Tune, "Practice options", tint = if (settings.waitMode || (settings.soundOnPiano && canSendToPiano)) PianoColors.RightHand else MaterialTheme.colorScheme.onSurface)
            }
            IconButton(onClick = { player.pause(); onOpenSettings() }) {
                Icon(
                    Icons.Default.Piano, "Piano connection",
                    tint = when (midiState) {
                        is InputState.Connected -> PianoColors.Perfect
                        is InputState.Connecting -> PianoColors.Good
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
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

        Box(Modifier.fillMaxWidth().weight(1f)) {
            FallingNotesView(timeline, s.keyboard, player, Modifier.fillMaxSize(), session = session)
            if (mode == Mode.PLAY) GameHud(
                session, midiState, player, settings.waitMode,
                accompaniment = accompanimentLabel(playHands, settings.guideMyPart && !settings.waitMode, if (canSendToPiano) settings.songSound else SongSound.PHONE),
                onOpenSettings, Modifier.align(Alignment.TopEnd).padding(12.dp))
        }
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
                    vm.onLoopChanged()
                    showLoopDialog = false
                }) { Text("Loop") }
            },
            dismissButton = {
                TextButton(onClick = { player.setLoop(null); showLoopDialog = false }) { Text(if (transport.loop != null) "Stop looping" else "Cancel") }
            },
        )
    }

    summary?.let { SummaryDialog(it, vm.summaryWasWaitMode, onPlayAgain = { vm.startGame() }, onClose = { vm.dismissSummary() }) }

    if (showTempo) TempoDialog(
        current = (writtenTempo * transport.speed).roundToInt(),
        range = ceil(writtenTempo * Player.MIN_SPEED).toInt()..floor(writtenTempo * Player.MAX_SPEED).toInt(),
        note = "The song starts at ${writtenTempo.roundToInt()} as written. Tempo changes along the way keep their proportion.",
        onDismiss = { showTempo = false },
    ) { bpm -> player.setSpeed((bpm / writtenTempo).toFloat()); showTempo = false }

    if (showOptions) {
        AlertDialog(
            onDismissRequest = { showOptions = false },
            title = { Text("Practice options") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    OptionRow("Wait mode", "In Play, the song holds at each note until you play it.", settings.waitMode) { on ->
                        vm.updateSettings { it.copy(waitMode = on) }
                    }
                    OptionRow("Count-in", "One bar of clicks before the song starts in Play.", settings.countIn) { on ->
                        vm.updateSettings { it.copy(countIn = on) }
                    }
                    Text("Play the song on", fontWeight = FontWeight.SemiBold)
                    if (!canSendToPiano) Text(
                        "This applies when a piano is connected. Until then the phone plays.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SongSoundPicker(settings.songSound) { s -> vm.updateSettings { it.copy(songSound = s) } }
                    OptionRow(
                        "Play my part too",
                        "In Play, also sound the hand or hands you're playing, softly on the piano. Not used in wait mode.",
                        settings.guideMyPart,
                    ) { on -> vm.updateSettings { it.copy(guideMyPart = on) } }
                }
            },
            confirmButton = { TextButton(onClick = { showOptions = false }) { Text("Done") } },
        )
    }
}

@Composable
private fun OptionRow(title: String, detail: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

/** What sounds besides your own playing in Play, or null when nothing does. */
private fun accompanimentLabel(playHands: Set<Hand>, guide: Boolean, sound: SongSound): String? {
    val part = when {
        guide -> "both hands"
        playHands == setOf(Hand.RIGHT) -> "the left hand"
        playHands == setOf(Hand.LEFT) -> "the right hand"
        else -> return null
    }
    return when (sound) {
        SongSound.PHONE -> "Phone plays $part"
        SongSound.PIANO -> "Piano plays $part"
        SongSound.BOTH -> "Phone and piano play $part"
    }
}

private fun isCompound(t: Timeline) = t.song.measures.firstOrNull()?.timeSignature?.let { it.denominator == 8 && it.numerator % 3 == 0 && it.numerator > 3 } == true

/** The note that gets one beat: a dotted quarter in 6/8 or 12/8. */
private fun beatSign(t: Timeline) = if (isCompound(t)) "♩." else "♩"

/** The song's starting tempo in beats per minute, as a metronome counts them. */
private fun writtenTempo(t: Timeline): Double = t.song.tempoMap.bpmAt(0.0) / if (isCompound(t)) 1.5 else 1.0

@Composable
private fun GameHud(session: GameSession?, midiState: InputState, player: Player, waitMode: Boolean, accompaniment: String?, onOpenSettings: () -> Unit, modifier: Modifier) {
    Column(modifier.background(Color(0xAA000000), RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 8.dp), horizontalAlignment = Alignment.End) {
        if (midiState !is InputState.Connected) {
            Text(
                when (midiState) {
                    is InputState.Connecting -> "Connecting to ${midiState.name}…"
                    is InputState.Failed -> midiState.reason
                    else -> "Piano not connected"
                },
                color = PianoColors.Good, style = MaterialTheme.typography.labelMedium,
            )
            TextButton(onClick = onOpenSettings) { Text("Connect piano") }
        }
        accompaniment?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
        if (waitMode) Text("Wait mode", style = MaterialTheme.typography.labelSmall, color = PianoColors.RightHand)
        if (session == null) {
            Text("Press ▶ to start", style = MaterialTheme.typography.labelLarge)
        } else {
            if (waitMode) {
                var waiting by remember { mutableStateOf(false) }
                LaunchedEffect(player) { while (true) { waiting = player.isWaiting(); delay(100) } }
                if (waiting) Text("Your turn: play the lit keys", color = PianoColors.Good, style = MaterialTheme.typography.labelMedium)
            }
            val stats by session.stats.collectAsStateWithLifecycle()
            Text("${stats.accuracy.roundToInt()}%", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text("Combo ${stats.combo}", style = MaterialTheme.typography.labelLarge, color = if (stats.combo >= 10) PianoColors.Perfect else Color.White)
            Text("${stats.perfect} perfect · ${stats.good} good · ${stats.miss} miss", style = MaterialTheme.typography.labelSmall)
            if (stats.extra > 0) Text("${stats.extra} extra", style = MaterialTheme.typography.labelSmall, color = PianoColors.Miss)
        }
    }
}

@Composable
private fun SummaryDialog(summary: SongSummary, waitMode: Boolean, onPlayAgain: () -> Unit, onClose: () -> Unit) {
    val st = summary.stats
    AlertDialog(
        onDismissRequest = onClose,
        title = {
            Text(
                if (waitMode) {
                    val total = st.judged + st.extra
                    "${if (total == 0) 100 else (st.judged * 100 / total)}% right notes"
                } else "${st.accuracy.roundToInt()}% accuracy",
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (waitMode) {
                    Text("Wait mode: you played all ${st.judged} notes with ${st.extra} wrong key${if (st.extra == 1) "" else "s"} along the way. Timing isn't scored in wait mode, and it doesn't set a best score.")
                } else {
                    Text("${st.perfect} perfect, ${st.good} good, ${st.miss} missed of ${st.totalNotes} notes. Best combo ${st.maxCombo}.")
                    if (st.extra > 0) Text("${st.extra} extra or wrong notes.")
                }
                if (!waitMode) summary.meanOffsetMs?.let { m ->
                    val spread = summary.offsetStdDevMs?.roundToInt() ?: 0
                    Text(
                        when {
                            m < -15 -> "Timing: you tended to rush, ${(-m).roundToInt()} ms early on average (spread ±$spread ms)."
                            m > 15 -> "Timing: you tended to drag, ${m.roundToInt()} ms late on average (spread ±$spread ms)."
                            else -> "Timing: right on the beat on average (spread ±$spread ms)."
                        },
                    )
                }
                if (summary.hardestMeasures.isNotEmpty()) {
                    Text("Hardest bars", fontWeight = FontWeight.SemiBold)
                    summary.hardestMeasures.forEach { m ->
                        val parts = listOfNotNull(
                            m.misses.takeIf { it > 0 }?.let { "$it missed" },
                            m.goods.takeIf { it > 0 }?.let { "$it slightly off" },
                            m.extras.takeIf { it > 0 }?.let { "$it extra" },
                        )
                        Text("Bar ${m.number}: ${parts.joinToString(", ")}")
                    }
                }
                summary.dynamics?.let { d ->
                    Text("Dynamics", fontWeight = FontWeight.SemiBold)
                    val diff = d.meanPlayed - d.meanExpected
                    Text(
                        when {
                            diff > 10 -> "Overall you played louder than marked (velocity ${d.meanPlayed.roundToInt()} vs ${d.meanExpected.roundToInt()})."
                            diff < -10 -> "Overall you played softer than marked (velocity ${d.meanPlayed.roundToInt()} vs ${d.meanExpected.roundToInt()})."
                            else -> "Overall loudness matched the markings (velocity ${d.meanPlayed.roundToInt()})."
                        },
                    )
                    d.correlation?.let { c ->
                        Text(
                            when {
                                c > 0.5 -> "Your louds and softs followed the markings well."
                                c > 0.2 -> "Your louds and softs partly followed the markings."
                                else -> "The contrast between loud and soft passages didn't come through yet."
                            },
                        )
                    }
                    if (d.byLevel.size > 1) {
                        val names = MusicXmlParser.DYNAMIC_VELOCITY.entries.groupBy({ it.value }, { it.key })
                        d.byLevel.forEach { (level, played) ->
                            val name = names[level]?.firstOrNull() ?: "velocity $level"
                            Text("  $name → you played ${played.roundToInt()}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onPlayAgain) { Text("Play again") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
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
