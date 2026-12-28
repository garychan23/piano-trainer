package com.pianotrainer.importer

import com.pianotrainer.model.Accent
import com.pianotrainer.model.DynamicMark
import com.pianotrainer.model.Hand
import com.pianotrainer.model.KeySignature
import com.pianotrainer.model.Measure
import com.pianotrainer.model.Note
import com.pianotrainer.model.Pitch
import com.pianotrainer.model.Roll
import com.pianotrainer.model.Song
import com.pianotrainer.model.TempoChange
import com.pianotrainer.model.TimeSignature
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.InputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Parses uncompressed `score-partwise` MusicXML into a [Song].
 *
 * Handles: chords, rests, backup/forward (multiple voices), ties, grace notes (skipped),
 * accents, rolled chords, key and time signature changes, tempo (`<sound tempo>` and `<metronome>`), dynamics,
 * repeat barlines with 1st/2nd endings, and D.C./D.S./Fine/Coda via `<sound>` attributes.
 * Repeats are unrolled so the resulting notes are in performance order.
 */
class MusicXmlParser {

    fun parse(input: InputStream, fallbackTitle: String = "Untitled"): Song {
        val doc = newDocumentBuilderFactory().newDocumentBuilder().parse(input)
        val root = doc.documentElement
        if (root.tagName == "score-timewise") {
            throw ImportException("score-timewise MusicXML isn't supported yet; please export as partwise")
        }
        if (root.tagName != "score-partwise") throw ImportException("Not a MusicXML score (root <${root.tagName}>)")

        val title = root.child("movement-title")?.text()?.takeIf { it.isNotBlank() }
            ?: root.child("work")?.child("work-title")?.text()?.takeIf { it.isNotBlank() }
            ?: fallbackTitle
        val composer = root.child("identification")?.children("creator")
            ?.firstOrNull { it.getAttribute("type") == "composer" }?.text()?.takeIf { it.isNotBlank() }

        val parts = root.children("part")
        if (parts.isEmpty()) throw ImportException("The score has no parts")
        val written = parseParts(parts)
        return unrollAndBuild(title, composer, written)
    }

    // ---------------------------------------------------------------- written (as printed) form

    private class WrittenEvent(
        val pos: Double,          // quarter beats from measure start
        val pitch: Int,
        val duration: Double,
        val hand: Hand,
        val voice: Int,
        val tieStart: Boolean,
        val tieStop: Boolean,
        /** From the note's own `dynamics` attribute (percent of forte), as recordings are saved. */
        val velocity: Int?,
        /** Notes written as one chord share this number. */
        val chord: Int,
        var accent: Accent? = null,
        var roll: Roll? = null,
        /** The roll sign's own number, which ties signs on the two staves together. */
        val rollNumber: String? = null,
    )

    private class WrittenMeasure(val index: Int) {
        var number: String = (index + 1).toString()
        var implicit = false
        /** OMR confidence written by the PC converter as an invisible <other-direction>. */
        var confidence: Float? = null
        var contentLength = 0.0
        var timeSignature = TimeSignature.COMMON
        var keySignature = KeySignature(0)
        val events = mutableListOf<WrittenEvent>()
        val tempos = mutableListOf<Pair<Double, Double>>()          // pos -> bpm
        val dynamics = mutableListOf<Triple<Double, String, Int>>() // pos, text, velocity
        var forwardRepeat = false
        var backwardRepeat = false
        var repeatTimes = 2
        var endingStart: List<Int>? = null
        var endingStop = false
        var segno: String? = null
        var coda: String? = null
        var toCoda: String? = null
        var daCapo = false
        var dalSegno: String? = null
        var fine = false

        // Filled in after parsing: ending numbers that apply to this measure (voltas span measures).
        var endings: List<Int> = emptyList()

        val length: Double
            get() = when {
                implicit && contentLength > 0 -> contentLength
                contentLength > timeSignature.beatsPerMeasure + 1e-6 -> contentLength
                else -> timeSignature.beatsPerMeasure
            }
    }

    private fun parseParts(parts: List<Element>): List<WrittenMeasure> {
        val measureCount = parts.maxOf { it.children("measure").size }
        val measures = List(measureCount) { WrittenMeasure(it) }
        val singleStaffParts = parts.count { p -> staffCount(p) <= 1 }

        parts.forEachIndexed { partIndex, part ->
            var divisions = 1.0
            var staves = 1
            var timeSig = TimeSignature.COMMON
            var key = KeySignature(0)
            val firstClef = firstClefSign(part)

            fun handFor(staff: Int): Hand = when {
                staves >= 2 -> if (staff <= 1) Hand.RIGHT else Hand.LEFT
                parts.size == 1 || singleStaffParts == 1 -> if (firstClef == "F") Hand.LEFT else Hand.RIGHT
                else -> if (firstClef == "F") Hand.LEFT else Hand.RIGHT
            }

            part.children("measure").forEachIndexed { mi, measureEl ->
                val wm = measures[mi]
                if (partIndex == 0) {
                    wm.number = measureEl.getAttribute("number").ifBlank { (mi + 1).toString() }
                    wm.implicit = measureEl.getAttribute("implicit") == "yes"
                }
                var cursor = 0.0
                var maxCursor = 0.0
                var lastNoteStart = 0.0
                var chord = wm.events.size // unique within the measure, also across parts

                for (node in measureEl.childElements()) {
                    when (node.tagName) {
                        "attributes" -> {
                            node.child("divisions")?.text()?.toDoubleOrNull()?.let { if (it > 0) divisions = it }
                            node.child("staves")?.text()?.toIntOrNull()?.let { staves = it }
                            node.child("key")?.let { k ->
                                val fifths = k.child("fifths")?.text()?.toIntOrNull() ?: 0
                                key = KeySignature(fifths, k.child("mode")?.text() == "minor")
                            }
                            node.child("time")?.let { t ->
                                val beats = t.child("beats")?.text()?.split('+')?.sumOf { it.trim().toIntOrNull() ?: 0 }
                                val type = t.child("beat-type")?.text()?.toIntOrNull()
                                if (beats != null && beats > 0 && type != null && type > 0) timeSig = TimeSignature(beats, type)
                            }
                        }
                        "note" -> {
                            val isChord = node.child("chord") != null
                            val isGrace = node.child("grace") != null
                            val isCue = node.child("cue") != null
                            val dur = (node.child("duration")?.text()?.toDoubleOrNull() ?: 0.0) / divisions
                            if (isGrace) continue // grace notes take no time; not scored in M1
                            val start = if (isChord) lastNoteStart else cursor
                            if (!isChord) {
                                lastNoteStart = cursor
                                chord = wm.events.size
                                cursor += dur
                                maxCursor = maxOf(maxCursor, cursor)
                            }
                            val pitchEl = node.child("pitch")
                            if (pitchEl != null && node.child("rest") == null && !isCue && dur > 0) {
                                val step = pitchEl.child("step")?.text()?.firstOrNull() ?: continue
                                val alter = pitchEl.child("alter")?.text()?.toDoubleOrNull()?.roundToInt() ?: 0
                                val octave = pitchEl.child("octave")?.text()?.toIntOrNull() ?: continue
                                val staff = node.child("staff")?.text()?.toIntOrNull() ?: 1
                                val voice = node.child("voice")?.text()?.toIntOrNull() ?: 1
                                val ties = node.children("tie").map { it.getAttribute("type") } +
                                    (node.child("notations")?.children("tied")?.map { it.getAttribute("type") } ?: emptyList())
                                val notations = node.children("notations")
                                val signs = notations.flatMap { it.children("articulations") }
                                val arpeggiate = notations.firstNotNullOfOrNull { it.child("arpeggiate") }
                                wm.events += WrittenEvent(
                                    pos = start,
                                    pitch = Pitch.fromStep(step, alter, octave),
                                    duration = dur,
                                    hand = handFor(staff),
                                    voice = voice,
                                    tieStart = "start" in ties,
                                    tieStop = "stop" in ties,
                                    velocity = node.getAttribute("dynamics").toDoubleOrNull()
                                        ?.let { (it / 100.0 * 90.0).roundToInt().coerceIn(1, 127) },
                                    chord = chord,
                                    accent = when {
                                        signs.any { it.child("strong-accent") != null } -> Accent.STRONG
                                        signs.any { it.child("accent") != null } -> Accent.NORMAL
                                        else -> null
                                    },
                                    roll = arpeggiate?.let { Roll(down = it.getAttribute("direction") == "down") },
                                    rollNumber = arpeggiate?.getAttribute("number")?.ifBlank { null },
                                )
                            }
                        }
                        "backup" -> cursor -= (node.child("duration")?.text()?.toDoubleOrNull() ?: 0.0) / divisions
                        "forward" -> {
                            cursor += (node.child("duration")?.text()?.toDoubleOrNull() ?: 0.0) / divisions
                            maxCursor = maxOf(maxCursor, cursor)
                        }
                        "direction" -> parseDirection(node, cursor, wm)
                        "sound" -> parseSound(node, cursor, wm)
                        "barline" -> parseBarline(node, wm)
                    }
                    if (cursor < 0) cursor = 0.0
                }
                wm.contentLength = maxOf(wm.contentLength, maxCursor)
                if (partIndex == 0) {
                    wm.timeSignature = timeSig
                    wm.keySignature = key
                }
            }
        }
        measures.forEach { spreadChordSigns(it.events) }
        assignEndings(measures)
        return measures
    }

    /**
     * Accents and roll signs belong to whole chords, but converters often write them on one note only.
     * A roll sign beside a single note, or signs with the same number on both staves, stand for one
     * roll through both hands.
     */
    private fun spreadChordSigns(events: List<WrittenEvent>) {
        for (notes in events.groupBy { it.chord }.values) {
            notes.mapNotNull { it.accent }.maxOrNull()?.let { a -> notes.forEach { it.accent = a } }
            notes.firstNotNullOfOrNull { it.roll }?.let { r -> notes.forEach { it.roll = r } }
        }
        for (together in events.groupBy { (it.pos * 1e6).roundToInt() }.values) {
            val rolled = together.filter { it.roll != null }
            if (rolled.isEmpty() || together.map { it.hand }.distinct().size < 2) continue
            val numbered = rolled.filter { it.rollNumber != null }.groupBy { it.rollNumber }
                .values.any { g -> g.map { it.hand }.distinct().size == 2 }
            if (rolled.size == 1 || numbered) {
                val roll = rolled[0].roll!!.copy(acrossHands = true)
                together.forEach { it.roll = roll }
            }
        }
        // One note alone can't be rolled.
        for (e in events) {
            if (e.roll?.acrossHands == false && events.count { it.roll != null && it.hand == e.hand && abs(it.pos - e.pos) < 1e-6 } < 2) e.roll = null
        }
    }

    private fun parseDirection(dir: Element, pos: Double, wm: WrittenMeasure) {
        var tempoFromSound = false
        dir.child("sound")?.let { s ->
            if (s.hasAttribute("tempo")) tempoFromSound = true
            parseSound(s, pos, wm)
        }
        for (dt in dir.children("direction-type")) {
            dt.child("other-direction")?.text()?.trim()?.let { t ->
                if (t.startsWith("omr-confidence ")) {
                    t.removePrefix("omr-confidence ").toFloatOrNull()?.let { wm.confidence = it.coerceIn(0f, 1f) }
                }
            }
            dt.child("dynamics")?.childElements()?.firstOrNull()?.let { d ->
                val text = if (d.tagName == "other-dynamics") d.text() else d.tagName
                DYNAMIC_VELOCITY[text]?.let { vel ->
                    wm.dynamics.removeAll { abs(it.first - pos) < 1e-9 }
                    wm.dynamics += Triple(pos, text, vel)
                }
            }
            if (!tempoFromSound) {
                dt.child("metronome")?.let { m ->
                    val perMinute = m.child("per-minute")?.text()?.filter { it.isDigit() || it == '.' }?.toDoubleOrNull()
                    val unit = m.child("beat-unit")?.text()
                    val dotted = m.child("beat-unit-dot") != null
                    if (perMinute != null && perMinute > 0 && unit != null) {
                        var quarters = BEAT_UNIT_QUARTERS[unit] ?: 1.0
                        if (dotted) quarters *= 1.5
                        wm.tempos += pos to perMinute * quarters
                    }
                }
            }
        }
    }

    private fun parseSound(s: Element, pos: Double, wm: WrittenMeasure) {
        s.getAttribute("tempo").toDoubleOrNull()?.takeIf { it > 0 }?.let { wm.tempos += pos to it }
        s.getAttribute("dynamics").toDoubleOrNull()?.let { pct ->
            if (wm.dynamics.none { abs(it.first - pos) < 1e-9 }) {
                wm.dynamics += Triple(pos, "", (pct / 100.0 * 90.0).roundToInt().coerceIn(1, 127))
            }
        }
        s.getAttribute("segno").takeIf { it.isNotBlank() }?.let { wm.segno = it }
        s.getAttribute("coda").takeIf { it.isNotBlank() }?.let { wm.coda = it }
        s.getAttribute("tocoda").takeIf { it.isNotBlank() }?.let { wm.toCoda = it }
        s.getAttribute("dalsegno").takeIf { it.isNotBlank() }?.let { wm.dalSegno = it }
        if (s.getAttribute("dacapo") == "yes") wm.daCapo = true
        if (s.hasAttribute("fine")) wm.fine = true
    }

    private fun parseBarline(b: Element, wm: WrittenMeasure) {
        b.child("repeat")?.let { r ->
            when (r.getAttribute("direction")) {
                "forward" -> wm.forwardRepeat = true
                "backward" -> {
                    wm.backwardRepeat = true
                    r.getAttribute("times").toIntOrNull()?.takeIf { it >= 2 }?.let { wm.repeatTimes = it }
                }
            }
        }
        b.child("ending")?.let { e ->
            when (e.getAttribute("type")) {
                "start" -> wm.endingStart = e.getAttribute("number")
                    .split(',', ' ').mapNotNull { it.trim().toIntOrNull() }.ifEmpty { listOf(1) }
                "stop", "discontinue" -> wm.endingStop = true
            }
        }
    }

    /** Propagate volta numbers from the measure that starts an ending to the one that stops it. */
    private fun assignEndings(measures: List<WrittenMeasure>) {
        var active: List<Int>? = null
        for (m in measures) {
            m.endingStart?.let { active = it }
            m.endings = active ?: emptyList()
            if (m.endingStop) active = null
        }
    }

    // ---------------------------------------------------------------- performance (unrolled) form

    private fun playbackOrder(measures: List<WrittenMeasure>): List<Int> {
        val order = mutableListOf<Int>()
        var i = 0
        var repeatStart = 0
        var pass = 1
        var cameFromRepeat = false
        var jumped = false
        val guard = measures.size * 16 + 64

        // Highest ending number in each contiguous volta group, for the pass after a D.C./D.S.
        val groupMax = IntArray(measures.size)
        run {
            var k = 0
            while (k < measures.size) {
                if (measures[k].endings.isEmpty()) { k++; continue }
                var end = k
                while (end + 1 < measures.size && measures[end + 1].endings.isNotEmpty()) end++
                val max = (k..end).maxOf { measures[it].endings.max() }
                for (j in k..end) groupMax[j] = max
                k = end + 1
            }
        }

        while (i in measures.indices && order.size < guard) {
            val m = measures[i]
            if (m.forwardRepeat && !cameFromRepeat && !jumped) {
                repeatStart = i
                pass = 1
            }
            cameFromRepeat = false

            if (m.endings.isNotEmpty()) {
                val play = if (jumped) groupMax[i] in m.endings else pass in m.endings
                if (!play) { i++; continue }
            }

            order += i

            if (jumped && m.fine) break
            if (jumped && m.toCoda != null) {
                val target = measures.indexOfFirst { it.coda == m.toCoda && it.index != i }
                if (target >= 0) { i = target; continue }
            }
            if (m.backwardRepeat && !jumped) {
                if (pass < m.repeatTimes) {
                    pass++
                    i = repeatStart
                    cameFromRepeat = true
                    continue
                } else {
                    pass = 1
                    repeatStart = i + 1
                }
            }
            if (!jumped && m.daCapo) {
                jumped = true
                i = 0
                continue
            }
            if (!jumped && m.dalSegno != null) {
                val target = measures.indexOfFirst { it.segno == m.dalSegno }
                jumped = true
                i = if (target >= 0) target else 0
                continue
            }
            i++
        }
        return order
    }

    private fun unrollAndBuild(title: String, composer: String?, written: List<WrittenMeasure>): Song {
        val order = playbackOrder(written)
        val measures = ArrayList<Measure>(order.size)
        data class AbsEvent(val e: WrittenEvent, val start: Double, val measureIndex: Int)
        val events = mutableListOf<AbsEvent>()
        val tempos = mutableListOf<TempoChange>()
        val dynamics = mutableListOf<DynamicMark>()

        var beat = 0.0
        order.forEachIndexed { perfIndex, wi ->
            val wm = written[wi]
            measures += Measure(
                index = perfIndex,
                writtenIndex = wi,
                number = wm.number,
                startBeat = beat,
                durationBeats = wm.length,
                timeSignature = wm.timeSignature,
                keySignature = wm.keySignature,
                confidence = wm.confidence,
            )
            wm.events.forEach { events += AbsEvent(it, beat + it.pos, perfIndex) }
            wm.tempos.forEach { (pos, bpm) -> tempos += TempoChange(beat + pos, bpm) }
            wm.dynamics.forEach { (pos, text, vel) -> dynamics += DynamicMark(beat + pos, text, vel) }
            beat += wm.length
        }

        dynamics.sortBy { it.beat }
        fun velocityAt(b: Double): Int {
            var v = Note.DEFAULT_VELOCITY
            for (d in dynamics) { if (d.beat <= b + 1e-9) v = d.velocity else break }
            return v
        }

        // Merge ties in performance order.
        events.sortWith(compareBy({ it.start }, { it.e.pitch }))
        class Building(val pitch: Int, val start: Double, var duration: Double, val hand: Hand, val measure: Int, val voice: Int, val velocity: Int?, val accent: Accent?, val roll: Roll?)
        val open = HashMap<Pair<Hand, Int>, Building>()
        val done = mutableListOf<Building>()
        for (ev in events) {
            val key = ev.e.hand to ev.e.pitch
            val existing = open[key]
            val b = if (ev.e.tieStop && existing != null && abs(existing.start + existing.duration - ev.start) < 1e-6) {
                existing.duration += ev.e.duration
                existing
            } else {
                existing?.let { done += it; open.remove(key) }
                Building(ev.e.pitch, ev.start, ev.e.duration, ev.e.hand, ev.measureIndex, ev.e.voice, ev.e.velocity, ev.e.accent, ev.e.roll)
            }
            if (ev.e.tieStart) open[key] = b else { open.remove(key); done += b }
        }
        done += open.values

        // Remove duplicates (same pitch, hand and start from two voices); keep the longest.
        val notes = done.distinct()
            .groupBy { Triple(it.hand, it.pitch, (it.start * 1e6).roundToInt()) }
            .map { (_, list) -> list.maxBy { it.duration } }
            .map {
                // A note's own loudness was measured as played, so an accent is already part of it.
                val velocity = it.velocity ?: velocityAt(it.start).let { v -> it.accent?.applyTo(v) ?: v }
                Note(it.pitch, it.start, it.duration, it.hand, velocity, it.measure, it.voice, it.accent, it.roll)
            }
            .sortedWith(compareBy({ it.startBeat }, { it.pitch }))

        val tempoList = tempos.sortedBy { it.beat }.ifEmpty { listOf(TempoChange(0.0, Song.DEFAULT_BPM)) }
        return Song(title, composer, notes, measures, tempoList, dynamics)
    }

    // ---------------------------------------------------------------- helpers

    private fun staffCount(part: Element): Int =
        part.children("measure").asSequence()
            .flatMap { it.children("attributes") }
            .mapNotNull { it.child("staves")?.text()?.toIntOrNull() }
            .firstOrNull() ?: 1

    private fun firstClefSign(part: Element): String? =
        part.children("measure").asSequence()
            .flatMap { it.children("attributes") }
            .flatMap { it.children("clef") }
            .firstOrNull()?.child("sign")?.text()

    companion object {
        val DYNAMIC_VELOCITY = mapOf(
            "pppp" to 20, "ppp" to 30, "pp" to 40, "p" to 55, "mp" to 70,
            "mf" to 80, "f" to 95, "ff" to 110, "fff" to 120, "ffff" to 127,
            "sf" to 105, "sfz" to 110, "fz" to 105, "fp" to 95, "sfp" to 100,
        )
        private val BEAT_UNIT_QUARTERS = mapOf(
            "whole" to 4.0, "half" to 2.0, "quarter" to 1.0, "eighth" to 0.5, "16th" to 0.25, "32nd" to 0.125,
        )

        fun newDocumentBuilderFactory(): DocumentBuilderFactory {
            val f = DocumentBuilderFactory.newInstance()
            f.isNamespaceAware = false
            f.isValidating = false
            // MusicXML files reference an external DTD; never fetch it (offline + XXE safety).
            for (feature in listOf(
                "http://apache.org/xml/features/nonvalidating/load-external-dtd" to false,
                "http://xml.org/sax/features/external-general-entities" to false,
                "http://xml.org/sax/features/external-parameter-entities" to false,
            )) {
                try { f.setFeature(feature.first, feature.second) } catch (_: Exception) { /* not supported on this platform */ }
            }
            return f
        }
    }
}

internal fun Element.childElements(): List<Element> {
    val out = ArrayList<Element>()
    var n: Node? = firstChild
    while (n != null) {
        if (n is Element) out += n
        n = n.nextSibling
    }
    return out
}

internal fun Element.child(name: String): Element? {
    var n: Node? = firstChild
    while (n != null) {
        if (n is Element && n.tagName == name) return n
        n = n.nextSibling
    }
    return null
}

internal fun Element.children(name: String): List<Element> = childElements().filter { it.tagName == name }

internal fun Element.text(): String = textContent.trim()
