package com.pianotrainer.importer

import com.pianotrainer.model.Accent
import com.pianotrainer.model.Hand
import com.pianotrainer.model.Pitch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MusicXmlParserTest {
    private val eps = 1e-6

    private fun score(measures: String, divisions: Int = 4, staves: Int = 2, extraAttrs: String = "") = """
        <?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE score-partwise PUBLIC "-//Recordare//DTD MusicXML 4.0 Partwise//EN" "http://www.musicxml.org/dtds/partwise.dtd">
        <score-partwise version="4.0">
          <movement-title>Test</movement-title>
          <part-list><score-part id="P1"><part-name>Piano</part-name></score-part></part-list>
          <part id="P1">
            ${measures.replaceFirst("<!--attrs-->", """
              <attributes><divisions>$divisions</divisions><key><fifths>0</fifths></key>
              <time><beats>4</beats><beat-type>4</beat-type></time><staves>$staves</staves>$extraAttrs</attributes>""")}
          </part>
        </score-partwise>
    """.trimIndent()

    private fun n(step: String, octave: Int, dur: Int, staff: Int = 1, extra: String = "", alter: Int = 0, chord: Boolean = false) =
        """<note>${if (chord) "<chord/>" else ""}<pitch><step>$step</step>${if (alter != 0) "<alter>$alter</alter>" else ""}<octave>$octave</octave></pitch>
           <duration>$dur</duration>$extra<voice>1</voice><staff>$staff</staff></note>"""

    private fun rest(dur: Int, staff: Int = 1) = "<note><rest/><duration>$dur</duration><voice>1</voice><staff>$staff</staff></note>"

    private fun parse(xml: String) = MusicXmlParser().parse(xml.byteInputStream())

    @Test fun chordsRestsAndHands() {
        val song = parse(score("""
            <measure number="1"><!--attrs-->
              ${n("C", 4, 4)}${n("E", 4, 4, chord = true)}${n("G", 4, 4, chord = true)}
              ${rest(4)}
              ${n("F", 4, 8, alter = 1)}
              <backup><duration>16</duration></backup>
              ${n("C", 3, 16, staff = 2)}
            </measure>
        """))
        assertEquals("Test", song.title)
        assertEquals(5, song.notes.size)
        val chord = song.notes.filter { it.startBeat == 0.0 && it.hand == Hand.RIGHT }.map { it.pitch }.sorted()
        assertEquals(listOf(60, 64, 67), chord)
        val fSharp = song.notes.single { it.pitch == Pitch.parse("F#4") }
        assertEquals(2.0, fSharp.startBeat, eps)  // after quarter chord + quarter rest
        assertEquals(2.0, fSharp.durationBeats, eps)
        val bass = song.notes.single { it.hand == Hand.LEFT }
        assertEquals(48, bass.pitch)
        assertEquals(0.0, bass.startBeat, eps)
        assertEquals(4.0, bass.durationBeats, eps)
        assertEquals(1, song.measures.size)
        assertEquals(4.0, song.measures[0].durationBeats, eps)
    }

    @Test fun tiesMergeAcrossBarlines() {
        val song = parse(score("""
            <measure number="1"><!--attrs-->
              ${rest(8)}${n("G", 4, 8, extra = "<tie type=\"start\"/>")}
            </measure>
            <measure number="2">
              ${n("G", 4, 4, extra = "<tie type=\"stop\"/><tie type=\"start\"/>")}${n("G", 4, 4, extra = "<tie type=\"stop\"/>")}${rest(8)}
            </measure>
        """, staves = 1))
        assertEquals(1, song.notes.size)
        val g = song.notes.single()
        assertEquals(2.0, g.startBeat, eps)
        assertEquals(4.0, g.durationBeats, eps)
    }

    @Test fun repeatsAndVoltasUnroll() {
        // |: m1 |1. m2 :|2. m3 | m4  =>  1 2 1 3 4
        val song = parse(score("""
            <measure number="1"><!--attrs-->
              <barline location="left"><repeat direction="forward"/></barline>
              ${n("C", 4, 16)}
            </measure>
            <measure number="2">
              <barline location="left"><ending number="1" type="start"/></barline>
              ${n("D", 4, 16)}
              <barline location="right"><ending number="1" type="stop"/><repeat direction="backward"/></barline>
            </measure>
            <measure number="3">
              <barline location="left"><ending number="2" type="start"/></barline>
              ${n("E", 4, 16)}
              <barline location="right"><ending number="2" type="discontinue"/></barline>
            </measure>
            <measure number="4">${n("F", 4, 16)}</measure>
        """, staves = 1))
        assertEquals(listOf("1", "2", "1", "3", "4"), song.measures.map { it.number })
        assertEquals(listOf(0, 1, 0, 2, 3), song.measures.map { it.writtenIndex })
        assertEquals(listOf(60, 62, 60, 64, 65), song.notes.map { it.pitch })
        assertEquals(listOf(0.0, 4.0, 8.0, 12.0, 16.0), song.notes.map { it.startBeat })
    }

    @Test fun daCapoAlFine() {
        // m1 m2(Fine) m3(D.C.)  =>  1 2 3 1 2
        val song = parse(score("""
            <measure number="1"><!--attrs-->${n("C", 4, 16)}</measure>
            <measure number="2">${n("D", 4, 16)}<sound fine="yes"/></measure>
            <measure number="3">${n("E", 4, 16)}<sound dacapo="yes"/></measure>
        """, staves = 1))
        assertEquals(listOf("1", "2", "3", "1", "2"), song.measures.map { it.number })
    }

    @Test fun tempoAndDynamics() {
        val song = parse(score("""
            <measure number="1"><!--attrs-->
              <direction><direction-type><metronome><beat-unit>half</beat-unit><per-minute>40</per-minute></metronome></direction-type></direction>
              <direction><direction-type><dynamics><p/></dynamics></direction-type></direction>
              ${n("C", 4, 8)}
              <direction><direction-type><dynamics><ff/></dynamics></direction-type><sound tempo="120"/></direction>
              ${n("D", 4, 8)}
            </measure>
        """, staves = 1))
        assertEquals(80.0, song.tempos[0].bpm, eps) // half = 40 -> quarter = 80
        assertEquals(120.0, song.tempoMap.bpmAt(2.0), eps)
        assertEquals(55, song.notes[0].velocity)
        assertEquals(110, song.notes[1].velocity)
        // 2 beats at 80 bpm = 1500 ms
        assertEquals(1500.0, song.tempoMap.beatToMs(2.0), eps)
    }

    @Test fun pickupMeasureUsesItsContentLength() {
        val song = parse(score("""
            <measure number="0" implicit="yes"><!--attrs-->${n("G", 4, 4)}</measure>
            <measure number="1">${n("C", 5, 16)}</measure>
        """, staves = 1))
        assertEquals(1.0, song.measures[0].durationBeats, eps)
        assertEquals(1.0, song.notes[1].startBeat, eps)
    }

    @Test fun graceNotesAreSkippedAndKeySignatureRead() {
        val song = parse(score("""
            <measure number="1"><!--attrs-->
              <note><grace/><pitch><step>B</step><octave>4</octave></pitch><voice>1</voice><staff>1</staff></note>
              ${n("C", 5, 16)}
            </measure>
        """, staves = 1, extraAttrs = ""))
        assertEquals(1, song.notes.size)
        assertEquals(0.0, song.notes[0].startBeat, eps)
    }

    @Test fun separatePartsUseClefForHand() {
        val xml = """
            <score-partwise version="4.0">
              <part-list><score-part id="P1"/><score-part id="P2"/></part-list>
              <part id="P1"><measure number="1"><attributes><divisions>1</divisions><clef><sign>G</sign><line>2</line></clef></attributes>
                ${n("E", 5, 4)}</measure></part>
              <part id="P2"><measure number="1"><attributes><divisions>1</divisions><clef><sign>F</sign><line>4</line></clef></attributes>
                ${n("C", 3, 4)}</measure></part>
            </score-partwise>
        """.trimIndent()
        val song = parse(xml)
        assertEquals(Hand.RIGHT, song.notes.single { it.pitch == 76 }.hand)
        assertEquals(Hand.LEFT, song.notes.single { it.pitch == 48 }.hand)
    }

    @Test fun bundledSongsParse() {
        val dir = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/assets/songs") }.first { it.isDirectory || it.parentFile == null }
        val files = dir.listFiles { f -> f.name.endsWith(".musicxml") }!!.sortedBy { it.name }
        assertEquals(3, files.size)
        for (f in files) {
            val song = SongImporter.import(f.name, f.readBytes())
            assertTrue("${f.name} has notes", song.notes.isNotEmpty())
            assertTrue("${f.name} has both hands", song.notes.any { it.hand == Hand.LEFT } && song.notes.any { it.hand == Hand.RIGHT })
            // Every measure's notes must lie inside it.
            for (note in song.notes) {
                val m = song.measures[note.measureIndex]
                assertTrue("${f.name}: note inside its measure", note.startBeat >= m.startBeat - eps && note.startBeat < m.endBeat)
            }
        }
        val minuet = SongImporter.import("minuet_in_g.musicxml", File(dir, "minuet_in_g.musicxml").readBytes())
        assertEquals("Minuet in G", minuet.title)
        assertEquals(32, minuet.measures.size) // 16 bars, repeated
        assertEquals(96.0, minuet.lengthBeats, eps)
        val twinkle = SongImporter.import("twinkle_twinkle.musicxml", File(dir, "twinkle_twinkle.musicxml").readBytes())
        val lastBass = twinkle.notes.filter { it.hand == Hand.LEFT }.maxBy { it.startBeat }
        assertEquals(6.0, lastBass.durationBeats, eps) // half tied into whole
    }

    @Test fun compressedMxl() {
        val inner = score("""<measure number="1"><!--attrs-->${n("A", 4, 16)}</measure>""", staves = 1).toByteArray()
        val bytes = java.io.ByteArrayOutputStream().also { bos ->
            java.util.zip.ZipOutputStream(bos).use { z ->
                z.putNextEntry(java.util.zip.ZipEntry("META-INF/container.xml"))
                z.write("""<container><rootfiles><rootfile full-path="score.xml"/></rootfiles></container>""".toByteArray())
                z.putNextEntry(java.util.zip.ZipEntry("score.xml"))
                z.write(inner)
            }
        }.toByteArray()
        assertEquals(SourceFormat.MXL, SongImporter.detect("x.mxl", bytes))
        assertEquals(69, SongImporter.import("x.mxl", bytes).notes.single().pitch)
    }

    @Test fun omrConfidenceIsReadPerMeasure() {
        val conf = { c: String -> """<direction><direction-type><other-direction print-object="no">omr-confidence $c</other-direction></direction-type></direction>""" }
        val song = parse(score("""
            <measure number="1"><!--attrs-->${conf("0.42")}${n("C", 4, 16)}</measure>
            <measure number="2">${n("D", 4, 16)}</measure>
        """))
        assertEquals(0.42f, song.measures[0].confidence!!, 1e-4f)
        assertEquals(null, song.measures[1].confidence)
        assertEquals(2, song.notes.size)
    }

    private val roll = "<notations><arpeggiate/></notations>"
    private fun signed(sign: String) = "<notations><articulations>$sign</articulations></notations>"

    @Test fun accentsMakeTheWholeChordLouder() {
        val song = parse(score("""
            <measure number="1"><!--attrs-->
              ${n("C", 4, 4, extra = signed("<accent/>"))}${n("E", 4, 4, chord = true)}
              ${n("C", 4, 4, extra = signed("<strong-accent type=\"up\"/>"))}${n("C", 4, 4, extra = signed("<tenuto/>"))}${rest(4)}
            </measure>
        """, staves = 1))
        assertEquals(listOf(Accent.NORMAL, Accent.NORMAL, Accent.STRONG, null), song.notes.map { it.accent })
        val v = song.notes.map { it.velocity }
        assertTrue(v[0] == v[1] && v[0] > v[3] && v[2] > v[0])
        assertEquals(80, v[3])
    }

    @Test fun rollSignOnOneNoteRollsItsChord() {
        // Converters write the sign on the first note of the chord only.
        val song = parse(score("""
            <measure number="1"><!--attrs-->
              ${n("C", 4, 16, extra = roll)}${n("E", 4, 16, chord = true)}${n("G", 4, 16, chord = true)}
              <backup><duration>16</duration></backup>
              ${n("C", 3, 16, staff = 2)}${n("G", 3, 16, staff = 2, chord = true)}
            </measure>
        """))
        assertEquals(setOf(60, 64, 67), song.notes.filter { it.roll != null }.map { it.pitch }.toSet())
        assertTrue(song.notes.none { it.roll?.acrossHands == true })
    }

    @Test fun rollSignOnASingleNoteCoversBothHands() {
        val song = parse(score("""
            <measure number="1"><!--attrs-->
              ${n("E", 5, 16)}<backup><duration>16</duration></backup>${n("C", 3, 16, staff = 2, extra = roll)}
            </measure>
            <measure number="2">${n("E", 5, 16, extra = roll)}<backup><duration>16</duration></backup>${rest(16, staff = 2)}</measure>
        """))
        assertEquals(listOf(true, true, null), song.notes.map { it.roll?.acrossHands })
    }
}
