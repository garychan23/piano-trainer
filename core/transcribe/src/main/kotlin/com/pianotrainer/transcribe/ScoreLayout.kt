package com.pianotrainer.transcribe

import com.pianotrainer.model.Accent
import com.pianotrainer.model.Hand
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/*
 * Page layout for a [Score]: turns written music into simple marks (font glyphs, lines, beams, ties,
 * text) that any canvas can draw. All positions are in staff spaces, the gap between two staff lines,
 * with y pointing down. Glyphs come from a SMuFL music font (Bravura), whose em is four staff spaces.
 */

sealed interface Mark {
    /** A music-font glyph with its origin at ([x], [y]). [scale] is 1 for full size. */
    data class Glyph(val code: Int, val x: Float, val y: Float, val scale: Float = 1f, val sourceId: Int = -1) : Mark
    data class Line(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val width: Float) : Mark
    /** A beam: a bar [thickness] tall whose top edge runs from ([x1], [y1]) to ([x2], [y2]). */
    data class Beam(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val thickness: Float) : Mark
    /** A tie from ([x1], [y1]) to ([x2], [y2]) bulging by [bulge] (negative is up). */
    data class Tie(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val bulge: Float) : Mark
    /** The wavy line of a rolled chord: runs down from [top] to [bottom], centred on [x]. [arrow] points it downwards. */
    data class Wiggle(val x: Float, val top: Float, val bottom: Float, val arrow: Boolean) : Mark {
        /** Points along the wave, close enough together to join with straight lines. */
        fun points(): List<Pair<Float, Float>> {
            val waves = max(1, Math.round((bottom - top) / WAVE))
            val steps = waves * 8
            return (0..steps).map { i -> x + AMPLITUDE * sin(i * Math.PI / 4).toFloat() to top + (bottom - top) * i / steps }
        }

        companion object {
            const val WAVE = 1f
            const val AMPLITUDE = 0.24f
            const val WIDTH = 0.2f
        }
    }
    data class Text(val text: String, val x: Float, val y: Float, val size: Float, val align: Align = Align.LEFT, val bold: Boolean = false, val italic: Boolean = false) : Mark
}

enum class Align { LEFT, CENTER, RIGHT }

/** Where a note head is, for taps. */
data class NoteSpot(val sourceId: Int, val pitch: Int, val x: Float, val y: Float)

/** Where a bar is, for following playback, and where each moment in it is, as ticks from its start and x. */
data class MeasureSpot(val index: Int, val x: Float, val width: Float, val columns: List<Pair<Int, Float>> = emptyList(), val ticks: Int = 0)

/** A place on a staff: a moment in a bar and a line or space ([diatonic] as in [Spelling.diatonic]). */
data class StaffPlace(val measure: Int, val tick: Int, val hand: Hand, val diatonic: Int)

class LaidSystem(
    val top: Float, val height: Float, val marks: List<Mark>, val notes: List<NoteSpot>, val measures: List<MeasureSpot>,
    /** The top lines of the two staves. */
    private val staffTops: List<Float> = emptyList(),
    private val clefs: List<Clef> = emptyList(),
) {
    /** The place under a tap, to the nearest [grid] ticks, or null outside the bars. */
    fun placeAt(x: Float, y: Float, grid: Int): StaffPlace? {
        val m = measures.firstOrNull { x >= it.x && x < it.x + it.width } ?: return null
        val staff = staffTops.indices.minByOrNull { abs(y - (staffTops[it] + 2)) } ?: return null
        val diatonic = clefs[staff].bottomLine + Math.round((staffTops[staff] + 4 - y) * 2)
        val middle = x - 0.6f // taps aim at the middle of a note head, columns are its left edge
        val near = m.columns.minByOrNull { abs(it.second - middle) }
        val tick = if (near != null && abs(near.second - middle) < 1.1f) near.first else {
            val points = (listOf(0 to m.x + 1f) + m.columns + (m.ticks to m.x + m.width)).distinctBy { it.first }
            val after = points.indexOfFirst { it.second > middle }.let { if (it < 0) points.lastIndex else it.coerceAtLeast(1) }
            val (t0, x0) = points[after - 1]
            val (t1, x1) = points[after]
            val exact = t0 + (t1 - t0) * ((middle - x0) / (x1 - x0).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
            Math.round(exact / grid) * grid
        }
        return StaffPlace(m.index, tick.coerceIn(0, max(0, m.ticks - grid)), Hand.entries[staff], diatonic)
    }
}

/** [systems] stack down the page from y = 0; [header] holds the title above the first one. */
class LaidScore(val width: Float, val height: Float, val header: List<Mark>, val systems: List<LaidSystem>)

class ScoreLayout(private val score: Score, private val width: Float, private val withTitle: Boolean = true) {
    private val margin = 1.5f
    private val fifths = score.fifths
    private val ts = score.timeSignature

    fun layOut(): LaidScore {
        val header = mutableListOf<Mark>()
        var y = 1f
        if (withTitle) {
            header += Mark.Text(score.title, width / 2, 4f, 3f, Align.CENTER, bold = true)
            score.composer?.let { header += Mark.Text(it, width - margin, 6.4f, 1.7f, Align.RIGHT, italic = true) }
            y = if (score.composer != null) 7f else 5.5f
        }
        val boxes = score.measures.map(::MeasureBox)
        val systems = mutableListOf<LaidSystem>()
        var i = 0
        while (i < boxes.size) {
            val lead = leadWidth(first = i == 0)
            val room = width - 2 * margin - BRACE - lead
            var n = 0
            var used = 0f
            while (i + n < boxes.size && (n == 0 || used + boxes[i + n].natural <= room)) { used += boxes[i + n].natural; n++ }
            val isLast = i + n == boxes.size
            val sys = drawSystem(boxes.subList(i, i + n), i, y, lead, room, used, isLast)
            systems += sys
            y += sys.height + SYSTEM_GAP
            i += n
        }
        return LaidScore(width, y, header, systems)
    }

    // ------------------------------------------------------------------ horizontal spacing

    /** One event's place in a column, with how far it reaches left and right of the column's x. */
    private inner class MeasureBox(val m: ScoreMeasure) {
        val ticks: List<Int> = m.staves.flatten().flatMap { it.events }.filter { !it.hidden && !it.measureRest }.map { it.tick }.distinct().sorted()
        private val left = FloatArray(ticks.size)
        private val right = FloatArray(ticks.size)
        private val ideal = FloatArray(ticks.size)

        init {
            for (lines in m.staves) for (line in lines) for (e in line.events) {
                if (e.hidden || e.measureRest) continue
                val c = ticks.binarySearch(e.tick)
                left[c] = max(left[c], accidentalWidth(lines, e.tick) + (if (e.roll != null) ROLL_ADVANCE else 0f) + e.graces.sumOf { GRACE_ADVANCE + if (it.showAccidental) 0.8 else 0.0 }.toFloat())
                var r = if (e.value.type == NoteType.WHOLE) 1.7f else HEAD
                if (e.value.dotted) r += 0.8f
                if (lines.size > 1) r += 0.6f
                if (hasSecond(e.notes)) r += 1f
                if (!e.isRest && e.beamGroup < 0 && e.value.type.flags > 0) r += 0.7f
                right[c] = max(right[c], r)
            }
            for (c in ticks.indices) {
                val dur = (if (c + 1 < ticks.size) ticks[c + 1] else m.ticks) - ticks[c]
                ideal[c] = 2.1f + 1.15f * (ln(dur / 6f) / ln(2f)).coerceIn(-0.6f, 5f)
            }
        }

        private val startPad = if (ticks.isEmpty()) 1f else 1f + left[0]
        val natural: Float = widthAt(1f)

        fun widthAt(stretch: Float): Float = if (ticks.isEmpty()) max(6f, 7f * stretch) else positions(stretch).second

        /** Column positions from the bar's left edge, and the bar's width. */
        fun positions(stretch: Float): Pair<FloatArray, Float> {
            val x = FloatArray(ticks.size)
            var at = startPad
            for (c in ticks.indices) {
                x[c] = at
                val need = right[c] + 0.35f + if (c + 1 < ticks.size) left[c + 1] else 0.4f
                at += max(ideal[c] * stretch, need)
            }
            return x to max(at, 5f)
        }

        fun xs(width: Float): FloatArray {
            // Find the stretch that fills the width exactly.
            var lo = 0.2f
            var hi = 12f
            repeat(24) { val mid = (lo + hi) / 2; if (positions(mid).second < width) lo = mid else hi = mid }
            val (x, w) = positions(lo)
            // A bar too full for the line: squeeze it rather than run off the page.
            return if (w > width + 0.05f) FloatArray(x.size) { x[it] * width / w } else x
        }
    }

    private fun hasSecond(notes: List<ScoreNote>) = notes.zipWithNext().any { (a, b) -> b.spelling.diatonic - a.spelling.diatonic <= 1 }

    private fun accidentalWidth(lines: List<VoiceLine>, tick: Int): Float {
        val notes = lines.flatMap { it.events }.filter { it.tick == tick }.flatMap { it.notes }.filter { it.showAccidental }
        return if (notes.isEmpty()) 0f else (accidentalColumns(notes).maxOf { it.second } + 1) * ACC_ADVANCE + 0.15f
    }

    /** Stacks accidentals into columns so close ones don't overlap; column 0 is next to the notes. */
    private fun accidentalColumns(notes: List<ScoreNote>): List<Pair<ScoreNote, Int>> {
        val lowestInColumn = mutableListOf<Int>()
        return notes.distinctBy { it.spelling }.sortedByDescending { it.spelling.diatonic }.map { n ->
            var c = lowestInColumn.indexOfFirst { it - n.spelling.diatonic >= 6 }
            if (c < 0) { c = lowestInColumn.size; lowestInColumn += 0 }
            lowestInColumn[c] = n.spelling.diatonic
            n to c
        }
    }

    private fun leadWidth(first: Boolean): Float = 3.6f + abs(fifths) * 1f + (if (fifths != 0) 0.6f else 0f) + if (first) (if (ts.numerator > 9) 4f else 2.6f) else 0f

    // ------------------------------------------------------------------ drawing one system

    private fun drawSystem(boxes: List<MeasureBox>, firstIndex: Int, top: Float, lead: Float, room: Float, natural: Float, isLast: Boolean): LaidSystem {
        val staffs = score.clefs.map { StaffPen(it.bottomLine) }
        val x0 = margin + BRACE
        // Fill the line, except that a short last line keeps its natural spacing.
        val target = if (isLast && natural < room * 0.72f) natural else room
        val widths = FloatArray(boxes.size)
        run {
            var lo = 0.2f
            var hi = 12f
            repeat(24) { val mid = (lo + hi) / 2; if (boxes.sumOf { it.widthAt(mid).toDouble() } < target) lo = mid else hi = mid }
            boxes.forEachIndexed { k, b -> widths[k] = b.widthAt(lo) }
            val sum = widths.sum()
            if (sum > target) for (k in widths.indices) widths[k] *= target / sum
        }
        val barXs = FloatArray(boxes.size + 1)
        barXs[0] = x0 + lead
        for (k in boxes.indices) barXs[k + 1] = barXs[k] + widths[k]
        val endX = barXs.last()

        val open = List(2) { HashMap<Int, OpenTie>() } // pitch -> tie waiting for its other end
        boxes.forEachIndexed { k, b ->
            val xs = b.xs(widths[k])
            b.m.staves.forEachIndexed { s, lines -> staffs[s].measure(b, lines, barXs[k], widths[k], xs, open[s], startOfLine = barXs[0]) }
        }
        // Ties that continue on the next line.
        open.forEachIndexed { s, map -> map.values.forEach { staffs[s].tie(it.x, it.y, endX - 0.2f, it.y, it.up) } }

        val above = max(1.5f, -staffs[0].minY) + (if (firstIndex == 0) 3.2f else 1.6f) + if (score.ottava) OTTAVA_ROOM else 0f
        val gap = max(5.5f, (staffs[0].maxY - 4f).coerceAtLeast(0f) + (-staffs[1].minY).coerceAtLeast(0f) + 1.6f)
        val y1 = top + above
        val y2 = y1 + 4f + gap
        val bottom = y2 + max(5f, staffs[1].maxY + 0.5f)

        val marks = mutableListOf<Mark>()
        for (sy in listOf(y1, y2)) for (l in 0..4) marks += Mark.Line(x0, sy + l, endX, sy + l, STAFF_LINE)
        marks += Mark.Line(x0, y1, x0, y2 + 4, BAR_LINE)
        val braceHeight = y2 + 4 - y1
        marks += Mark.Glyph(Smufl.BRACE, x0 - 0.25f - 0.28f * braceHeight / 4f, y2 + 4, braceHeight / 4f)
        for (k in 1..boxes.size) {
            if (k == boxes.size && isLast) {
                marks += Mark.Line(endX - 0.95f, y1, endX - 0.95f, y2 + 4, BAR_LINE)
                marks += Mark.Line(endX - 0.25f, y1, endX - 0.25f, y2 + 4, 0.5f)
            } else {
                marks += Mark.Line(barXs[k], y1, barXs[k], y2 + 4, BAR_LINE)
            }
        }
        listOf(y1, y2).zip(score.clefs).forEach { (sy, clef) ->
            val treble = clef != Clef.BASS
            var x = x0 + 0.6f
            marks += when (clef) {
                Clef.BASS -> Mark.Glyph(Smufl.F_CLEF, x, sy + 1)
                Clef.TREBLE, Clef.TREBLE_8VA -> Mark.Glyph(Smufl.G_CLEF, x, sy + 3)
                Clef.TREBLE_8VB -> Mark.Glyph(Smufl.G_CLEF_8VB, x, sy + 3)
            }
            x += 3f
            val positions = if (fifths > 0) SHARP_POSITIONS else FLAT_POSITIONS
            for (j in 0 until abs(fifths)) {
                marks += Mark.Glyph(if (fifths > 0) Smufl.SHARP else Smufl.FLAT, x, sy + positions[j] + if (treble) 0f else 1f)
                x += 1f
            }
            if (fifths != 0) x += 0.6f
            if (firstIndex == 0) {
                val top = "${ts.numerator}"
                val bottom = "${ts.denominator}"
                val wide = max(top.length, bottom.length)
                for ((digits, dy) in listOf(top to 1f, bottom to 3f)) digits.forEachIndexed { i, d ->
                    marks += Mark.Glyph(Smufl.TIME_0 + (d - '0'), x + (wide - digits.length) * 0.75f + i * 1.45f, sy + dy)
                }
            }
        }
        if (firstIndex == 0) {
            val ty = y1 + min(-1.8f, staffs[0].minY - 0.8f) - if (score.ottava) OTTAVA_ROOM else 0f
            marks += Mark.Glyph(Smufl.MET_QUARTER, x0 + 0.6f, ty, 0.75f)
            val dot = ts.isCompound
            if (dot) marks += Mark.Glyph(Smufl.DOT, x0 + 1.9f, ty, 0.8f)
            val bpm = Math.round(if (dot) score.quarterBpm / 1.5 else score.quarterBpm)
            marks += Mark.Text("= $bpm", x0 + if (dot) 2.7f else 2.1f, ty + 0.1f, 1.8f)
        } else {
            marks += Mark.Text("${boxes[0].m.number}", x0, y1 - 1f, 1.4f, italic = true)
        }
        if (score.ottava) marks += ottavaLine(barXs[0] + 0.5f, endX - 0.6f, y1 + min(-1.2f, staffs[0].minY - 0.6f), isLast)
        marks += staffs[0].marksAt(y1)
        marks += staffs[1].marksAt(y2)
        val rolls = staffs.map { it.rolls }
        for ((s, sy) in listOf(y1, y2).withIndex()) for (r in rolls[s]) {
            // A roll through both hands is one long sign, drawn once.
            val other = if (r.across) rolls[1 - s].firstOrNull { it.across && it.tick == r.tick } else null
            when {
                other == null -> marks += Mark.Wiggle(r.x, sy + r.top, sy + r.bottom, r.down)
                s == 0 -> marks += Mark.Wiggle(min(r.x, other.x), y1 + r.top, y2 + other.bottom, r.down)
            }
        }
        return LaidSystem(
            top, bottom - top, marks,
            staffs[0].spots.map { it.copy(y = it.y + y1) } + staffs[1].spots.map { it.copy(y = it.y + y2) },
            boxes.indices.map { k ->
                val xs = boxes[k].xs(widths[k])
                MeasureSpot(firstIndex + k, barXs[k], widths[k], boxes[k].ticks.mapIndexed { c, t -> t to barXs[k] + xs[c] }, boxes[k].m.ticks)
            },
            listOf(y1, y2), score.clefs,
        )
    }

    /** "8va" and a dashed line over the whole system, closed with a hook where the music ends. */
    private fun ottavaLine(from: Float, to: Float, y: Float, close: Boolean): List<Mark> = buildList {
        add(Mark.Glyph(Smufl.OTTAVA_ALTA, from, y))
        val top = y - 1.1f
        var x = from + 3.5f
        while (x < to) { add(Mark.Line(x, top, min(x + 0.8f, to), top, STAFF_LINE)); x += 1.4f }
        if (close) add(Mark.Line(to, top, to, y, STAFF_LINE))
    }

    /** A roll sign on one staff; [tick] counts from the start of the piece. */
    private class RollMark(val tick: Int, val x: Float, val top: Float, val bottom: Float, val down: Boolean, val across: Boolean)

    private class OpenTie(val x: Float, val y: Float, val up: Boolean)

    // ------------------------------------------------------------------ drawing on one staff

    /** Collects marks for one staff with y = 0 on its top line. [bottomLine] is the diatonic number of its lowest line. */
    private inner class StaffPen(private val bottomLine: Int) {
        private val marks = mutableListOf<Mark>()
        val spots = mutableListOf<NoteSpot>()
        val rolls = mutableListOf<RollMark>()
        var minY = 0f
            private set
        var maxY = 4f
            private set

        private fun reach(y: Float) { minY = min(minY, y); maxY = max(maxY, y) }
        private fun yOf(n: ScoreNote): Float = 4f - (n.spelling.diatonic - bottomLine) / 2f

        fun marksAt(top: Float): List<Mark> = marks.map {
            when (it) {
                is Mark.Glyph -> it.copy(y = it.y + top)
                is Mark.Line -> it.copy(y1 = it.y1 + top, y2 = it.y2 + top)
                is Mark.Beam -> it.copy(y1 = it.y1 + top, y2 = it.y2 + top)
                is Mark.Tie -> it.copy(y1 = it.y1 + top, y2 = it.y2 + top)
                is Mark.Text -> it.copy(y = it.y + top)
                is Mark.Wiggle -> it.copy(top = it.top + top, bottom = it.bottom + top)
            }
        }

        fun tie(x1: Float, y1: Float, x2: Float, y2: Float, up: Boolean) {
            val bulge = (0.35f + abs(x2 - x1) * 0.05f).coerceAtMost(1.1f) * if (up) -1 else 1
            marks += Mark.Tie(x1, y1, x2, y2, bulge)
            reach(y1 + bulge)
        }

        fun measure(box: MeasureBox, lines: List<VoiceLine>, x: Float, width: Float, xs: FloatArray, open: HashMap<Int, OpenTie>, startOfLine: Float) {
            if (lines.all { l -> l.events.all { it.measureRest } }) {
                marks += Mark.Glyph(Smufl.REST_WHOLE, x + width / 2 - 0.56f, 1f)
                return
            }
            fun colX(tick: Int) = x + xs[box.ticks.binarySearch(tick)]
            for (tick in lines.flatMap { it.events }.map { it.tick }.distinct()) {
                accidentals(lines.flatMap { it.events }.filter { it.tick == tick }.flatMap { it.notes }.filter { it.showAccidental }, colX2(box, tick, ::colX))
            }
            for (line in lines) {
                val forced = if (lines.size == 1) null else line.voice == 1
                val upFor = stemDirections(line.events, forced)
                val drawn = line.events.mapIndexed { i, e ->
                    if (e.hidden || e.measureRest) null
                    else chord(e, colX(e.tick) + voiceShift(lines, line, e), upFor[i], lines.size > 1, line.voice, open, startOfLine)
                }
                beamsAndFlags(line.events, drawn)
                tuplets(line.events, drawn)
                line.events.forEachIndexed { i, e -> drawn[i]?.let { d -> e.accent?.let { a -> accent(a, d, lines.size > 1, line.voice, e) } } }
            }
            // One sign for everything the hand rolls, also when it is written as two voices.
            lines.flatMap { it.events }.filter { it.roll != null && it.notes.isNotEmpty() }.groupBy { it.tick }.forEach { (tick, together) ->
                val ys = together.flatMap { it.notes }.map(::yOf)
                val r = together[0].roll!!
                val left = colX(tick) - accidentalWidth(lines, tick) - (if (together.any { hasSecond(it.notes) }) HEAD else 0f) - 0.75f
                rolls += RollMark(box.m.start + tick, left, ys.min() - 0.6f, ys.max() + 0.6f, r.down, r.acrossHands)
            }
        }

        /** The sign goes by the note heads, away from the stem and outside the staff. */
        private fun accent(a: Accent, d: Drawn, twoVoices: Boolean, voice: Int, e: ScoreEvent) {
            val above = if (twoVoices) voice == 1 else !d.up || e.value.type == NoteType.WHOLE
            // In two voices the sign is on the stem's side, past its end.
            val edge = if (above) min(if (d.up) d.tip else d.top - 0.5f, 0f) else max(if (d.up) d.bottom + 0.5f else d.tip, 4f)
            val y = if (above) edge - 0.5f else edge + 0.5f
            val code = when (a) {
                Accent.NORMAL -> if (above) Smufl.ACCENT_ABOVE else Smufl.ACCENT_BELOW
                Accent.STRONG -> if (above) Smufl.MARCATO_ABOVE else Smufl.MARCATO_BELOW
            }
            marks += Mark.Glyph(code, d.x + if (a == Accent.NORMAL) -0.09f else 0.12f, y)
            reach(if (above) y - 1.2f else y + 1.2f)
        }

        private fun colX2(box: MeasureBox, tick: Int, colX: (Int) -> Float): Float = if (box.ticks.binarySearch(tick) >= 0) colX(tick) else 0f

        /** Moves the lower voice's notes aside where they would sit on top of the upper voice's. */
        private fun voiceShift(lines: List<VoiceLine>, line: VoiceLine, e: ScoreEvent): Float {
            if (lines.size < 2 || line.voice != 2 || e.isRest) return 0f
            val other = lines.first { it.voice == 1 }.events.firstOrNull { it.tick == e.tick && !it.isRest } ?: return 0f
            val top = e.notes.last().spelling.diatonic
            val low = other.notes.first().spelling.diatonic
            return if (low - top <= 1) (if (other.value.type == NoteType.WHOLE) 1.6f else 1.1f) else 0f
        }

        private fun stemDirections(events: List<ScoreEvent>, forced: Boolean?): List<Boolean> {
            if (forced != null) return events.map { forced }
            fun up(notes: List<ScoreNote>): Boolean {
                val ys = notes.map(::yOf)
                return ys.max() - 2f > 2f - ys.min()
            }
            val byBeam = events.filter { it.beamGroup >= 0 }.groupBy { it.beamGroup }.mapValues { (_, g) -> up(g.flatMap { it.notes }) }
            return events.map { e -> byBeam[e.beamGroup] ?: (!e.isRest && up(e.notes)) }
        }

        private fun accidentals(notes: List<ScoreNote>, x: Float) {
            for ((n, col) in accidentalColumns(notes)) {
                marks += Mark.Glyph(accidentalGlyph(n.spelling.alter), x - (col + 1) * ACC_ADVANCE - 0.1f, yOf(n))
            }
        }

        private fun accidentalGlyph(alter: Int) = when (alter) {
            -2 -> Smufl.DOUBLE_FLAT; -1 -> Smufl.FLAT; 1 -> Smufl.SHARP; 2 -> Smufl.DOUBLE_SHARP; else -> Smufl.NATURAL
        }

        inner class Drawn(val x: Float, val up: Boolean, val top: Float, val bottom: Float, val stemX: Float) {
            /** Where the stem's free end goes if it isn't beamed. */
            val tip: Float = if (up) min(top - STEM, 2f) else max(bottom + STEM, 2f)
        }

        private fun chord(e: ScoreEvent, x: Float, up: Boolean, twoVoices: Boolean, voice: Int, open: HashMap<Int, OpenTie>, startOfLine: Float): Drawn {
            if (e.isRest) {
                val shift = if (!twoVoices) 0f else if (voice == 1) -2f else 2f
                val (code, y) = when (e.value.type) {
                    NoteType.WHOLE -> Smufl.REST_WHOLE to 1f
                    NoteType.HALF -> Smufl.REST_HALF to 2f
                    NoteType.QUARTER -> Smufl.REST_QUARTER to 2f
                    NoteType.EIGHTH -> Smufl.REST_8 to 2f
                    NoteType.SIXTEENTH -> Smufl.REST_16 to 2f
                    NoteType.THIRTY_SECOND -> Smufl.REST_32 to 2f
                }
                marks += Mark.Glyph(code, x, y + shift)
                if (e.value.dotted) marks += Mark.Glyph(Smufl.DOT, x + 1.4f, 1.5f + shift)
                reach(y + shift - 1.5f); reach(y + shift + 1.5f)
                return Drawn(x, up, 1f + shift, 3f + shift, x + 0.5f)
            }
            val code = when (e.value.type) { NoteType.WHOLE -> Smufl.HEAD_WHOLE; NoteType.HALF -> Smufl.HEAD_HALF; else -> Smufl.HEAD_BLACK }
            val headWidth = if (e.value.type == NoteType.WHOLE) 1.69f else HEAD
            val stemX = if (up) x + headWidth - STEM_LINE / 2 else x + STEM_LINE / 2
            // Notes a step apart can't share a side of the stem.
            val ordered = if (up) e.notes else e.notes.reversed()
            var lastDiatonic = Int.MIN_VALUE
            var lastFlipped = false
            val ys = e.notes.map(::yOf)
            var rightEdge = x + headWidth
            val headXs = HashMap<ScoreNote, Float>()
            for (n in ordered) {
                val flip = lastDiatonic != Int.MIN_VALUE && abs(n.spelling.diatonic - lastDiatonic) <= 1 && !lastFlipped
                val hx = if (!flip) x else if (up) x + headWidth - STEM_LINE else x - headWidth + STEM_LINE
                headXs[n] = hx
                rightEdge = max(rightEdge, hx + headWidth)
                lastDiatonic = n.spelling.diatonic
                lastFlipped = flip
                val y = yOf(n)
                marks += Mark.Glyph(code, hx, y, 1f, n.sourceId)
                spots += NoteSpot(n.sourceId, n.pitch, hx + headWidth / 2, y)
                ledger(hx, headWidth, y)
            }
            if (e.value.dotted) e.notes.map { val y = yOf(it); if (y % 1f == 0f) y - 0.5f else y }.distinct().forEach { marks += Mark.Glyph(Smufl.DOT, rightEdge + 0.35f, it) }
            graces(e, x)

            // Ties curve away from the stem; in a chord the outer ones curve outwards.
            e.notes.forEachIndexed { i, n ->
                val y = yOf(n)
                val curveUp = if (twoVoices) voice == 1 else if (e.notes.size == 1) !up else i >= e.notes.size / 2
                val edge = if (curveUp) -0.65f else 0.65f
                val hx = headXs.getValue(n)
                if (n.tieStop) {
                    val from = open.remove(n.pitch)
                    if (from != null) tie(from.x, from.y, hx + 0.35f, from.y, from.up)
                    else tie(startOfLine - 0.6f, y + edge, hx + 0.35f, y + edge, curveUp)
                }
                if (n.tieStart) open[n.pitch] = OpenTie(hx + headWidth - 0.35f, y + edge, curveUp)
            }
            reach(ys.min() - 0.6f)
            reach(ys.max() + 0.6f)
            return Drawn(x, up, ys.min(), ys.max(), stemX)
        }

        private fun ledger(x: Float, w: Float, y: Float) {
            var l = -1f
            while (l >= y - 0.01f) { marks += Mark.Line(x - 0.4f, l, x + w + 0.4f, l, LEDGER_LINE); l -= 1f }
            l = 5f
            while (l <= y + 0.01f) { marks += Mark.Line(x - 0.4f, l, x + w + 0.4f, l, LEDGER_LINE); l += 1f }
        }

        private fun graces(e: ScoreEvent, x: Float) {
            var gx = x - 0.3f - e.notes.count { it.showAccidental }.coerceAtMost(1) * ACC_ADVANCE
            for (g in e.graces.reversed()) {
                gx -= GRACE_ADVANCE
                val y = yOf(g)
                marks += Mark.Glyph(Smufl.HEAD_BLACK, gx, y, GRACE, g.sourceId)
                spots += NoteSpot(g.sourceId, g.pitch, gx + 0.35f, y)
                val sx = gx + HEAD * GRACE - 0.05f
                marks += Mark.Line(sx, y - 0.1f, sx, y - 2.3f, 0.1f)
                marks += Mark.Glyph(Smufl.FLAG_8_UP, sx - 0.05f, y - 2.3f, GRACE)
                marks += Mark.Line(sx - 0.7f, y - 1f, sx + 0.7f, y - 2f, 0.1f)
                ledger(gx, HEAD * GRACE, y)
                if (g.showAccidental) { gx -= 0.8f; marks += Mark.Glyph(accidentalGlyph(g.spelling.alter), gx, y, GRACE) }
                reach(y - 2.6f); reach(y + 0.5f)
            }
        }

        private fun beamsAndFlags(events: List<ScoreEvent>, drawn: List<Drawn?>) {
            for ((i, e) in events.withIndex()) {
                val d = drawn[i] ?: continue
                if (e.isRest || e.beamGroup >= 0 || e.value.type == NoteType.WHOLE) continue
                val extra = if (e.value.type == NoteType.THIRTY_SECOND) (if (d.up) -0.75f else 0.75f) else 0f
                val tip = d.tip + extra
                marks += Mark.Line(d.stemX, if (d.up) d.bottom - 0.15f else d.top + 0.15f, d.stemX, tip, STEM_LINE)
                val flag = when (e.value.type) {
                    NoteType.EIGHTH -> if (d.up) Smufl.FLAG_8_UP else Smufl.FLAG_8_DOWN
                    NoteType.SIXTEENTH -> if (d.up) Smufl.FLAG_16_UP else Smufl.FLAG_16_DOWN
                    NoteType.THIRTY_SECOND -> if (d.up) Smufl.FLAG_32_UP else Smufl.FLAG_32_DOWN
                    else -> 0
                }
                if (flag != 0) marks += Mark.Glyph(flag, d.stemX - STEM_LINE / 2, tip)
                reach(tip)
            }
            events.indices.filter { events[it].beamGroup >= 0 }.groupBy { events[it].beamGroup }.values.forEach { idx -> beam(idx.map { events[it] }, idx.map { drawn[it]!! }) }
        }

        private fun beam(events: List<ScoreEvent>, d: List<Drawn>) {
            val up = d[0].up
            val dir = if (up) -1f else 1f
            val first = d.first()
            val last = d.last()
            val levels = events.maxOf { it.value.type.flags }
            val stem = STEM - 0.5f + (levels - 1) * 0.6f
            // The beam follows the outline of the notes, but only gently.
            fun outer(x: Drawn) = if (up) x.top else x.bottom
            val slope = ((outer(last) - outer(first)) * 0.4f).coerceIn(-1.2f, 1.2f) / (last.stemX - first.stemX).coerceAtLeast(0.5f)
            fun at(x: Float, base: Float) = base + (x - first.stemX) * slope
            // Far enough out that every stem has at least its minimum length.
            val base = d.map { outer(it) + dir * stem - (it.stemX - first.stemX) * slope }.let { if (up) it.min() else it.max() }
            val reachMiddle = if (up) min(base, 2f) else max(base, 2f)
            val b = reachMiddle
            for (n in d) marks += Mark.Line(n.stemX, if (up) n.bottom - 0.15f else n.top + 0.15f, n.stemX, at(n.stemX, b) + dir * -0.05f, STEM_LINE)
            for (level in 0 until levels) {
                val off = -dir * level * 0.75f - if (up) 0f else BEAM
                var i = 0
                while (i < events.size) {
                    if (events[i].value.type.flags <= level) { i++; continue }
                    var j = i
                    while (j + 1 < events.size && events[j + 1].value.type.flags > level) j++
                    var x1 = d[i].stemX - STEM_LINE / 2
                    var x2 = d[j].stemX + STEM_LINE / 2
                    if (i == j) { if (i == 0) x2 = x1 + 1.1f else x1 = x2 - 1.1f } // a stub beside a longer note
                    marks += Mark.Beam(x1, at(x1, b) + off, x2, at(x2, b) + off, BEAM)
                    i = j + 1
                }
            }
            reach(at(first.stemX, b)); reach(at(last.stemX, b))
        }

        private fun tuplets(events: List<ScoreEvent>, drawn: List<Drawn?>) {
            events.indices.filter { events[it].tupletGroup >= 0 && drawn[it] != null }.groupBy { events[it].tupletGroup }.values.forEach { idx ->
                val d = idx.map { drawn[it]!! }
                val beamed = idx.all { events[it].beamGroup >= 0 && events[it].beamGroup == events[idx[0]].beamGroup }
                val up = d.count { it.up } * 2 >= d.size
                val x1 = d.first().x
                val x2 = d.last().x + HEAD
                val far = if (up) min(d.minOf { min(it.tip, it.top) }, 0f) - (if (beamed) 0.4f else 0.8f) else max(d.maxOf { max(it.tip, it.bottom) }, 4f) + (if (beamed) 1.6f else 2f)
                val mid = (x1 + x2) / 2
                marks += Mark.Glyph(Smufl.TUPLET_3, mid - 0.6f, far)
                if (!beamed) {
                    val ly = far - 0.7f
                    val hook = if (up) 0.7f else -0.7f
                    marks += Mark.Line(x1, ly, mid - 0.9f, ly, 0.12f)
                    marks += Mark.Line(mid + 0.9f, ly, x2, ly, 0.12f)
                    marks += Mark.Line(x1, ly, x1, ly + hook, 0.12f)
                    marks += Mark.Line(x2, ly, x2, ly + hook, 0.12f)
                }
                reach(far - 1.5f); reach(far + 0.1f)
            }
        }
    }

    companion object {
        private const val BRACE = 1.6f
        private const val SYSTEM_GAP = 2.5f
        private const val HEAD = 1.18f
        private const val ACC_ADVANCE = 1.1f
        private const val GRACE = 0.62f
        private const val GRACE_ADVANCE = 1.25f
        private const val STEM = 3.5f
        private const val BEAM = 0.5f
        private const val STAFF_LINE = 0.11f
        private const val LEDGER_LINE = 0.16f
        private const val STEM_LINE = 0.12f
        private const val BAR_LINE = 0.16f
        /** Room for the wavy line of a rolled chord. */
        private const val ROLL_ADVANCE = 1.3f
        private const val OTTAVA_ROOM = 2.2f
        // Treble-staff heights of the key signature's signs; the bass staff's are one space lower.
        private val SHARP_POSITIONS = floatArrayOf(0f, 1.5f, -0.5f, 1f, 2.5f, 0.5f, 2f)
        private val FLAT_POSITIONS = floatArrayOf(2f, 0.5f, 2.5f, 1f, 3f, 1.5f, 3.5f)

        /**
         * Splits laid-out music into pages [pageHeight] tall. Each page lists its systems and how far
         * up they move to start at the top of the page.
         */
        fun paginate(laid: LaidScore, pageHeight: Float): List<Page> {
            val pages = mutableListOf<Page>()
            var current = mutableListOf<LaidSystem>()
            var offset = 0f
            for (s in laid.systems) {
                if (current.isNotEmpty() && s.top + s.height - offset > pageHeight) {
                    pages += Page(current, offset)
                    current = mutableListOf()
                    offset = s.top - 1f
                }
                current += s
            }
            if (current.isNotEmpty()) pages += Page(current, offset)
            return pages
        }
    }

    class Page(val systems: List<LaidSystem>, val offsetY: Float)
}

/** SMuFL code points used by the layout. */
object Smufl {
    const val BRACE = 0xE000
    const val G_CLEF = 0xE050
    const val G_CLEF_8VB = 0xE052
    const val OTTAVA_ALTA = 0xE511
    const val F_CLEF = 0xE062
    const val ACCENT_ABOVE = 0xE4A0
    const val ACCENT_BELOW = 0xE4A1
    const val MARCATO_ABOVE = 0xE4AC
    const val MARCATO_BELOW = 0xE4AD
    const val TIME_0 = 0xE080
    const val HEAD_WHOLE = 0xE0A2
    const val HEAD_HALF = 0xE0A3
    const val HEAD_BLACK = 0xE0A4
    const val DOT = 0xE1E7
    const val MET_QUARTER = 0xE1D5
    const val FLAG_8_UP = 0xE240
    const val FLAG_8_DOWN = 0xE241
    const val FLAG_16_UP = 0xE242
    const val FLAG_16_DOWN = 0xE243
    const val FLAG_32_UP = 0xE244
    const val FLAG_32_DOWN = 0xE245
    const val FLAT = 0xE260
    const val NATURAL = 0xE261
    const val SHARP = 0xE262
    const val DOUBLE_SHARP = 0xE263
    const val DOUBLE_FLAT = 0xE264
    const val REST_WHOLE = 0xE4E3
    const val REST_HALF = 0xE4E4
    const val REST_QUARTER = 0xE4E5
    const val REST_8 = 0xE4E6
    const val REST_16 = 0xE4E7
    const val REST_32 = 0xE4E8
    const val TUPLET_3 = 0xE883
}
