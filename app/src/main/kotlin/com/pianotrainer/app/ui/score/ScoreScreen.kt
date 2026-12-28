package com.pianotrainer.app.ui.score

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardDoubleArrowDown
import androidx.compose.material.icons.filled.KeyboardDoubleArrowLeft
import androidx.compose.material.icons.filled.KeyboardDoubleArrowRight
import androidx.compose.material.icons.filled.KeyboardDoubleArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pianotrainer.app.ui.components.SongSoundPicker
import com.pianotrainer.app.ui.components.TempoDialog
import com.pianotrainer.app.ui.editor.ArrowBtn
import com.pianotrainer.app.ui.editor.LengthRow
import com.pianotrainer.app.ui.editor.NoteNameField
import com.pianotrainer.app.ui.editor.accentLabel
import com.pianotrainer.app.ui.editor.noteName
import com.pianotrainer.app.ui.editor.rollLabel
import com.pianotrainer.app.ui.record.TIME_SIGNATURES
import com.pianotrainer.app.ui.theme.PianoColors
import com.pianotrainer.model.Hand
import com.pianotrainer.model.Pitch
import com.pianotrainer.transcribe.Clef
import com.pianotrainer.transcribe.LaidScore
import com.pianotrainer.transcribe.LaidSystem
import com.pianotrainer.transcribe.NotePlace
import com.pianotrainer.transcribe.NoteSpot
import com.pianotrainer.transcribe.NoteType
import com.pianotrainer.transcribe.Score
import com.pianotrainer.transcribe.ScoreLayout
import com.pianotrainer.transcribe.TPQ
import com.pianotrainer.transcribe.TranscribeOptions
import com.pianotrainer.transcribe.beatTicks
import com.pianotrainer.transcribe.isCompound
import com.pianotrainer.transcribe.withBeatScaled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

private val PAPER = Color(0xFFFDFCF8)
private val FOLLOW = Color(0x334FC3F7)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScoreScreen(songId: Long, onBack: () -> Unit, onPractice: () -> Unit, vm: ScoreViewModel = viewModel()) {
    LaunchedEffect(songId) { vm.load(songId) }
    val score by vm.score.collectAsStateWithLifecycle()
    val options by vm.options.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val playing by vm.playing.collectAsStateWithLifecycle()
    val canUndo by vm.canUndo.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    var adjusting by rememberSaveable { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var shareMenu by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Int?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    /** Length of the next added note, in quarter-note beats. */
    var newLength by rememberSaveable { mutableStateOf(1.0) }
    val settings by vm.settings.collectAsStateWithLifecycle()
    val canSendToPiano by vm.canSendToPiano.collectAsStateWithLifecycle()
    // Staff space in dp: how big the notes are.
    var space by rememberSaveable { mutableFloatStateOf(6f) }

    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); vm.messageShown() } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(Modifier.clickable(enabled = score != null) { renaming = true }, verticalAlignment = Alignment.CenterVertically) {
                        Text(score?.title ?: "", Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Default.Edit, "Rename", Modifier.size(16.dp))
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = vm::undo, enabled = canUndo) { Icon(Icons.AutoMirrored.Filled.Undo, "Undo") }
                    Box {
                        IconButton(onClick = { shareMenu = true }, enabled = score != null) { Icon(Icons.Default.Share, "Share") }
                        DropdownMenu(shareMenu, { shareMenu = false }) {
                            ExportFormat.entries.forEach { f ->
                                DropdownMenuItem(text = { Text(f.label) }, onClick = { shareMenu = false; vm.export(f) { context.startActivity(it) } })
                            }
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            val s = score
            if (s != null) Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 3.dp) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
                    val id = selected
                    val place = id?.let { s.places[it] }
                    if (adding) AddPanel(newLength, { newLength = it }, id, place, s.fifths < 0, vm)
                    else if (id != null && place != null) NotePanel(id, place, s, vm, onDeleted = { selected = null }, onClose = { selected = null })
                    else if (adjusting) AdjustPanel(s, options, vm.hasClick, vm::change)
                    if (canSendToPiano) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Play on", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        SongSoundPicker(settings.songSound, vm::playOn)
                    }
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        PlayButton("Play", playing == Playing.WRITTEN) { vm.play(Playing.WRITTEN) }
                        PlayButton("As played", playing == Playing.ORIGINAL) { vm.play(Playing.ORIGINAL) }
                        Button(onClick = { vm.stop(); onPractice() }, contentPadding = PaddingValues(horizontal = 14.dp)) { Text("Practice") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(adding, { adding = !adding; adjusting = false; selected = null }, { Text("Add notes") }, leadingIcon = { Icon(Icons.Default.Add, null, Modifier.size(18.dp)) })
                        FilterChip(adjusting, { adjusting = !adjusting; adding = false; selected = null }, { Text("Adjust") }, leadingIcon = { Icon(Icons.Default.Tune, null, Modifier.size(18.dp)) })
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).background(PAPER)) {
            val s = score
            when {
                error != null -> Text(error.orEmpty(), Modifier.align(Alignment.Center).padding(24.dp), color = Color.Black)
                s == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                else -> {
                    Sheet(s, space, selected, vm::currentBar, playing) { sys, x, y ->
                        if (adding) {
                            val ticks = (newLength * TPQ).roundToInt()
                            // Short notes can go on any sixteenth, longer ones on eighths.
                            sys.placeAt(x, y, if (ticks % 12 == 0) 12 else 6)?.let { p -> vm.addNote(p, ticks)?.let { selected = it } }
                        } else {
                            selected = nearest(sys.notes, x, y)?.sourceId
                            selected?.let { id -> s.places[id]?.let { vm.preview(it.pitch) } }
                        }
                    }
                    Row(Modifier.align(Alignment.TopEnd)) {
                        IconButton(onClick = { space = (space - 0.75f).coerceAtLeast(3.75f) }) { Icon(Icons.Default.Remove, "Smaller notes", tint = Color.Gray) }
                        IconButton(onClick = { space = (space + 0.75f).coerceAtMost(10.5f) }) { Icon(Icons.Default.Add, "Bigger notes", tint = Color.Gray) }
                    }
                }
            }
        }
    }

    if (renaming) {
        var text by remember { mutableStateOf(score?.title ?: "") }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Name this piece") },
            text = { OutlinedTextField(text, { text = it.take(80) }, singleLine = true) },
            confirmButton = { TextButton(onClick = { vm.rename(text); renaming = false }, enabled = text.isNotBlank()) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PlayButton(label: String, on: Boolean, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, contentPadding = PaddingValues(start = 8.dp, end = 12.dp)) {
        Icon(if (on) Icons.Default.Stop else Icons.Default.PlayArrow, if (on) "Stop" else null, Modifier.size(20.dp))
        Spacer(Modifier.width(4.dp))
        Text(label)
    }
}

// ---------------------------------------------------------------------- the page

@Composable
private fun Sheet(score: Score, spaceDp: Float, selected: Int?, currentBar: () -> Int?, playing: Playing, onTap: (LaidSystem, Float, Float) -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val px = with(density) { spaceDp.dp.toPx() }
    val tap by rememberUpdatedState(onTap)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val widthPx = constraints.maxWidth
        var laid by remember { mutableStateOf<LaidScore?>(null) }
        LaunchedEffect(score, widthPx, px) {
            laid = withContext(Dispatchers.Default) { ScoreLayout(score, widthPx / px).layOut() }
        }
        val page = laid ?: return@BoxWithConstraints
        // Draw the page at the size it was laid out for, even while a new layout is on its way.
        val scale = widthPx / page.width
        val painter = remember(scale) { ScorePainter(ScorePainter.musicFont(context), scale, page.width) }
        val list = rememberLazyListState()
        val scope = rememberCoroutineScope()
        var bar by remember { mutableStateOf<Int?>(null) }
        LaunchedEffect(playing, page) {
            bar = null
            if (playing == Playing.NONE) return@LaunchedEffect
            var shown = -1
            while (true) {
                bar = currentBar()
                val sys = bar?.let { b -> page.systems.indexOfFirst { s -> s.measures.any { it.index == b } } } ?: -1
                if (sys >= 0 && sys != shown) {
                    shown = sys
                    val visible = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == sys }
                    val fits = visible != null && visible.offset >= 0 && visible.offset + visible.size <= list.layoutInfo.viewportEndOffset
                    if (!fits) scope.launch { list.animateScrollToItem(sys) }
                }
                delay(40)
            }
        }
        LazyColumn(Modifier.fillMaxSize(), state = list) {
            itemsIndexed(page.systems) { i, sys ->
                // The title belongs to the first line of music.
                val top = if (i == 0) 0f else sys.top
                val bottom = page.systems.getOrNull(i + 1)?.top ?: page.height
                val height = with(density) { ((bottom - top) * scale).toDp() }
                Canvas(
                    Modifier.fillMaxWidth().height(height).pointerInput(page, i) {
                        detectTapGestures { p -> tap(sys, p.x / scale, p.y / scale + top) }
                    },
                ) {
                    sys.measures.firstOrNull { it.index == bar }?.let { m ->
                        drawRect(FOLLOW, Offset(m.x * scale, (sys.top - top) * scale), Size(m.width * scale, sys.height * scale))
                    }
                    drawIntoCanvas { c ->
                        if (i == 0) painter.draw(c.nativeCanvas, page.header, top)
                        painter.draw(c.nativeCanvas, sys.marks, top, selected)
                    }
                }
            }
        }
    }
}

/** The note head closest to a tap, if it's close enough to be meant. */
private fun nearest(notes: List<NoteSpot>, x: Float, y: Float): NoteSpot? {
    fun d(n: NoteSpot) = abs(n.x - x) + abs(n.y - y) * 1.3f
    return notes.minByOrNull(::d)?.takeIf { d(it) < 3.5f }
}

// ---------------------------------------------------------------------- panels

/** Everything that can be changed about the selected note. */
@Composable
private fun NotePanel(id: Int, place: NotePlace, score: Score, vm: ScoreViewModel, onDeleted: () -> Unit, onClose: () -> Unit) {
    val flats = score.fifths < 0
    val event = remember(score, id) { score.eventOf(id) }
    fun pitch(p: Int) { if (p in Pitch.A0..Pitch.C8) vm.editNote(id) { it.copy(pitch = p) } }
    Column(Modifier.padding(bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PanelRow {
            Column(Modifier.width(52.dp)) {
                Text(noteName(place.pitch, flats), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Text("beat ${beatOf(score, place.tick)}", style = MaterialTheme.typography.bodySmall, maxLines = 1)
            }
            ArrowBtn(Icons.Default.KeyboardDoubleArrowLeft, "A beat earlier") { vm.moveNote(id, -1, wholeBeat = true) }
            ArrowBtn(Icons.Default.KeyboardArrowLeft, "Slightly earlier") { vm.moveNote(id, -1) }
            ArrowBtn(Icons.Default.KeyboardArrowRight, "Slightly later") { vm.moveNote(id, 1) }
            ArrowBtn(Icons.Default.KeyboardDoubleArrowRight, "A beat later") { vm.moveNote(id, 1, wholeBeat = true) }
            ArrowBtn(Icons.Default.ArrowUpward, "Up a semitone") { pitch(place.pitch + 1) }
            ArrowBtn(Icons.Default.ArrowDownward, "Down a semitone") { pitch(place.pitch - 1) }
            IconButton(onClick = { onDeleted(); vm.change { it.copy(removed = it.removed + id) } }, Modifier.size(40.dp)) {
                Icon(Icons.Default.Delete, "Remove note", tint = PianoColors.Miss)
            }
        }
        // Small crushed notes have no length of their own.
        if (place.ticks > 0) PanelRow {
            LengthRow(place.ticks.toDouble() / TPQ) { beats -> vm.editNote(id) { it.copy(ticks = (beats * TPQ).roundToInt()) } }
        }
        PanelRow {
            TextButton(onClick = {
                val other = if (place.hand == Hand.RIGHT) Hand.LEFT else Hand.RIGHT
                vm.change { it.copy(hands = it.hands + (id to other)) }
            }) { Text(if (place.hand == Hand.RIGHT) "To left hand" else "To right hand") }
            if (event != null) {
                FilterChip(event.accent != null, { vm.nextAccent(id) }, { Text(accentLabel(event.accent)) })
                if (vm.canRoll(id)) FilterChip(event.roll != null, { vm.nextRoll(id) }, { Text(rollLabel(event.roll)) })
            }
            TextButton(onClick = onClose) { Text("Done") }
            ArrowBtn(Icons.Default.KeyboardDoubleArrowUp, "Up an octave") { pitch(place.pitch + 12) }
            ArrowBtn(Icons.Default.KeyboardDoubleArrowDown, "Down an octave") { pitch(place.pitch - 12) }
            NoteNameField("F#4", "Set", flats, ::pitch)
        }
    }
}

/** The beat of its bar that [tick] falls on, counted from 1. */
private fun beatOf(score: Score, tick: Int): String {
    val start = score.measures.lastOrNull { it.start <= tick }?.start ?: 0
    return "%.2f".format((tick - start).toDouble() / score.timeSignature.beatTicks + 1).trimEnd('0').trimEnd('.', ',')
}

/** Shown while taps on the staff add notes. The last one can be put right straight away. */
@Composable
private fun AddPanel(length: Double, onLength: (Double) -> Unit, last: Int?, place: NotePlace?, flats: Boolean, vm: ScoreViewModel) {
    Column(Modifier.padding(bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PanelRow {
            if (last != null && place != null) {
                Text("Added ${noteName(place.pitch, flats)}", Modifier.width(92.dp), style = MaterialTheme.typography.titleSmall)
                ArrowBtn(Icons.Default.ArrowUpward, "Up a semitone") { if (place.pitch < Pitch.C8) vm.editNote(last) { it.copy(pitch = place.pitch + 1) } }
                ArrowBtn(Icons.Default.ArrowDownward, "Down a semitone") { if (place.pitch > Pitch.A0) vm.editNote(last) { it.copy(pitch = place.pitch - 1) } }
                ArrowBtn(Icons.Default.KeyboardArrowLeft, "Earlier") { vm.moveNote(last, -1) }
                ArrowBtn(Icons.Default.KeyboardArrowRight, "Later") { vm.moveNote(last, 1) }
            } else Text("Pick a length, then tap the staff where the note goes.", Modifier.height(40.dp), style = MaterialTheme.typography.bodyMedium)
        }
        PanelRow { LengthRow(length, onLength) }
    }
}

@Composable
private fun PanelRow(content: @Composable RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp), content = content,
)

@Composable
private fun AdjustPanel(score: Score, o: TranscribeOptions, hasClick: Boolean, change: ((TranscribeOptions) -> TranscribeOptions) -> Unit) {
    Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()).padding(bottom = 6.dp)) {
        val beat = if (score.timeSignature.isCompound) 1.5 else 1.0 // quarter notes in what's counted as a beat
        var typing by remember { mutableStateOf(false) }
        Setting("Tempo") {
            OutlinedButton(onClick = { typing = true }, contentPadding = PaddingValues(horizontal = 14.dp)) {
                Text("${if (beat > 1) "♩." else "♩"} = ${(score.quarterBpm / beat).roundToInt()}")
            }
            if (o.markedBpm != null) Chip("As played (${(score.playedBpm / beat).roundToInt()})", false) { change { it.copy(markedBpm = null) } }
            if (!hasClick) {
                Chip("Half", false) { change { it.withBeatScaled(0.5, score.playedBpm) } }
                Chip("Double", false) { change { it.withBeatScaled(2.0, score.playedBpm) } }
            }
        }
        if (typing) TempoDialog(
            (score.quarterBpm / beat).roundToInt(), 20..300,
            "Sets how fast the written music plays; the notes stay the same. " +
                (if (hasClick) "" else "If every note looks twice too long or too short, use Half or Double instead."),
            { typing = false },
        ) { bpm -> typing = false; change { it.copy(markedBpm = bpm * beat) } }
        Setting("Upper staff") {
            Chip("As it sounds", !o.ottava) { change { it.copy(ottava = false) } }
            Chip("8va (written an octave lower)", o.ottava) { change { it.copy(ottava = true) } }
        }
        Setting("Lower staff") {
            listOf(Clef.BASS to "Bass clef", Clef.TREBLE to "Treble clef", Clef.TREBLE_8VB to "Treble, 8 lower").forEach { (c, label) ->
                Chip(label, o.lowerClef == c) { change { it.copy(lowerClef = c) } }
            }
        }
        Setting("Time") {
            TIME_SIGNATURES.forEach { ts -> Chip("$ts", score.timeSignature == ts) { change { it.copy(timeSignature = ts, barShift = 0) } } }
        }
        Setting("Bar lines") {
            Chip("◀ Earlier", false) { change { it.copy(barShift = it.barShift - 1) } }
            Chip("Later ▶", false) { change { it.copy(barShift = it.barShift + 1) } }
        }
        Setting("Key") {
            IconButton(onClick = { change { it.copy(fifths = (score.fifths - 1).coerceAtLeast(-6)) } }) { Icon(Icons.Default.Remove, "More flats") }
            Text(keyName(score.fifths), Modifier.widthIn(min = 100.dp), textAlign = TextAlign.Center)
            IconButton(onClick = { change { it.copy(fifths = (score.fifths + 1).coerceAtMost(6)) } }) { Icon(Icons.Default.Add, "More sharps") }
        }
        Setting("Shortest") {
            listOf(NoteType.EIGHTH to "1/8", NoteType.SIXTEENTH to "1/16", NoteType.THIRTY_SECOND to "1/32").forEach { (t, label) ->
                Chip(label, o.finest == t) { change { it.copy(finest = t) } }
            }
            Chip("Triplets", o.triplets) { change { it.copy(triplets = !it.triplets) } }
        }
        Setting("Find") {
            Chip("Accents", o.findAccents) { change { it.copy(findAccents = !it.findAccents) } }
            Chip("Rolled chords", o.findRolls) { change { it.copy(findRolls = !it.findRolls) } }
        }
        Setting("Hands") {
            val at = o.splitAt
            Chip("Auto", at == null) { change { it.copy(splitAt = null) } }
            Chip(if (at == null) "Split at a key" else "Split at ${Pitch.name(at)}", at != null) { change { it.copy(splitAt = it.splitAt ?: Pitch.C4) } }
            if (at != null) {
                IconButton(onClick = { change { it.copy(splitAt = (at - 1).coerceAtLeast(Pitch.A0)) } }) { Icon(Icons.Default.Remove, "Lower") }
                IconButton(onClick = { change { it.copy(splitAt = (at + 1).coerceAtMost(Pitch.C8)) } }) { Icon(Icons.Default.Add, "Higher") }
            }
        }
    }
}

@Composable
private fun Setting(label: String, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, Modifier.width(72.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

@Composable
private fun Chip(label: String, on: Boolean, onClick: () -> Unit) = FilterChip(on, onClick, { Text(label) })

/** The major and minor key sharing a signature. */
private fun keyName(fifths: Int): String {
    val major = listOf("G♭", "D♭", "A♭", "E♭", "B♭", "F", "C", "G", "D", "A", "E", "B", "F♯")[fifths + 6]
    val minor = listOf("E♭", "B♭", "F", "C", "G", "D", "A", "E", "B", "F♯", "C♯", "G♯", "D♯")[fifths + 6]
    return "$major / ${minor}m"
}
