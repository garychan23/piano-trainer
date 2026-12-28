package com.pianotrainer.transcribe

import com.pianotrainer.model.Accent
import kotlin.math.roundToInt

/** Writes a [Score] as MusicXML 4.0, which this app and MuseScore, Sibelius, Finale and Dorico can open. */
object MusicXmlWriter {
    fun write(score: Score): String {
        val sb = StringBuilder(score.measures.size * 1500 + 1000)
        with(sb) {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"no\"?>\n")
            append("<!DOCTYPE score-partwise PUBLIC \"-//Recordare//DTD MusicXML 4.0 Partwise//EN\" \"http://www.musicxml.org/dtds/partwise.dtd\">\n")
            append("<score-partwise version=\"4.0\">\n")
            append("<work><work-title>").append(esc(score.title)).append("</work-title></work>\n")
            append("<identification>")
            score.composer?.let { append("<creator type=\"composer\">").append(esc(it)).append("</creator>") }
            append("<encoding><software>Piano Trainer</software></encoding></identification>\n")
            append("<part-list><score-part id=\"P1\"><part-name>Piano</part-name></score-part></part-list>\n<part id=\"P1\">\n")
            score.measures.forEachIndexed { i, m -> measure(score, m, i == 0, i == score.measures.lastIndex) }
            append("</part>\n</score-partwise>\n")
        }
        return sb.toString()
    }

    private fun StringBuilder.measure(score: Score, m: ScoreMeasure, first: Boolean, last: Boolean) {
        append("<measure number=\"${m.number}\"${if (m.pickup) " implicit=\"yes\"" else ""}>\n")
        if (first) {
            val ts = score.timeSignature
            append("<attributes><divisions>$TPQ</divisions><key><fifths>${score.fifths}</fifths></key>")
            append("<time><beats>${ts.numerator}</beats><beat-type>${ts.denominator}</beat-type></time><staves>2</staves>")
            append("<clef number=\"1\"><sign>G</sign><line>2</line></clef><clef number=\"2\"><sign>${score.lowerClef.sign}</sign><line>${score.lowerClef.line}</line>")
            if (score.lowerClef.octaveChange != 0) append("<clef-octave-change>${score.lowerClef.octaveChange}</clef-octave-change>")
            append("</clef></attributes>\n")
            val (unit, perMinute) = if (ts.isCompound) "<beat-unit>quarter</beat-unit><beat-unit-dot/>" to score.quarterBpm / 1.5
            else "<beat-unit>quarter</beat-unit>" to score.quarterBpm
            append("<direction placement=\"above\"><direction-type><metronome>$unit<per-minute>${perMinute.roundToInt()}</per-minute></metronome></direction-type>")
            append("<staff>1</staff><sound tempo=\"${score.quarterBpm}\"/></direction>\n")
            // Pitches in MusicXML are as they sound, so "down" is what's done to the written notes.
            if (score.ottava) append("<direction placement=\"above\"><direction-type><octave-shift type=\"down\" size=\"8\"/></direction-type><staff>1</staff></direction>\n")
        }
        var wroteOne = false
        m.staves.forEachIndexed { staff, lines ->
            for (line in lines) {
                if (wroteOne) append("<backup><duration>${m.ticks}</duration></backup>\n")
                wroteOne = true
                voice(line, staff + 1, twoVoices = lines.size > 1)
            }
        }
        if (last && score.ottava) append("<direction><direction-type><octave-shift type=\"stop\" size=\"8\"/></direction-type><staff>1</staff></direction>\n")
        if (last) append("<barline location=\"right\"><bar-style>light-heavy</bar-style></barline>\n")
        append("</measure>\n")
    }

    private fun StringBuilder.voice(line: VoiceLine, staff: Int, twoVoices: Boolean) {
        val number = (staff - 1) * 4 + line.voice
        val stem = if (!twoVoices) "" else if (line.voice == 1) "<stem>up</stem>" else "<stem>down</stem>"
        line.events.forEachIndexed { i, e ->
            if (e.hidden) { append("<forward><duration>${e.ticks}</duration><voice>$number</voice><staff>$staff</staff></forward>\n"); return@forEachIndexed }
            if (e.isRest) {
                append(if (e.measureRest) "<note><rest measure=\"yes\"/>" else "<note><rest/>")
                append("<duration>${e.ticks}</duration><voice>$number</voice>")
                if (!e.measureRest) length(e.value)
                append("<staff>$staff</staff>")
                tuplet(line.events, i).takeIf { it.isNotEmpty() }?.let { append("<notations>$it</notations>") }
                append("</note>\n")
                return@forEachIndexed
            }
            e.graces.forEach { g ->
                append("<note><grace slash=\"yes\"/>"); pitch(g)
                append("<voice>$number</voice><type>eighth</type>"); accidental(g)
                append("<staff>$staff</staff></note>\n")
            }
            e.notes.forEachIndexed { k, n ->
                append("<note dynamics=\"${"%.1f".format(java.util.Locale.ROOT, n.velocity / 0.9)}\">")
                if (k > 0) append("<chord/>")
                pitch(n)
                append("<duration>${e.ticks}</duration>")
                if (n.tieStop) append("<tie type=\"stop\"/>")
                if (n.tieStart) append("<tie type=\"start\"/>")
                append("<voice>$number</voice>")
                append("<type>${e.value.type.xml}</type>")
                if (e.value.dotted) append("<dot/>")
                accidental(n)
                if (e.value.triplet) append(TIME_MODIFICATION)
                append(stem)
                append("<staff>$staff</staff>")
                if (k == 0) beams(line.events, i)
                val notations = buildString {
                    if (n.tieStop) append("<tied type=\"stop\"/>")
                    if (n.tieStart) append("<tied type=\"start\"/>")
                    if (k == 0) append(tuplet(line.events, i))
                    if (k == 0) when (e.accent) {
                        Accent.NORMAL -> append("<articulations><accent/></articulations>")
                        Accent.STRONG -> append("<articulations><strong-accent/></articulations>")
                        null -> {}
                    }
                    e.roll?.let { r ->
                        // The number joins the signs on the two staves into one roll.
                        append("<arpeggiate${if (r.acrossHands) " number=\"1\"" else ""}${if (r.down) " direction=\"down\"" else ""}/>")
                    }
                }
                if (notations.isNotEmpty()) append("<notations>$notations</notations>")
                append("</note>\n")
            }
        }
    }

    private const val TIME_MODIFICATION = "<time-modification><actual-notes>3</actual-notes><normal-notes>2</normal-notes></time-modification>"

    private fun StringBuilder.length(v: NoteValue) {
        append("<type>${v.type.xml}</type>")
        if (v.dotted) append("<dot/>")
        if (v.triplet) append(TIME_MODIFICATION)
    }

    private fun StringBuilder.pitch(n: ScoreNote) {
        append("<pitch><step>${n.spelling.letter}</step>")
        if (n.spelling.alter != 0) append("<alter>${n.spelling.alter}</alter>")
        append("<octave>${n.spelling.octave}</octave></pitch>")
    }

    private fun StringBuilder.accidental(n: ScoreNote) {
        if (!n.showAccidental) return
        val name = when (n.spelling.alter) { -2 -> "flat-flat"; -1 -> "flat"; 1 -> "sharp"; 2 -> "double-sharp"; else -> "natural" }
        append("<accidental>$name</accidental>")
    }

    private fun tuplet(events: List<ScoreEvent>, i: Int): String {
        val g = events[i].tupletGroup
        if (g < 0) return ""
        return (if (events.getOrNull(i - 1)?.tupletGroup != g) "<tuplet type=\"start\" bracket=\"yes\"/>" else "") +
            (if (events.getOrNull(i + 1)?.tupletGroup != g) "<tuplet type=\"stop\"/>" else "")
    }

    private fun StringBuilder.beams(events: List<ScoreEvent>, i: Int) {
        val e = events[i]
        if (e.beamGroup < 0) return
        val prev = events.getOrNull(i - 1)?.takeIf { it.beamGroup == e.beamGroup }?.value?.type?.flags ?: 0
        val next = events.getOrNull(i + 1)?.takeIf { it.beamGroup == e.beamGroup }?.value?.type?.flags ?: 0
        for (level in 1..e.value.type.flags) {
            val p = prev >= level
            val n = next >= level
            val kind = when { p && n -> "continue"; p -> "end"; n -> "begin"; prev > 0 -> "backward hook"; else -> "forward hook" }
            append("<beam number=\"$level\">$kind</beam>")
        }
    }

    private fun esc(s: String) = buildString {
        for (c in s) when {
            c == '&' -> append("&amp;")
            c == '<' -> append("&lt;")
            c == '>' -> append("&gt;")
            c == '"' -> append("&quot;")
            c < ' ' && c != '\n' && c != '\t' -> {} // not allowed in XML at all
            else -> append(c)
        }
    }
}
