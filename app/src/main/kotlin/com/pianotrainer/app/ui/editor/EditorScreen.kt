package com.pianotrainer.app.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardDoubleArrowDown
import androidx.compose.material.icons.filled.KeyboardDoubleArrowUp
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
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

/** What tapping the note grid does. */
private enum class TapMode(val label: String) { SELECT("Select"), ADD("Add"), REMOVE("Remove") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(songId: Long, onBack: () -> Unit, vm: EditorViewModel = viewModel()) {
    LaunchedEffect(songId) { vm.load(songId) }
    val state by vm.state.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val crop by vm.crop.collectAsStateWithLifecycle()
    val playing by vm.playing.collectAsStateWithLifecycle()
    val looping by vm.looping.collectAsStateWithLifecycle()
    var mode by remember { mutableStateOf(TapMode.SELECT) }
    var newLength by remember { mutableStateOf(1.0) }
    var lastBeat by remember { mutableStateOf(0.0) }
    var tempoDialog by remember { mutableStateOf(false) }
    var rowZoom by remember { mutableFloatStateOf(1f) }
    var widthZoom by remember { mutableFloatStateOf(1f) }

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
            else -> Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 8.dp)) {
                // ---------------- original sheet music, on top
                ScanView(crop, s.current, Modifier.weight(1f).fillMaxWidth())
                MeasureInfo(s)
                // ---------------- recognised notes
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SingleChoiceSegmentedButtonRow {
                        TapMode.entries.forEachIndexed { i, m ->
                            SegmentedButton(
                                selected = mode == m,
                                onClick = { mode = m; if (m != TapMode.SELECT) vm.select(null) },
                                shape = SegmentedButtonDefaults.itemShape(i, TapMode.entries.size),
                            ) { Text(m.label) }
                        }
                    }
                    Text(
                        when (mode) {
                            TapMode.SELECT -> "Tap a note to change it"
                            TapMode.ADD -> "Tap the grid to add a note"
                            TapMode.REMOVE -> "Tap a note to remove it"
                        },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    ZoomButtons("Note height", onOut = { rowZoom = (rowZoom / 1.25f).coerceAtLeast(0.5f) }, onIn = { rowZoom = (rowZoom * 1.25f).coerceAtMost(3f) })
                    ZoomButtons("Note width", horizontal = true, onOut = { widthZoom = (widthZoom / 1.25f).coerceAtLeast(1f) }, onIn = { widthZoom = (widthZoom * 1.25f).coerceAtMost(4f) })
                }
                PianoRoll(
                    notes = s.notes,
                    lengthBeats = s.measure?.durationBeats ?: 4.0,
                    selected = s.selected,
                    flats = (s.measure?.keySignature?.fifths ?: 0) < 0,
                    rowZoom = rowZoom,
                    widthZoom = widthZoom,
                    measureKey = s.current,
                    onTapNote = { i ->
                        when (mode) {
                            TapMode.REMOVE -> vm.deleteAt(i)
                            else -> { mode = TapMode.SELECT; vm.select(i) }
                        }
                    },
                    onTapEmpty = { pitch, beat ->
                        lastBeat = beat
                        when (mode) {
                            TapMode.ADD -> vm.addNote(pitch, beat, newLength.coerceAtMost((s.measure?.durationBeats ?: 4.0) - beat), handFor(pitch))
                            else -> vm.select(null)
                        }
                    },
                    modifier = Modifier.weight(1.1f).fillMaxWidth(),
                )
                NoteTools(
                    s, mode, newLength, lastBeat,
                    onNewLength = { newLength = it },
                    vm = vm,
                )
                MeasureStrip(s, onPick = vm::goTo)
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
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
                    IconToggleButton(checked = looping, onCheckedChange = { vm.toggleLoop() }) {
                        Icon(Icons.Default.Loop, "Loop this bar", tint = if (looping) PianoColors.RightHand else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    FilledTonalButton(onClick = { if (playing) vm.stopPlayback() else vm.playMeasure() }) {
                        Icon(if (playing) Icons.Default.Stop else Icons.Default.PlayArrow, null)
                        Spacer(Modifier.width(4.dp)); Text(if (playing) "Stop" else "Play bar")
                    }
                    Button(onClick = vm::acceptAndNext, colors = ButtonDefaults.buttonColors(containerColor = PianoColors.Perfect)) {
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

/** Notes from middle C up go to the right hand by default; you can swap after adding. */
private fun handFor(pitch: Int) = if (pitch >= 60) Hand.RIGHT else Hand.LEFT

@Composable
private fun ZoomButtons(what: String, horizontal: Boolean = false, onOut: () -> Unit, onIn: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onOut, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.ZoomOut, "$what smaller") }
        Text(if (horizontal) "↔" else "↕", fontSize = 12.sp)
        IconButton(onClick = onIn, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.ZoomIn, "$what bigger") }
    }
}

/** The page around the current bar. Pinch or use the buttons to zoom; drag to move around. */
@Composable
private fun ScanView(crop: ScanCrop?, measureKey: Int, modifier: Modifier) {
    var zoom by remember(measureKey) { mutableFloatStateOf(1f) }
    var pan by remember(measureKey) { mutableStateOf(Offset.Zero) }
    Box(modifier.background(Color.White, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
        if (crop == null) {
            Text("No page image for this bar", color = Color.DarkGray)
            return@Box
        }
        val image = remember(crop) { crop.bitmap.asImageBitmap() }
        Canvas(
            Modifier.fillMaxSize().padding(4.dp).pointerInput(crop) {
                detectTransformGestures { _, panChange, zoomChange, _ ->
                    zoom = (zoom * zoomChange).coerceIn(1f, 6f)
                    pan += panChange
                }
            },
        ) {
            val fit = minOf(size.width / image.width, size.height / image.height)
            val scale = fit * zoom
            val w = image.width * scale
            val h = image.height * scale
            // Keep the picture covering the view: pan only as far as the zoomed image reaches.
            val maxX = maxOf(0f, (w - size.width) / 2)
            val maxY = maxOf(0f, (h - size.height) / 2)
            val px = pan.x.coerceIn(-maxX, maxX)
            val py = pan.y.coerceIn(-maxY, maxY)
            val ox = (size.width - w) / 2 + px
            val oy = (size.height - h) / 2 + py
            clipRect {
                drawImage(
                    image, dstOffset = IntOffset(ox.roundToInt(), oy.roundToInt()),
                    dstSize = IntSize(w.roundToInt(), h.roundToInt()),
                )
                val l = ox + crop.measureLeft * scale
                val r = ox + crop.measureRight * scale
                val dim = Color.Black.copy(alpha = 0.18f)
                drawRect(dim, Offset(ox, oy), Size(l - ox, h))
                drawRect(dim, Offset(r, oy), Size(ox + w - r, h))
                drawRect(PianoColors.RightHandDark, Offset(l, oy + 2), Size(r - l, h - 4), style = Stroke(3.dp.toPx()))
            }
        }
        Row(Modifier.align(Alignment.TopEnd).padding(4.dp)) {
            val tint = Color(0xFF333333)
            IconButton(onClick = { zoom = (zoom / 1.4f).coerceAtLeast(1f) }, Modifier.size(36.dp)) { Icon(Icons.Default.ZoomOut, "Zoom out", tint = tint) }
            IconButton(onClick = { zoom = 1f; pan = Offset.Zero }, Modifier.size(36.dp)) { Icon(Icons.Default.FitScreen, "Fit", tint = tint) }
            IconButton(onClick = { zoom = (zoom * 1.4f).coerceAtMost(6f) }, Modifier.size(36.dp)) { Icon(Icons.Default.ZoomIn, "Zoom in", tint = tint) }
        }
    }
}

/**
 * The bar as a piano roll: one row per key (both hands, coloured by hand), one column per
 * 16th. Zoom changes the row height and the width; the roll scrolls when it's bigger than the view.
 */
@Composable
private fun PianoRoll(
    notes: List<EditedNote>,
    lengthBeats: Double,
    selected: Int?,
    flats: Boolean,
    rowZoom: Float,
    widthZoom: Float,
    measureKey: Int,
    onTapNote: (Int) -> Unit,
    onTapEmpty: (pitch: Int, beat: Double) -> Unit,
    modifier: Modifier,
) {
    val measurer = rememberTextMeasurer()
    val lo = ((notes.minOfOrNull { it.pitch } ?: 55) - 4).coerceAtLeast(21)
    val hi = ((notes.maxOfOrNull { it.pitch } ?: 72) + 4).coerceAtMost(108).coerceAtLeast(lo + 24)
    val range = lo..hi
    val density = LocalDensity.current
    val vScroll = rememberScrollState()
    val hScroll = rememberScrollState()
    BoxWithConstraints(modifier.background(PianoColors.Lane, RoundedCornerShape(6.dp))) {
        val gutter = with(density) { 34.dp.toPx() }
        val rows = range.last - range.first + 1
        val rowH = with(density) { (14.dp * rowZoom).toPx() }.coerceAtLeast(with(density) { maxHeight.toPx() } / rows)
        val viewW = with(density) { maxWidth.toPx() }
        val beatW = (viewW - gutter) * widthZoom / lengthBeats.toFloat()
        val contentW = gutter + beatW * lengthBeats.toFloat()
        val contentH = rowH * rows
        // When the bar changes, centre the view on its notes.
        LaunchedEffect(measureKey, rowZoom) {
            androidx.compose.runtime.withFrameNanos { } // wait for the first layout so maxValue is known
            val mid = notes.map { it.pitch }.average().takeIf { !it.isNaN() } ?: 64.0
            val y = ((range.last - mid) * rowH - with(density) { maxHeight.toPx() } / 2).toInt()
            vScroll.scrollTo(y.coerceIn(0, vScroll.maxValue.coerceAtLeast(0)))
        }
        Box(Modifier.fillMaxSize().verticalScroll(vScroll).horizontalScroll(hScroll)) {
            Canvas(
                Modifier.size(with(density) { contentW.toDp() }, with(density) { contentH.toDp() })
                    .pointerInput(notes, lengthBeats, range, rowH, beatW) {
                        detectTapGestures { pos ->
                            if (pos.x < gutter) return@detectTapGestures
                            val beat = (pos.x - gutter) / beatW
                            val pitch = range.last - floor(pos.y / rowH).toInt()
                            val hit = notes.withIndex().filter { (_, n) ->
                                beat >= n.offsetBeats - 0.05 && beat <= n.offsetBeats + n.durationBeats && abs(n.pitch - pitch) <= 1
                            }.minByOrNull { (_, n) -> abs(n.pitch - pitch) * 10 + abs(n.offsetBeats - beat) }
                            if (hit != null) onTapNote(hit.index)
                            else onTapEmpty(pitch, (floor(beat / GRID) * GRID).coerceIn(0.0, lengthBeats - GRID))
                        }
                    },
            ) {
                drawRoll(measurer, notes, range, lengthBeats, selected, flats, gutter, rowH, beatW)
            }
        }
    }
}

private fun DrawScope.drawRoll(
    measurer: TextMeasurer,
    notes: List<EditedNote>,
    range: IntRange,
    lengthBeats: Double,
    selected: Int?,
    flats: Boolean,
    gutter: Float,
    rowH: Float,
    beatW: Float,
) {
    val labelSize = (rowH * 0.45f / density).coerceIn(8f, 14f).sp
    for (p in range) {
        val y = (range.last - p) * rowH
        if (Pitch.isBlackKey(p)) drawRect(Color.Black.copy(alpha = 0.25f), Offset(gutter, y), Size(size.width - gutter, rowH))
        if (p % 12 == 0 || p % 12 == 5) drawLine(PianoColors.BarLine, Offset(gutter, y + rowH), Offset(size.width, y + rowH), 1f)
        if (p == 60) drawRect(PianoColors.RightHand.copy(alpha = 0.08f), Offset(gutter, y), Size(size.width - gutter, rowH))
        if (p % 12 == 0 || (rowH > 22f * density && !Pitch.isBlackKey(p))) {
            val label = measurer.measure(Pitch.name(p), TextStyle(fontSize = labelSize, color = Color.LightGray))
            drawText(label, topLeft = Offset(2f, y + (rowH - label.size.height) / 2))
        }
    }
    var b = 0.0
    while (b <= lengthBeats + 1e-6) {
        val x = gutter + (b * beatW).toFloat()
        val strong = abs(b - b.roundToInt()) < 1e-6
        drawLine(if (strong) PianoColors.BarLine else PianoColors.BarLine.copy(alpha = 0.35f), Offset(x, 0f), Offset(x, size.height), if (strong) 2f else 1f)
        b += GRID
    }
    notes.forEachIndexed { i, n ->
        if (n.pitch !in range) return@forEachIndexed
        val fill = if (n.hand == Hand.RIGHT) PianoColors.RightHand else PianoColors.LeftHand
        val x = gutter + (n.offsetBeats * beatW).toFloat()
        val w = (n.durationBeats * beatW).toFloat().coerceAtMost(size.width - x).coerceAtLeast(6f)
        val y = (range.last - n.pitch) * rowH
        drawRoundRect(fill, Offset(x + 1, y + 1), Size(w - 2, rowH - 2), CornerRadius(4f))
        if (i == selected) drawRoundRect(Color.White, Offset(x, y), Size(w, rowH), CornerRadius(4f), style = Stroke(3f))
        val label = measurer.measure(noteName(n.pitch, flats), TextStyle(fontSize = labelSize, color = Color.Black, fontWeight = FontWeight.Bold))
        if (label.size.width < w - 4) drawText(label, topLeft = Offset(x + 4, y + (rowH - label.size.height) / 2))
    }
}

@Composable
private fun ArrowBtn(icon: ImageVector, description: String, onClick: () -> Unit) {
    FilledTonalIconButton(onClick = onClick, modifier = Modifier.size(40.dp)) { Icon(icon, description) }
}

/** Typing a note name: sets the selected note's pitch, or adds a note when nothing is selected. */
@Composable
private fun NoteNameField(placeholder: String, button: String, onApply: (Int) -> Unit) {
    var text by remember { mutableStateOf("") }
    val pitch = Pitch.parseOrNull(text)
    val apply = { pitch?.let { onApply(it); text = "" } }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            value = text, onValueChange = { text = it.take(5) },
            placeholder = { Text(placeholder, fontSize = 13.sp) }, singleLine = true,
            isError = text.isNotBlank() && pitch == null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { apply() }),
            modifier = Modifier.width(120.dp),
            textStyle = TextStyle(fontSize = 14.sp),
        )
        TextButton(onClick = { apply() }, enabled = pitch != null) { Text(button) }
    }
}

@Composable
private fun NoteTools(
    s: EditorState,
    mode: TapMode,
    newLength: Double,
    lastBeat: Double,
    onNewLength: (Double) -> Unit,
    vm: EditorViewModel,
) {
    val sel = s.selected?.let { s.notes.getOrNull(it) }
    val flats = (s.measure?.keySignature?.fifths ?: 0) < 0
    Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (sel != null) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    "${noteName(sel.pitch, flats)} · ${lengthLabel(sel.durationBeats)} · beat ${"%.2f".format(sel.offsetBeats + 1).trimEnd('0').trimEnd('.')}",
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.width(140.dp),
                )
                ArrowBtn(Icons.Default.ArrowUpward, "Up a semitone") { vm.updateSelected { it.copy(pitch = it.pitch + 1) } }
                ArrowBtn(Icons.Default.ArrowDownward, "Down a semitone") { vm.updateSelected { it.copy(pitch = it.pitch - 1) } }
                ArrowBtn(Icons.Default.KeyboardDoubleArrowUp, "Up an octave") { vm.updateSelected { it.copy(pitch = it.pitch + 12) } }
                ArrowBtn(Icons.Default.KeyboardDoubleArrowDown, "Down an octave") { vm.updateSelected { it.copy(pitch = it.pitch - 12) } }
                ArrowBtn(Icons.Default.KeyboardArrowLeft, "Earlier") { vm.updateSelected { it.copy(offsetBeats = it.offsetBeats - GRID) } }
                ArrowBtn(Icons.Default.KeyboardArrowRight, "Later") { vm.updateSelected { it.copy(offsetBeats = it.offsetBeats + GRID) } }
                NoteNameField("e.g. F#4", "Set") { p -> vm.updateSelected { it.copy(pitch = p) } }
                OutlinedButton(onClick = { vm.updateSelected { it.copy(hand = if (it.hand == Hand.RIGHT) Hand.LEFT else Hand.RIGHT) } }) {
                    Text(if (sel.hand == Hand.RIGHT) "Right hand → left" else "Left hand → right")
                }
                IconButton(onClick = vm::deleteSelected) { Icon(Icons.Default.Delete, "Remove note", tint = PianoColors.Miss) }
            }
            LengthRow(sel.durationBeats) { len -> vm.updateSelected { it.copy(durationBeats = len) } }
        } else {
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (mode == TapMode.ADD) {
                    Text("New note length:", style = MaterialTheme.typography.bodySmall)
                    LengthRow(newLength, onNewLength)
                }
                NoteNameField("Type a note", "Add at beat ${"%.2f".format(lastBeat + 1).trimEnd('0').trimEnd('.')}") { p ->
                    val len = s.measure?.durationBeats ?: 4.0
                    vm.addNote(p, lastBeat, newLength.coerceAtMost(len - lastBeat), handFor(p))
                }
                if (s.edited) TextButton(onClick = vm::revertMeasure) { Text("Undo all changes to this bar") }
            }
        }
    }
}

private fun confidenceColor(c: Float, low: Float): Color = when {
    c < low -> PianoColors.Miss
    c < 0.9f -> PianoColors.Good
    else -> PianoColors.Perfect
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
