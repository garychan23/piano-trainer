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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.material.icons.filled.KeyboardDoubleArrowLeft
import androidx.compose.material.icons.filled.KeyboardDoubleArrowRight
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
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
import com.pianotrainer.model.Accent
import com.pianotrainer.model.EditedNote
import com.pianotrainer.model.Hand
import com.pianotrainer.model.Measure
import com.pianotrainer.model.Pitch
import com.pianotrainer.model.Roll
import com.pianotrainer.transcribe.isCompound
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/** Note lengths offered in the editor, in quarter-note beats. */
/** Longest first, as Gary reads them: whole, half, quarter, eighth, sixteenth. */
private val LENGTHS = listOf(4.0 to "1", 2.0 to "1/2", 1.0 to "1/4", 0.5 to "1/8", 0.25 to "1/16")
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
    /** Where the next added note goes (beats from the start of the bar); moves on after each add. */
    var nextBeat by remember { mutableStateOf(0.0) }
    var tempoDialog by remember { mutableStateOf(false) }
    var rowZoom by remember { mutableFloatStateOf(1f) }
    var widthZoom by remember { mutableFloatStateOf(1f) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(state?.title ?: "Correct score", maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium)
                        state?.let {
                            Text(
                                if (!it.hasScan) "Saves automatically" else if (it.toCheck > 0) "${it.toCheck} bars to check · saves automatically" else "All checked · saves automatically",
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                navigationIcon = { IconButton(onClick = { vm.stopPlayback(); onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    state?.let { s ->
                        TextButton(onClick = { tempoDialog = true }) { Text("♩=${s.bpm.roundToInt()}") }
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
            else -> Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding().padding(horizontal = 8.dp)) {
                val barLen = s.measure?.durationBeats ?: 4.0
                fun add(pitch: Int, beat: Double) {
                    val len = newLength.coerceAtMost(barLen - beat)
                    if (len <= 0) return
                    vm.addNote(pitch, beat, len, handFor(pitch))
                    // Next note follows this one, so a run of notes can be entered one after another.
                    nextBeat = (beat + len).coerceAtMost(barLen - GRID)
                }
                // The two pictures share the screen (about three quarters of it); the controls below stay compact.
                // 1. The original sheet music.
                if (s.hasScan) ScanView(crop, s.current, keyLabel(s.measure), Modifier.weight(0.42f).fillMaxWidth())
                MeasureInfo(s)
                // 2. The recognised notes.
                PianoRoll(
                    notes = s.notes,
                    lengthBeats = barLen,
                    selected = s.selected,
                    flats = (s.measure?.keySignature?.fifths ?: 0) < 0,
                    rowZoom = rowZoom,
                    widthZoom = widthZoom,
                    measureKey = s.current,
                    onRowZoom = { f -> rowZoom = (rowZoom * f).coerceIn(0.5f, 3f) },
                    onWidthZoom = { f -> widthZoom = (widthZoom * f).coerceIn(1f, 4f) },
                    onTap = { hitIndex, pitch, beat ->
                        when (mode) {
                            TapMode.ADD -> add(pitch, beat)
                            TapMode.REMOVE -> hitIndex?.let(vm::deleteAt)
                            TapMode.SELECT -> { vm.select(hitIndex); if (hitIndex == null) nextBeat = beat }
                        }
                    },
                    modifier = Modifier.weight(0.38f).fillMaxWidth().padding(top = 4.dp),
                )
                // 3. What a tap does.
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 6.dp).height(40.dp)) {
                    TapMode.entries.forEachIndexed { i, m ->
                        SegmentedButton(
                            selected = mode == m,
                            onClick = { mode = m; if (m != TapMode.SELECT) vm.select(null) },
                            shape = SegmentedButtonDefaults.itemShape(i, TapMode.entries.size),
                            icon = {},
                        ) { Text(m.label, maxLines = 1) }
                    }
                }
                NoteTools(s, mode, newLength, nextBeat, onNewLength = { newLength = it }, onAddTyped = { p -> add(p, nextBeat) }, vm = vm)
                MeasureStrip(s, onPick = { nextBeat = 0.0; vm.goTo(it) })
                // 4. Moving between bars, playing, accepting.
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(onClick = { nextBeat = 0.0; vm.previous() }, enabled = s.current > 0) { Icon(Icons.Default.ChevronLeft, "Previous bar") }
                    IconButton(onClick = { nextBeat = 0.0; vm.next() }, enabled = s.current < s.measureCount - 1) { Icon(Icons.Default.ChevronRight, "Next bar") }
                    IconButton(onClick = { nextBeat = 0.0; vm.nextToCheck(true) }, enabled = s.toCheck > 0) {
                        Icon(Icons.Default.Warning, "Next bar to check", tint = if (s.toCheck > 0) PianoColors.Good else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconToggleButton(checked = looping, onCheckedChange = { vm.toggleLoop() }) {
                        Icon(Icons.Default.Loop, "Loop this bar", tint = if (looping) PianoColors.RightHand else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    FilledTonalIconButton(onClick = { if (playing) vm.stopPlayback() else vm.playMeasure() }) {
                        Icon(if (playing) Icons.Default.Stop else Icons.Default.PlayArrow, if (playing) "Stop" else "Play bar")
                    }
                    Button(
                        onClick = { nextBeat = 0.0; vm.acceptAndNext() },
                        colors = ButtonDefaults.buttonColors(containerColor = PianoColors.Perfect),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                    ) {
                        Icon(Icons.Default.Check, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Looks right", maxLines = 1)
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

/** The page around the current bar. Pinch or use the buttons to zoom; drag to move around. */
@Composable
private fun ScanView(crop: ScanCrop?, measureKey: Int, keyText: String?, modifier: Modifier) {
    var zoom by remember(measureKey) { mutableFloatStateOf(1f) }
    var pan by remember(measureKey) { mutableStateOf(Offset.Zero) }
    Box(modifier.background(Color.White, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
        if (crop == null) {
            Text("No page image for this bar", color = Color.DarkGray)
            return@Box
        }
        val image = remember(crop) { crop.bitmap.asImageBitmap() }
        val header = remember(crop) { crop.header?.asImageBitmap() }
        Row(Modifier.fillMaxSize().padding(4.dp)) {
            // The start of this line (clef, key, time), so the key signature is always visible.
            if (header != null) {
                Canvas(Modifier.fillMaxHeight().aspectRatio(header.width.toFloat() / header.height, matchHeightConstraintsFirst = true)) {
                    drawImage(header, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
                }
                Box(Modifier.fillMaxHeight().width(2.dp).background(Color(0xFFB0B0B0)))
            }
            Canvas(
                Modifier.weight(1f).fillMaxHeight().pointerInput(crop) {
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
        }
        keyText?.let {
            Text(
                it, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.BottomStart).padding(6.dp)
                    .background(Color(0xCC1B2A41), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        Row(Modifier.align(Alignment.TopEnd).padding(4.dp)) {
            val tint = Color(0xFF333333)
            IconButton(onClick = { zoom = (zoom / 1.4f).coerceAtLeast(1f) }, Modifier.size(36.dp)) { Icon(Icons.Default.ZoomOut, "Zoom out", tint = tint) }
            IconButton(onClick = { zoom = 1f; pan = Offset.Zero }, Modifier.size(36.dp)) { Icon(Icons.Default.FitScreen, "Fit", tint = tint) }
            IconButton(onClick = { zoom = (zoom * 1.4f).coerceAtMost(6f) }, Modifier.size(36.dp)) { Icon(Icons.Default.ZoomIn, "Zoom in", tint = tint) }
        }
    }
}

private val MAJOR_KEYS = listOf("C♭", "G♭", "D♭", "A♭", "E♭", "B♭", "F", "C", "G", "D", "A", "E", "B", "F♯", "C♯")
private val MINOR_KEYS = listOf("A♭", "E♭", "B♭", "F", "C", "G", "D", "A", "E", "B", "F♯", "C♯", "G♯", "D♯", "A♯")

/** "Key: B♭ major (2♭) · 3/4" for the bar being checked. */
private fun keyLabel(m: Measure?): String? {
    m ?: return null
    val f = m.keySignature.fifths.coerceIn(-7, 7)
    val tonic = (if (m.keySignature.minor) MINOR_KEYS else MAJOR_KEYS)[f + 7]
    val count = when {
        f > 0 -> " ($f♯)"
        f < 0 -> " (${-f}♭)"
        else -> ""
    }
    return "Key: $tonic ${if (m.keySignature.minor) "minor" else "major"}$count · ${m.timeSignature}"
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
    onRowZoom: (Float) -> Unit,
    onWidthZoom: (Float) -> Unit,
    /** Note under the finger (or null), the key row and the 16th tapped. */
    onTap: (hitIndex: Int?, pitch: Int, beat: Double) -> Unit,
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
                            onTap(hit?.index, pitch, (floor(beat / GRID) * GRID).coerceIn(0.0, lengthBeats - GRID))
                        }
                    },
            ) {
                drawRoll(measurer, notes, range, lengthBeats, selected, flats, gutter, rowH, beatW)
            }
        }
        // Zoom controls float over the roll's corner so they take no extra room.
        Row(
            Modifier.align(Alignment.TopEnd).padding(4.dp).background(Color(0xCC0B0E14), RoundedCornerShape(8.dp)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RollZoom(Icons.Default.ZoomOut, "Shorter rows") { onRowZoom(1 / 1.25f) }
            Text("↕", fontSize = 12.sp, color = Color.LightGray)
            RollZoom(Icons.Default.ZoomIn, "Taller rows") { onRowZoom(1.25f) }
            Spacer(Modifier.width(6.dp))
            RollZoom(Icons.Default.ZoomOut, "Narrower") { onWidthZoom(1 / 1.25f) }
            Text("↔", fontSize = 12.sp, color = Color.LightGray)
            RollZoom(Icons.Default.ZoomIn, "Wider") { onWidthZoom(1.25f) }
        }
    }
}

@Composable
private fun RollZoom(icon: ImageVector, description: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(34.dp)) { Icon(icon, description, Modifier.size(20.dp), tint = Color.LightGray) }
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
        val signs = (if (n.accent != null) " >" else "") + if (n.roll != null) " ~" else ""
        val label = measurer.measure(noteName(n.pitch, flats) + signs, TextStyle(fontSize = labelSize, color = Color.Black, fontWeight = FontWeight.Bold))
        if (label.size.width < w - 4) drawText(label, topLeft = Offset(x + 4, y + (rowH - label.size.height) / 2))
    }
}

@Composable
internal fun ArrowBtn(icon: ImageVector, description: String, onClick: () -> Unit) {
    FilledTonalIconButton(onClick = onClick, modifier = Modifier.size(40.dp)) { Icon(icon, description, Modifier.size(22.dp)) }
}

/** A small box for typing a note name ("F#4", "Bb3") with a button that applies it. */
@Composable
internal fun NoteNameField(placeholder: String, button: String, flats: Boolean, onApply: (Int) -> Unit) {
    var text by remember { mutableStateOf("") }
    val pitch = Pitch.parseOrNull(text)
    val apply = { pitch?.let { onApply(it) }; Unit }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            Modifier.width(100.dp).height(40.dp)
                .border(1.dp, if (text.isNotBlank() && pitch == null) PianoColors.Miss else MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (text.isEmpty()) Text(placeholder, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            BasicTextField(
                value = text, onValueChange = { text = it.take(5) }, singleLine = true,
                textStyle = TextStyle(fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { apply() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        FilledTonalButton(onClick = apply, enabled = pitch != null, contentPadding = PaddingValues(horizontal = 12.dp),
            modifier = Modifier.width(92.dp).height(40.dp)) { Text(pitch?.let { "$button ${noteName(it, flats)}" } ?: button, maxLines = 1) }
    }
}

private fun beatLabel(offset: Double) = "%.2f".format(offset + 1).trimEnd('0').trimEnd('.')

/** The controls under the mode buttons. Always one or two compact rows, read left to right. */
@Composable
private fun NoteTools(
    s: EditorState,
    mode: TapMode,
    newLength: Double,
    nextBeat: Double,
    onNewLength: (Double) -> Unit,
    onAddTyped: (Int) -> Unit,
    vm: EditorViewModel,
) {
    val sel = s.selected?.let { s.notes.getOrNull(it) }
    val flats = (s.measure?.keySignature?.fifths ?: 0) < 0
    // One beat as counted: a dotted quarter in 6/8 or 12/8.
    val beat = s.measure?.timeSignature?.let { if (it.isCompound) 1.5 else 4.0 / it.denominator } ?: 1.0
    val hint = @Composable { text: String ->
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
    // Fixed height, so nothing above or below moves when the panel's contents change.
    Column(Modifier.fillMaxWidth().height(96.dp).padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when {
            mode == TapMode.ADD -> {
                hint("Tap the grid to add notes one after another, or type them. Next typed note: beat ${beatLabel(nextBeat)}")
                Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    NoteNameField("C#5", "Add", flats, onAddTyped)
                    LengthRow(newLength, onNewLength)
                }
            }
            mode == TapMode.REMOVE -> {
                hint("Tap notes to remove them. Undo is at the top.")
                if (s.edited) TextButton(onClick = vm::revertMeasure, modifier = Modifier.height(36.dp)) { Text("Restore this bar as recognised") }
            }
            sel != null -> {
                Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    // Fixed width so the arrows stay put while the note and beat change.
                    Column(Modifier.width(64.dp)) {
                        Text(noteName(sel.pitch, flats), fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text("beat ${beatLabel(sel.offsetBeats)}", style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    }
                    // In one line on the phone: when, how high, and gone.
                    ArrowBtn(Icons.Default.KeyboardDoubleArrowLeft, "A beat earlier") { vm.moveSelected(-beat) }
                    ArrowBtn(Icons.Default.KeyboardArrowLeft, "Slightly earlier") { vm.moveSelected(-GRID) }
                    ArrowBtn(Icons.Default.KeyboardArrowRight, "Slightly later") { vm.moveSelected(GRID) }
                    ArrowBtn(Icons.Default.KeyboardDoubleArrowRight, "A beat later") { vm.moveSelected(beat) }
                    ArrowBtn(Icons.Default.ArrowUpward, "Up a semitone") { vm.updateSelected { it.copy(pitch = it.pitch + 1) } }
                    ArrowBtn(Icons.Default.ArrowDownward, "Down a semitone") { vm.updateSelected { it.copy(pitch = it.pitch - 1) } }
                    IconButton(onClick = vm::deleteSelected, Modifier.size(40.dp)) { Icon(Icons.Default.Delete, "Remove note", tint = PianoColors.Miss) }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    LengthRow(sel.durationBeats) { len -> vm.updateSelected { it.copy(durationBeats = len) } }
                    FilterChip(sel.accent != null, vm::nextAccent, { Text(accentLabel(sel.accent)) })
                    if (s.notes.count { it.hand == sel.hand && it.offsetBeats == sel.offsetBeats } > 1 || sel.roll != null) {
                        FilterChip(sel.roll != null, vm::nextRoll, { Text(rollLabel(sel.roll)) })
                    }
                    TextButton(onClick = { vm.updateSelected { it.copy(hand = if (it.hand == Hand.RIGHT) Hand.LEFT else Hand.RIGHT) } }) {
                        Text(if (sel.hand == Hand.RIGHT) "Right hand ⇄" else "Left hand ⇄", maxLines = 1)
                    }
                    ArrowBtn(Icons.Default.KeyboardDoubleArrowUp, "Up an octave") { vm.updateSelected { it.copy(pitch = it.pitch + 12) } }
                    ArrowBtn(Icons.Default.KeyboardDoubleArrowDown, "Down an octave") { vm.updateSelected { it.copy(pitch = it.pitch - 12) } }
                    NoteNameField("F#4", "Set", flats) { p -> vm.updateSelected { it.copy(pitch = p) } }
                }
            }
            else -> {
                hint("Tap a note to change it. Use Add or Remove to enter or delete notes.")
                if (s.edited) TextButton(onClick = vm::revertMeasure, modifier = Modifier.height(36.dp)) { Text("Restore this bar as recognised") }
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
    val status = when {
        s.edited -> " · corrected"
        s.reviewed -> " · checked"
        else -> ""
    }
    val reasons = box?.reasons.orEmpty()
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(confidenceColor(conf, s.lowThreshold), RoundedCornerShape(5.dp)))
        Spacer(Modifier.width(6.dp))
        Text(
            "Bar ${box?.number ?: s.current + 1}" + (if (box == null) "" else " · ${(conf * 100).roundToInt()}% sure") + status +
                (if (reasons.isEmpty()) "" else " · " + reasons.joinToString("; ")),
            style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

internal fun accentLabel(a: Accent?) = when (a) { null -> "Accent"; Accent.NORMAL -> "Accent >"; Accent.STRONG -> "Accent ^" }
internal fun rollLabel(r: Roll?) = when (r?.down) { null -> "Rolled"; false -> "Rolled up"; true -> "Rolled down" }

internal fun noteName(pitch: Int, flats: Boolean): String {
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

@Composable
internal fun LengthRow(current: Double, onPick: (Double) -> Unit) {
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
