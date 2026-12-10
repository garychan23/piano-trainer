package com.pianotrainer.app.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pianotrainer.app.ui.theme.PianoColors
import com.pianotrainer.model.EditedNote
import com.pianotrainer.model.Hand
import com.pianotrainer.model.Pitch
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/** Note lengths offered in the editor, in quarter-note beats. */
private val LENGTHS = listOf(0.25 to "1/16", 0.5 to "1/8", 1.0 to "1/4", 2.0 to "1/2", 4.0 to "1")
private const val GRID = 0.25

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(songId: Long, onBack: () -> Unit, vm: EditorViewModel = viewModel()) {
    LaunchedEffect(songId) { vm.load(songId) }
    val state by vm.state.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val crop by vm.crop.collectAsStateWithLifecycle()
    val playing by vm.playing.collectAsStateWithLifecycle()
    val looping by vm.looping.collectAsStateWithLifecycle()
    var addMode by remember { mutableStateOf(false) }
    var newLength by remember { mutableStateOf(1.0) }
    var tempoDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(state?.title ?: "Correct score", maxLines = 1, style = MaterialTheme.typography.titleMedium)
                        state?.let {
                            Text(
                                if (it.toCheck > 0) "${it.toCheck} bar${if (it.toCheck == 1) "" else "s"} left to check · changes save automatically"
                                else "All flagged bars checked · changes save automatically",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                navigationIcon = { IconButton(onClick = { vm.stopPlayback(); onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    state?.let { s ->
                        TextButton(onClick = { tempoDialog = true }) { Text("♩ = ${s.bpm.roundToInt()}") }
                        IconButton(onClick = vm::undo, enabled = s.canUndo) { Icon(Icons.AutoMirrored.Filled.Undo, "Undo") }
                    }
                },
            )
        },
    ) { padding ->
        val s = state
        when {
            error != null -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { Text(error!!) }
            s == null -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> Column(Modifier.fillMaxSize().padding(padding)) {
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    // ---------------- original scan
                    Column(Modifier.weight(1f).fillMaxHeight().padding(8.dp)) {
                        ScanView(crop, Modifier.weight(1f).fillMaxWidth())
                        MeasureInfo(s)
                    }
                    // ---------------- recognised notes
                    Column(Modifier.weight(1.15f).fillMaxHeight().padding(8.dp)) {
                        PianoRoll(
                            notes = s.notes,
                            lengthBeats = s.measure?.durationBeats ?: 4.0,
                            selected = s.selected,
                            flats = (s.measure?.keySignature?.fifths ?: 0) < 0,
                            onTapNote = { vm.select(it) },
                            onTapEmpty = { pitch, beat, hand ->
                                if (addMode) vm.addNote(pitch, beat, newLength.coerceAtMost((s.measure?.durationBeats ?: 4.0) - beat), hand)
                                else vm.select(null)
                            },
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        )
                        NoteTools(
                            s, addMode, newLength,
                            onAddMode = { addMode = it; if (it) vm.select(null) },
                            onNewLength = { newLength = it },
                            vm = vm,
                        )
                    }
                }
                MeasureStrip(s, onPick = vm::goTo)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    IconButton(onClick = vm::previous, enabled = s.current > 0) { Icon(Icons.Default.ChevronLeft, "Previous bar") }
                    Text("Bar ${s.box?.number ?: (s.current + 1)}", fontWeight = FontWeight.SemiBold)
                    IconButton(onClick = vm::next, enabled = s.current < s.measureCount - 1) { Icon(Icons.Default.ChevronRight, "Next bar") }
                    OutlinedButton(onClick = { vm.nextToCheck(false) }, enabled = s.toCheck > 0) { Text("◀ To check") }
                    OutlinedButton(onClick = { vm.nextToCheck(true) }, enabled = s.toCheck > 0) {
                        Icon(Icons.Default.Warning, null, Modifier.size(16.dp), tint = PianoColors.Good)
                        Spacer(Modifier.width(4.dp)); Text("To check ▶")
                    }
                    Spacer(Modifier.weight(1f))
                    IconToggleButton(checked = looping, onCheckedChange = { vm.toggleLoop() }) {
                        Icon(Icons.Default.Loop, "Loop this bar", tint = if (looping) PianoColors.RightHand else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    FilledTonalButton(onClick = { if (playing) vm.stopPlayback() else vm.playMeasure() }) {
                        Icon(if (playing) Icons.Default.Stop else Icons.Default.PlayArrow, null)
                        Spacer(Modifier.width(4.dp)); Text(if (playing) "Stop" else "Play bar")
                    }
                    Button(
                        onClick = vm::acceptAndNext,
                        colors = ButtonDefaults.buttonColors(containerColor = PianoColors.Perfect),
                    ) {
                        Icon(Icons.Default.Check, null); Spacer(Modifier.width(4.dp)); Text("Looks right")
                    }
                }
            }
        }
    }

    if (tempoDialog) state?.let { s ->
        var text by remember { mutableStateOf(s.bpm.roundToInt().toString()) }
        AlertDialog(
            onDismissRequest = { tempoDialog = false },
            title = { Text("Tempo") },
            text = {
                Column {
                    Text("Quarter notes per minute at the start. Later tempo changes keep their proportion.",
                        style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(text, { text = it.filter(Char::isDigit).take(3) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
            },
            confirmButton = {
                TextButton(onClick = { text.toDoubleOrNull()?.let(vm::setTempo); tempoDialog = false }) { Text("Set") }
            },
            dismissButton = { TextButton(onClick = { tempoDialog = false }) { Text("Cancel") } },
        )
    }
}

private fun confidenceColor(c: Float, low: Float): Color = when {
    c < low -> PianoColors.Miss
    c < 0.9f -> PianoColors.Good
    else -> PianoColors.Perfect
}

@Composable
private fun ScanView(crop: ScanCrop?, modifier: Modifier) {
    Box(modifier.background(Color.White, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
        if (crop == null) {
            Text("No page image for this bar", color = Color.DarkGray)
            return@Box
        }
        val image = remember(crop) { crop.bitmap.asImageBitmap() }
        Canvas(Modifier.fillMaxSize().padding(4.dp)) {
            val scale = minOf(size.width / image.width, size.height / image.height)
            val w = image.width * scale
            val h = image.height * scale
            val ox = (size.width - w) / 2
            val oy = (size.height - h) / 2
            drawImage(
                image, dstOffset = IntOffset(ox.roundToInt(), oy.roundToInt()),
                dstSize = IntSize(w.roundToInt(), h.roundToInt()),
            )
            // Dim the context, frame the bar being edited.
            val l = ox + crop.measureLeft * scale
            val r = ox + crop.measureRight * scale
            val dim = Color.Black.copy(alpha = 0.18f)
            drawRect(dim, Offset(ox, oy), Size(l - ox, h))
            drawRect(dim, Offset(r, oy), Size(ox + w - r, h))
            drawRect(PianoColors.RightHandDark, Offset(l, oy + 2), Size(r - l, h - 4), style = Stroke(3.dp.toPx()))
        }
    }
}

@Composable
private fun MeasureInfo(s: EditorState) {
    val box = s.box
    val conf = box?.confidence ?: 1f
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(confidenceColor(conf, s.lowThreshold), RoundedCornerShape(5.dp)))
            Spacer(Modifier.width(6.dp))
            Text(
                "Bar ${box?.number ?: s.current + 1}: ${(conf * 100).roundToInt()}% sure" +
                    when {
                        s.edited -> " · corrected"
                        s.reviewed -> " · checked"
                        else -> ""
                    },
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
            )
        }
        val reasons = box?.reasons.orEmpty()
        Text(
            if (reasons.isEmpty()) "Matches the PDF. Compare the two and tap a note to fix it."
            else reasons.joinToString("; ").replaceFirstChar { it.uppercase() } + ".",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
        )
    }
}

private fun noteName(pitch: Int, flats: Boolean): String {
    if (!flats || !Pitch.isBlackKey(pitch)) return Pitch.name(pitch)
    val up = Pitch.name(pitch + 1) // e.g. Bb4 is B4 lowered
    return up[0] + "b" + up.substring(1)
}

private fun lengthLabel(beats: Double): String {
    for ((b, label) in LENGTHS) {
        if (abs(beats - b) < 1e-6) return label
        if (abs(beats - b * 1.5) < 1e-6) return "$label."
    }
    return "%.2f beats".format(beats)
}

/** Two stacked piano rolls (right hand above, left hand below) for one measure. */
@Composable
private fun PianoRoll(
    notes: List<EditedNote>,
    lengthBeats: Double,
    selected: Int?,
    flats: Boolean,
    onTapNote: (Int) -> Unit,
    onTapEmpty: (pitch: Int, beat: Double, hand: Hand) -> Unit,
    modifier: Modifier,
) {
    val measurer = rememberTextMeasurer()
    val rh = rangeFor(notes.filter { it.hand == Hand.RIGHT }.map { it.pitch }, 67)
    val lh = rangeFor(notes.filter { it.hand == Hand.LEFT }.map { it.pitch }, 48)
    Column(modifier.background(PianoColors.Lane, RoundedCornerShape(6.dp)).padding(4.dp)) {
        listOf(Hand.RIGHT to rh, Hand.LEFT to lh).forEach { (hand, range) ->
            val gutter = with(androidx.compose.ui.platform.LocalDensity.current) { 34.dp.toPx() }
            Canvas(
                Modifier.weight(1f).fillMaxWidth().padding(vertical = 2.dp)
                    .pointerInput(notes, lengthBeats, range, hand) {
                        detectTapGestures { pos ->
                            val rows = range.last - range.first + 1
                            val rowH = size.height.toFloat() / rows
                            val beatW = (size.width - gutter) / lengthBeats.toFloat()
                            if (pos.x < gutter) return@detectTapGestures
                            val beat = (pos.x - gutter) / beatW
                            val pitch = range.last - floor(pos.y / rowH).toInt()
                            // Nearest note of this hand under the finger (a row's slack either way).
                            val hit = notes.withIndex().filter { (_, n) ->
                                n.hand == hand && beat >= n.offsetBeats - 0.05 && beat <= n.offsetBeats + n.durationBeats &&
                                    abs(n.pitch - pitch) <= 1
                            }.minByOrNull { (_, n) -> abs(n.pitch - pitch) * 10 + abs(n.offsetBeats - beat) }
                            if (hit != null) onTapNote(hit.index)
                            else onTapEmpty(pitch, (floor(beat / GRID) * GRID).coerceIn(0.0, lengthBeats - GRID), hand)
                        }
                    },
            ) {
                drawRoll(measurer, notes, hand, range, lengthBeats, selected, flats, gutter)
            }
        }
    }
}

private fun rangeFor(pitches: List<Int>, centre: Int): IntRange {
    var lo = (pitches.minOrNull() ?: centre) - 2
    var hi = (pitches.maxOrNull() ?: centre) + 2
    while (hi - lo < 14) { lo--; hi++ }
    return lo.coerceAtLeast(21)..hi.coerceAtMost(108)
}

private fun DrawScope.drawRoll(
    measurer: TextMeasurer,
    notes: List<EditedNote>,
    hand: Hand,
    range: IntRange,
    lengthBeats: Double,
    selected: Int?,
    flats: Boolean,
    gutter: Float,
) {
    val rows = range.last - range.first + 1
    val rowH = size.height / rows
    val beatW = (size.width - gutter) / lengthBeats.toFloat()
    // Rows: black-key rows darker, C rows labelled.
    for (p in range) {
        val y = (range.last - p) * rowH
        if (Pitch.isBlackKey(p)) drawRect(Color.Black.copy(alpha = 0.25f), Offset(gutter, y), Size(size.width - gutter, rowH))
        if (p % 12 == 0 || p % 12 == 5) drawLine(PianoColors.BarLine, Offset(gutter, y + rowH), Offset(size.width, y + rowH), 1f)
        if (p % 12 == 0 || rows <= 18 && !Pitch.isBlackKey(p)) {
            val label = measurer.measure(Pitch.name(p), TextStyle(fontSize = 9.sp, color = Color.LightGray))
            drawText(label, topLeft = Offset(2f, y + (rowH - label.size.height) / 2))
        }
    }
    // Beat grid.
    var b = 0.0
    while (b <= lengthBeats + 1e-6) {
        val x = gutter + (b * beatW).toFloat()
        val strong = abs(b - b.roundToInt()) < 1e-6
        drawLine(if (strong) PianoColors.BarLine else PianoColors.BarLine.copy(alpha = 0.35f), Offset(x, 0f), Offset(x, size.height), if (strong) 2f else 1f)
        b += GRID
    }
    // Hand label.
    val tag = measurer.measure(if (hand == Hand.RIGHT) "Right hand" else "Left hand", TextStyle(fontSize = 10.sp, color = Color.Gray))
    drawText(tag, topLeft = Offset(size.width - tag.size.width - 4f, 2f))
    // Notes.
    val fill = if (hand == Hand.RIGHT) PianoColors.RightHand else PianoColors.LeftHand
    notes.forEachIndexed { i, n ->
        if (n.hand != hand || n.pitch !in range) return@forEachIndexed
        val x = gutter + (n.offsetBeats * beatW).toFloat()
        val w = (n.durationBeats * beatW).toFloat().coerceAtMost(size.width - x).coerceAtLeast(6f)
        val y = (range.last - n.pitch) * rowH
        val sel = i == selected
        drawRoundRect(fill, Offset(x + 1, y + 1), Size(w - 2, rowH - 2), CornerRadius(4f))
        if (sel) drawRoundRect(Color.White, Offset(x, y), Size(w, rowH), CornerRadius(4f), style = Stroke(3f))
        val label = measurer.measure(noteName(n.pitch, flats), TextStyle(fontSize = (rowH * 0.42f).coerceIn(8f, 13f).sp, color = Color.Black, fontWeight = FontWeight.Bold))
        if (label.size.width < w - 4) drawText(label, topLeft = Offset(x + 4, y + (rowH - label.size.height) / 2))
    }
}

@Composable
private fun NoteTools(
    s: EditorState,
    addMode: Boolean,
    newLength: Double,
    onAddMode: (Boolean) -> Unit,
    onNewLength: (Double) -> Unit,
    vm: EditorViewModel,
) {
    val sel = s.selected?.let { s.notes.getOrNull(it) }
    val flats = (s.measure?.keySignature?.fifths ?: 0) < 0
    Column(Modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (sel != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${noteName(sel.pitch, flats)} · ${lengthLabel(sel.durationBeats)} · beat ${"%.2f".format(sel.offsetBeats + 1).trimEnd('0').trimEnd('.')}",
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.width(150.dp))
                SmallBtn("−1") { vm.updateSelected { it.copy(pitch = it.pitch - 1) } }
                SmallBtn("+1") { vm.updateSelected { it.copy(pitch = it.pitch + 1) } }
                SmallBtn("8va↓") { vm.updateSelected { it.copy(pitch = it.pitch - 12) } }
                SmallBtn("8va↑") { vm.updateSelected { it.copy(pitch = it.pitch + 12) } }
                SmallBtn("◀") { vm.updateSelected { it.copy(offsetBeats = it.offsetBeats - GRID) } }
                SmallBtn("▶") { vm.updateSelected { it.copy(offsetBeats = it.offsetBeats + GRID) } }
                SmallBtn(if (sel.hand == Hand.RIGHT) "→ LH" else "→ RH") {
                    vm.updateSelected { it.copy(hand = if (it.hand == Hand.RIGHT) Hand.LEFT else Hand.RIGHT) }
                }
                IconButton(onClick = vm::deleteSelected) { Icon(Icons.Default.Delete, "Delete note", tint = PianoColors.Miss) }
            }
            LengthRow(sel.durationBeats) { len -> vm.updateSelected { it.copy(durationBeats = len) } }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = addMode, onClick = { onAddMode(!addMode) }, label = { Text(if (addMode) "Adding: tap the grid" else "Add notes") })
                if (s.edited) TextButton(onClick = vm::revertMeasure) { Text("Undo all changes to this bar") }
                if (!addMode) Text("Tap a note to change it.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (addMode) LengthRow(newLength, onNewLength)
        }
    }
}

@Composable
private fun LengthRow(current: Double, onPick: (Double) -> Unit) {
    val dotted = LENGTHS.any { abs(current - it.first * 1.5) < 1e-6 }
    val base = if (dotted) current / 1.5 else current
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        LENGTHS.forEach { (beats, label) ->
            FilterChip(selected = abs(base - beats) < 1e-6, onClick = { onPick(if (dotted) beats * 1.5 else beats) }, label = { Text(label) })
        }
        FilterChip(selected = dotted, onClick = { onPick(if (dotted) base else base * 1.5) }, label = { Text("dotted") })
    }
}

@Composable
private fun SmallBtn(label: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp), modifier = Modifier.height(36.dp)) {
        Text(label, fontSize = 13.sp)
    }
}

@Composable
private fun MeasureStrip(s: EditorState, onPick: (Int) -> Unit) {
    val listState = rememberLazyListState()
    LaunchedEffect(s.current) { listState.animateScrollToItem((s.current - 6).coerceAtLeast(0)) }
    LazyRow(state = listState, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        itemsIndexed(s.confidences) { i, c ->
            val done = i in s.reviewedSet
            val color = if (done) PianoColors.Perfect.copy(alpha = 0.6f) else confidenceColor(c, s.lowThreshold)
            Box(
                Modifier.size(width = 30.dp, height = 26.dp)
                    .background(color.copy(alpha = if (i == s.current) 1f else 0.55f), RoundedCornerShape(4.dp))
                    .then(if (i == s.current) Modifier.border(2.dp, Color.White, RoundedCornerShape(4.dp)) else Modifier)
                    .clickable { onPick(i) },
                contentAlignment = Alignment.Center,
            ) {
                Text(if (i in s.editedSet) "✎" else "${i + 1}", fontSize = 11.sp, color = Color.Black, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
