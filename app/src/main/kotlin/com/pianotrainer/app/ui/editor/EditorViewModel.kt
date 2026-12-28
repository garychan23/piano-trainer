package com.pianotrainer.app.ui.editor

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pianotrainer.app.PianoApplication
import com.pianotrainer.app.data.OmrMeasureBox
import com.pianotrainer.app.data.OmrSongData
import com.pianotrainer.game.Timeline
import com.pianotrainer.model.Accent
import com.pianotrainer.model.EditedNote
import com.pianotrainer.model.Hand
import com.pianotrainer.model.Measure
import com.pianotrainer.model.Roll
import com.pianotrainer.model.ScoreCorrections
import com.pianotrainer.model.Song
import com.pianotrainer.playback.Player
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The part of a page shown beside the notes: the measure plus some context, and where the measure is in it. */
/**
 * The page around the current bar. [header] is the start of the same line of music (clef, key
 * and time signature) when the bar isn't the first on its line, so the key is always in view.
 */
class ScanCrop(
    val bitmap: Bitmap, val measureLeft: Float, val measureRight: Float, val staffTop: Float, val staffBottom: Float,
    val header: Bitmap? = null,
)

data class EditorState(
    val title: String,
    val measureCount: Int,
    /** Written measure being edited (index into layout.measures / the MusicXML's measures). */
    val current: Int,
    val box: OmrMeasureBox?,
    val measure: Measure?,
    val notes: List<EditedNote>,
    val edited: Boolean,
    val reviewed: Boolean,
    val selected: Int?,
    val confidences: List<Float>,
    val reviewedSet: Set<Int>,
    val editedSet: Set<Int>,
    val lowThreshold: Float,
    val bpm: Double,
    val canUndo: Boolean,
    val toCheck: Int,
    /** False for songs that didn't come from a PDF, which have no page to show. */
    val hasScan: Boolean,
)

class EditorViewModel(app: Application) : AndroidViewModel(app) {
    private val pianoApp = app as PianoApplication
    private val repo = pianoApp.repository

    private var data: OmrSongData? = null
    private var corrections = ScoreCorrections()
    private val undo = ArrayDeque<ScoreCorrections>()
    private var current = 0
    private var selected: Int? = null

    private val _state = MutableStateFlow<EditorState?>(null)
    val state: StateFlow<EditorState?> = _state.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()
    private val _crop = MutableStateFlow<ScanCrop?>(null)
    val crop: StateFlow<ScanCrop?> = _crop.asStateFlow()
    private val _playing = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = _playing.asStateFlow()
    private val _looping = MutableStateFlow(false)
    val looping: StateFlow<Boolean> = _looping.asStateFlow()

    private var songId = -1L
    private val saveLock = Mutex()
    private var playJob: Job? = null
    private var cropJob: Job? = null

    fun load(id: Long) {
        if (id == songId) return
        songId = id
        viewModelScope.launch {
            try {
                val d = repo.loadOmr(id)
                data = d
                corrections = d.corrections
                // Start at the first measure that still needs a look.
                current = d.layout.measures.indices.firstOrNull { d.layout.isLow(it) && it !in corrections.reviewed } ?: 0
                publish()
                loadCrop()
            } catch (e: Exception) {
                _error.value = e.message ?: "Couldn't open this song"
            }
        }
    }

    private fun measureCount(d: OmrSongData) =
        maxOf(d.layout.measures.size, (d.recognised.measures.maxOfOrNull { it.writtenIndex } ?: -1) + 1)

    private fun notesOf(w: Int): List<EditedNote> {
        val d = data ?: return emptyList()
        return corrections.measures[w] ?: ScoreCorrections.notesOf(d.recognised, w)
    }

    private fun publish() {
        val d = data ?: return
        val notes = notesOf(current)
        if (selected != null && selected!! !in notes.indices) selected = null
        val n = measureCount(d)
        _state.value = EditorState(
            title = d.entity.title,
            measureCount = n,
            current = current,
            box = d.layout.measures.getOrNull(current),
            measure = d.recognised.measures.firstOrNull { it.writtenIndex == current },
            notes = notes,
            edited = current in corrections.measures,
            reviewed = current in corrections.reviewed,
            selected = selected,
            confidences = List(n) { d.layout.measures.getOrNull(it)?.confidence ?: 1f },
            reviewedSet = corrections.reviewed,
            editedSet = corrections.measures.keys,
            lowThreshold = d.layout.lowThreshold,
            bpm = corrections.startBpm ?: d.recognised.tempos.minByOrNull { it.beat }?.bpm ?: Song.DEFAULT_BPM,
            canUndo = undo.isNotEmpty(),
            toCheck = d.layout.measures.indices.count { d.layout.isLow(it) && it !in corrections.reviewed },
            hasScan = d.layout.pages.isNotEmpty(),
        )
    }

    // ------------------------------------------------------------------ navigation

    fun goTo(w: Int) {
        val d = data ?: return
        val target = w.coerceIn(0, measureCount(d) - 1)
        if (target == current) return
        stopPlayback()
        current = target
        selected = null
        publish()
        loadCrop()
    }

    fun next() = goTo(current + 1)
    fun previous() = goTo(current - 1)

    /** Next (or previous) low-confidence measure not yet checked, wrapping around. */
    fun nextToCheck(forward: Boolean = true) {
        val d = data ?: return
        val n = measureCount(d)
        for (step in 1..n) {
            val i = (current + if (forward) step else -step).mod(n)
            if (d.layout.isLow(i) && i !in corrections.reviewed) { goTo(i); return }
        }
    }

    /** "Looks right": mark this measure checked and move to the next one that needs a look. */
    fun acceptAndNext() {
        change(corrections.markReviewed(current))
        val d = data ?: return
        if (d.layout.measures.indices.any { d.layout.isLow(it) && it !in corrections.reviewed }) nextToCheck() else next()
    }

    // ------------------------------------------------------------------ editing

    fun select(i: Int?) {
        selected = i
        publish()
        i?.let { notesOf(current).getOrNull(it)?.let { n -> preview(n.pitch) } }
    }

    private fun setNotes(notes: List<EditedNote>, keepSelected: EditedNote? = null) {
        val sorted = notes.sortedWith(ScoreCorrections.NOTE_ORDER)
        selected = keepSelected?.let { k -> sorted.indexOfFirst { it === k }.takeIf { it >= 0 } }
        change(corrections.withMeasure(current, sorted))
    }

    fun updateSelected(transform: (EditedNote) -> EditedNote) {
        val i = selected ?: return
        val notes = notesOf(current).toMutableList()
        val old = notes.getOrNull(i) ?: return
        val new = runCatching { transform(old) }.getOrNull() ?: return
        val measureLen = _state.value?.measure?.durationBeats ?: 4.0
        if (new.pitch !in 21..108 || new.offsetBeats < -1e-9 || new.offsetBeats >= measureLen - 1e-9) return
        notes[i] = new
        setNotes(notes, new)
        if (new.pitch != old.pitch) preview(new.pitch)
    }

    /** Moves the selected note earlier or later. Past the bar line it goes to the next bar, and the editor follows it. */
    fun moveSelected(beats: Double) {
        val d = data ?: return
        val note = selected?.let(notesOf(current)::getOrNull) ?: return
        val moved = corrections.moveNote(d.recognised, current, note, beats) ?: return
        val crossed = moved.measure != current
        if (crossed) { stopPlayback(); current = moved.measure }
        selected = moved.corrections.measures.getValue(moved.measure).indexOfFirst { it === moved.note }.takeIf { it >= 0 }
        change(moved.corrections)
        if (crossed) loadCrop()
    }

    /** Changes the selected note and every note its hand strikes with it: accents and rolls belong to chords. */
    private fun updateChord(transform: (EditedNote) -> EditedNote) {
        val notes = notesOf(current)
        val sel = selected?.let(notes::getOrNull) ?: return
        var keep = sel
        setNotes(notes.map { n -> if (n.hand == sel.hand && n.offsetBeats == sel.offsetBeats) transform(n).also { if (n === sel) keep = it } else n }, keep)
    }

    /** No accent, then >, then ^, and round again. */
    fun nextAccent() {
        val now = selected?.let(notesOf(current)::getOrNull)?.accent
        val next = when (now) { null -> Accent.NORMAL; Accent.NORMAL -> Accent.STRONG; Accent.STRONG -> null }
        updateChord { n ->
            val plain = n.accent?.removeFrom(n.velocity) ?: n.velocity
            n.copy(accent = next, velocity = next?.applyTo(plain) ?: plain)
        }
    }

    /** Struck together, then rolled up, then rolled down, and round again. */
    fun nextRoll() {
        val now = selected?.let(notesOf(current)::getOrNull)?.roll
        val next = when (now?.down) { null -> Roll(); false -> Roll(down = true); true -> null }
        updateChord { it.copy(roll = next) }
    }

    fun addNote(pitch: Int, offsetBeats: Double, durationBeats: Double, hand: Hand) {
        if (pitch !in 21..108) return
        val n = EditedNote(pitch, offsetBeats, durationBeats, hand)
        setNotes(notesOf(current) + n, n)
        preview(pitch)
    }

    fun deleteAt(i: Int) {
        val notes = notesOf(current).toMutableList()
        if (i !in notes.indices) return
        notes.removeAt(i)
        selected = null
        change(corrections.withMeasure(current, notes))
    }

    fun deleteSelected() {
        val i = selected ?: return
        val notes = notesOf(current).toMutableList()
        if (i !in notes.indices) return
        notes.removeAt(i)
        selected = null
        change(corrections.withMeasure(current, notes))
    }

    /** Back to what the converter recognised for this measure. */
    fun revertMeasure() {
        selected = null
        change(corrections.withoutMeasure(current))
    }

    fun setTempo(bpm: Double) {
        val d = data ?: return
        val original = d.recognised.tempos.minByOrNull { it.beat }?.bpm ?: Song.DEFAULT_BPM
        val v = bpm.coerceIn(20.0, 300.0)
        change(corrections.copy(startBpm = if (kotlin.math.abs(v - original) < 0.01) null else v))
    }

    fun undo() {
        val prev = undo.removeLastOrNull() ?: return
        corrections = prev
        selected = null
        publish()
        save()
    }

    private fun change(c: ScoreCorrections) {
        if (c == corrections) { publish(); return }
        undo.addLast(corrections)
        if (undo.size > 100) undo.removeFirst()
        corrections = c
        publish()
        save()
    }

    /** Every change is saved straight away, so a fix is never lost and only has to be made once. */
    private fun save() {
        val d = data ?: return
        val snapshot = corrections
        pianoApp.appScope.launch { saveLock.withLock { runCatching { repo.saveCorrections(d, snapshot) } } }
    }

    // ------------------------------------------------------------------ sound

    private fun preview(pitch: Int) {
        viewModelScope.launch {
            val p = pianoApp.player.await() ?: return@launch
            p.previewNoteOn(pitch)
            delay(450)
            p.previewNoteOff(pitch)
        }
    }

    fun toggleLoop() { _looping.value = !_looping.value; if (_playing.value) playMeasure() }

    /** Plays the current measure as corrected (with a beat of lead-in), once or looping. */
    fun playMeasure() {
        val d = data ?: return
        playJob?.cancel()
        playJob = viewModelScope.launch {
            val p: Player = pianoApp.player.await() ?: return@launch
            val song = corrections.applyTo(d.recognised)
            val perf = song.measures.firstOrNull { it.writtenIndex == current } ?: return@launch
            val timeline = Timeline(song)
            p.pause()
            p.setMuted(Hand.RIGHT, false); p.setMuted(Hand.LEFT, false)
            p.load(timeline)
            p.setSpeed(1f)
            _playing.value = true
            if (_looping.value) {
                p.setLoop(perf.index..perf.index)
                p.play()
                return@launch
            }
            p.setLoop(null)
            val start = timeline.measureStartMs[perf.index]
            val end = timeline.measureEndMs(perf.index)
            p.playFrom(start, countInBars = 0, leadInMs = 0.0)
            delay((end - start + 250).toLong().coerceAtMost(20_000))
            p.pause()
            _playing.value = false
        }
    }

    fun stopPlayback() {
        playJob?.cancel()
        viewModelScope.launch {
            pianoApp.player.await()?.let { it.setLoop(null); it.pause() }
            _playing.value = false
        }
    }

    // ------------------------------------------------------------------ scan

    private fun loadCrop() {
        val d = data ?: return
        val box = d.layout.measures.getOrNull(current)
        cropJob?.cancel()
        if (box == null || box.page !in d.layout.pages.indices) { _crop.value = null; return }
        val page = d.layout.pages[box.page]
        cropJob = viewModelScope.launch {
            _crop.value = withContext(Dispatchers.IO) {
                runCatching {
                    @Suppress("DEPRECATION") // the String-only overload needs API 31
                    val decoder = BitmapRegionDecoder.newInstance(page.image.absolutePath, false)!!
                    try {
                        val pw = decoder.width
                        val ph = decoder.height
                        // Show the measure with context either side, at least ~900 px wide.
                        val want = maxOf(box.w * 2.2, 900.0).toInt().coerceAtMost(pw)
                        var left = (box.x + box.w / 2 - want / 2).coerceIn(0, maxOf(0, pw - want))
                        val right = (left + want).coerceAtMost(pw)
                        left = maxOf(0, right - want)
                        val top = box.y.coerceIn(0, ph - 1)
                        val bottom = (box.y + box.h).coerceIn(top + 1, ph)
                        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
                        val bmp = decoder.decodeRegion(Rect(left, top, right, bottom), opts)
                        // First bar of this line: same page and same staff position.
                        val measures = d.layout.measures
                        var first = current
                        while (first > 0 && measures[first - 1].page == box.page &&
                            kotlin.math.abs(measures[first - 1].staffTop - box.staffTop) < 8) first--
                        val header = if (first == current || measures[first].x >= left) null else {
                            val fb = measures[first]
                            // Width from the key: clef ~5 staff spaces, ~1.1 per sharp or flat, plus the time
                            // signature on the first line. A grand staff is ~11 spaces tall.
                            val space = (box.staffBottom - box.staffTop) / 11.0
                            val fifths = d.recognised.measures.firstOrNull { it.writtenIndex == first }?.keySignature?.fifths ?: 0
                            val spaces = 5.0 + 1.1 * kotlin.math.abs(fifths) + (if (first == 0) 3.0 else 0.0)
                            val hw = minOf(fb.w * 0.7, space * spaces).toInt().coerceAtLeast(40)
                            val hx = fb.x.coerceIn(0, pw - 1)
                            runCatching { decoder.decodeRegion(Rect(hx, top, (hx + hw).coerceAtMost(pw), bottom), opts) }.getOrNull()
                        }
                        ScanCrop(bmp, (box.x - left).toFloat(), (box.x + box.w - left).toFloat(),
                            (box.staffTop - top).toFloat(), (box.staffBottom - top).toFloat(), header)
                    } finally {
                        decoder.recycle()
                    }
                }.getOrNull()
            }
        }
    }

    override fun onCleared() {
        playJob?.cancel()
        pianoApp.appScope.launch { pianoApp.player.await()?.let { it.setLoop(null); it.pause() } }
    }
}
