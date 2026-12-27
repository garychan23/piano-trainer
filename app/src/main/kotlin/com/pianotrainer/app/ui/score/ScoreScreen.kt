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
import androidx.compose.material.icons.filled.Edit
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
import com.pianotrainer.app.ui.record.TIME_SIGNATURES
import com.pianotrainer.model.Hand
import com.pianotrainer.model.Pitch
import com.pianotrainer.transcribe.LaidScore
import com.pianotrainer.transcribe.NoteSpot
import com.pianotrainer.transcribe.NoteType
import com.pianotrainer.transcribe.Score
import com.pianotrainer.transcribe.ScoreLayout
import com.pianotrainer.transcribe.TranscribeOptions
import com.pianotrainer.transcribe.isCompound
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
                    IconButton(onClick = { vm.undo(); selected = null }, enabled = canUndo) { Icon(Icons.AutoMirrored.Filled.Undo, "Undo") }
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
                    val note = remember(s, id) { id?.let { s.noteOf(it) } }
                    if (id != null && note != null) NotePanel(
                        name = Pitch.name(note.first), hand = note.second,
                        onOtherHand = { vm.change { it.copy(hands = it.hands + (id to if (note.second == Hand.RIGHT) Hand.LEFT else Hand.RIGHT)) } },
                        onDelete = { selected = null; vm.change { it.copy(removed = it.removed + id) } },
                        onClose = { selected = null },
                    ) else if (adjusting) AdjustPanel(s, options, vm.hasClick, vm::change)
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        PlayButton("Play", playing == Playing.WRITTEN) { vm.play(Playing.WRITTEN) }
                        PlayButton("As played", playing == Playing.ORIGINAL) { vm.play(Playing.ORIGINAL) }
                        FilterChip(adjusting, { adjusting = !adjusting; selected = null }, { Text("Adjust") }, leadingIcon = { Icon(Icons.Default.Tune, null, Modifier.size(18.dp)) })
                        Button(onClick = { vm.stop(); onPractice() }, contentPadding = PaddingValues(horizontal = 14.dp)) { Text("Practice") }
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
                    Sheet(s, space, selected, vm::currentBar, playing) { selected = it }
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

/** Pitch and staff of the note that came from recorded note [id], if it's on the page. */
private fun Score.noteOf(id: Int): Pair<Int, Hand>? {
    for (m in measures) m.staves.forEachIndexed { staff, lines ->
        for (l in lines) for (e in l.events) for (n in e.notes + e.graces) if (n.sourceId == id) return n.pitch to Hand.entries[staff]
    }
    return null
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
private fun Sheet(score: Score, spaceDp: Float, selected: Int?, currentBar: () -> Int?, playing: Playing, onSelect: (Int?) -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val px = with(density) { spaceDp.dp.toPx() }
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
                        detectTapGestures { p -> onSelect(nearest(sys.notes, p.x / scale, p.y / scale + top)?.sourceId) }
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

@Composable
private fun NotePanel(name: String, hand: Hand, onOtherHand: () -> Unit, onDelete: () -> Unit, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.widthIn(min = 44.dp), style = MaterialTheme.typography.titleMedium)
        TextButton(onClick = onOtherHand) { Text(if (hand == Hand.RIGHT) "Move to left hand" else "Move to right hand") }
        TextButton(onClick = onDelete) { Text("Delete") }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onClose) { Text("Done") }
    }
}

@Composable
private fun AdjustPanel(score: Score, o: TranscribeOptions, hasClick: Boolean, change: ((TranscribeOptions) -> TranscribeOptions) -> Unit) {
    Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()).padding(bottom = 6.dp)) {
        if (!hasClick) Setting("Tempo") {
            Text("${(if (score.timeSignature.isCompound) score.quarterBpm / 1.5 else score.quarterBpm).roundToInt()}", Modifier.widthIn(min = 36.dp))
            Chip("Half", false) { change { it.copy(quarterBpm = (score.quarterBpm / 2).coerceAtLeast(20.0)) } }
            Chip("Double", false) { change { it.copy(quarterBpm = (score.quarterBpm * 2).coerceAtMost(400.0)) } }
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
