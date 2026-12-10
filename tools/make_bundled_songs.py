#!/usr/bin/env python3
"""Generates the three bundled public-domain songs as MusicXML (piano grand staff).

Compact notation per measure: space-separated tokens "PITCH:DUR", where PITCH is
e.g. C4, F#4, Bb3, a chord like C3+G3, or R for a rest; DUR is in 16ths
(4 = quarter, 6 = dotted quarter, 8 = half, 12 = dotted half, 16 = whole, 2 = eighth).
A trailing "~" on a token ties it into the next note.
"""
import sys
from pathlib import Path
from xml.sax.saxutils import escape

DIV = 4  # divisions per quarter
TYPES = {1: ("16th", 0), 2: ("eighth", 0), 3: ("eighth", 1), 4: ("quarter", 0), 6: ("quarter", 1),
         8: ("half", 0), 12: ("half", 1), 16: ("whole", 0)}


def note_xml(pitch, dur, staff, voice, chord=False, tie=None):
    typ, dots = TYPES[dur]
    out = ["      <note>"]
    if chord:
        out.append("        <chord/>")
    if pitch == "R":
        out.append("        <rest/>")
    else:
        step, rest = pitch[0], pitch[1:]
        alter = rest.count("#") - rest.count("b")
        octave = rest.strip("#b")
        out.append("        <pitch>")
        out.append(f"          <step>{step}</step>")
        if alter:
            out.append(f"          <alter>{alter}</alter>")
        out.append(f"          <octave>{octave}</octave>")
        out.append("        </pitch>")
    out.append(f"        <duration>{dur}</duration>")
    for t in tie or []:
        out.append(f'        <tie type="{t}"/>')
    out.append(f"        <voice>{voice}</voice>")
    out.append(f"        <type>{typ}</type>")
    out += ["        <dot/>"] * dots
    out.append(f"        <staff>{staff}</staff>")
    if tie:
        out.append("        <notations>" + "".join(f'<tied type="{t}"/>' for t in tie) + "</notations>")
    out.append("      </note>")
    return out


def staff_xml(tokens, staff, voice, tie_state):
    out = []
    for tok in tokens.split():
        tie_next = tok.endswith("~")
        tok = tok.rstrip("~")
        pitches, dur = tok.split(":")
        dur = int(dur)
        for i, p in enumerate(pitches.split("+")):
            key = (staff, p)
            tie = (["stop"] if key in tie_state else []) + (["start"] if tie_next else [])
            if tie_next:
                tie_state.add(key)
            else:
                tie_state.discard(key)
            out += note_xml(p, dur, staff, voice, chord=i > 0, tie=tie)
    return out


def song_xml(title, composer, fifths, beats, beat_type, bpm, measures, repeat=None):
    """measures: list of (rh, lh). repeat: (first_index, last_index) for a repeated section."""
    lines = ['<?xml version="1.0" encoding="UTF-8"?>',
             '<!DOCTYPE score-partwise PUBLIC "-//Recordare//DTD MusicXML 4.0 Partwise//EN" "http://www.musicxml.org/dtds/partwise.dtd">',
             '<score-partwise version="4.0">',
             f"  <work><work-title>{escape(title)}</work-title></work>",
             f'  <identification><creator type="composer">{escape(composer)}</creator></identification>',
             '  <part-list><score-part id="P1"><part-name>Piano</part-name></score-part></part-list>',
             '  <part id="P1">']
    m_len = beats * 16 // beat_type
    tie_state = set()
    for i, (rh, lh) in enumerate(measures):
        lines.append(f'    <measure number="{i + 1}">')
        if repeat and i == repeat[0]:
            lines.append('      <barline location="left"><bar-style>heavy-light</bar-style><repeat direction="forward"/></barline>')
        if i == 0:
            lines += ["      <attributes>", f"        <divisions>{DIV}</divisions>",
                      f"        <key><fifths>{fifths}</fifths></key>",
                      f"        <time><beats>{beats}</beats><beat-type>{beat_type}</beat-type></time>",
                      "        <staves>2</staves>",
                      '        <clef number="1"><sign>G</sign><line>2</line></clef>',
                      '        <clef number="2"><sign>F</sign><line>4</line></clef>',
                      "      </attributes>",
                      '      <direction placement="above"><direction-type><metronome><beat-unit>quarter</beat-unit>'
                      f"<per-minute>{bpm}</per-minute></metronome></direction-type><sound tempo=\"{bpm}\"/></direction>",
                      '      <direction placement="below"><direction-type><dynamics><mf/></dynamics></direction-type><staff>1</staff></direction>']
        lines += staff_xml(rh, 1, 1, tie_state)
        lines.append(f"      <backup><duration>{m_len}</duration></backup>")
        lines += staff_xml(lh, 2, 5, tie_state)
        if repeat and i == repeat[1]:
            lines.append('      <barline location="right"><bar-style>light-heavy</bar-style><repeat direction="backward"/></barline>')
        elif i == len(measures) - 1:
            lines.append('      <barline location="right"><bar-style>light-heavy</bar-style></barline>')
        lines.append("    </measure>")
    lines += ["  </part>", "</score-partwise>", ""]
    return "\n".join(lines)


def check(measures, beats, beat_type):
    m_len = beats * 16 // beat_type
    for i, (rh, lh) in enumerate(measures):
        for name, staff in (("RH", rh), ("LH", lh)):
            total = sum(int(t.rstrip("~").split(":")[1]) for t in staff.split())
            assert total == m_len, f"measure {i + 1} {name}: {total} != {m_len}"


ODE = [  # Beethoven, Symphony No. 9 theme, C major
    ("E4:4 E4:4 F4:4 G4:4", "C3+G3:16"),
    ("G4:4 F4:4 E4:4 D4:4", "G2+G3:16"),
    ("C4:4 C4:4 D4:4 E4:4", "C3+G3:16"),
    ("E4:6 D4:2 D4:8", "G2+G3:8 G2+F3:8"),
    ("E4:4 E4:4 F4:4 G4:4", "C3+G3:16"),
    ("G4:4 F4:4 E4:4 D4:4", "G2+G3:16"),
    ("C4:4 C4:4 D4:4 E4:4", "C3+G3:16"),
    ("D4:6 C4:2 C4:8", "G2+F3:8 C3+E3:8"),
    ("D4:4 D4:4 E4:4 C4:4", "G2+G3:16"),
    ("D4:4 E4:2 F4:2 E4:4 C4:4", "C3+G3:16"),
    ("D4:4 E4:2 F4:2 E4:4 D4:4", "G2+G3:16"),
    ("C4:4 D4:4 G3:8", "C3+E3:8 G2:8"),
    ("E4:4 E4:4 F4:4 G4:4", "C3+G3:16"),
    ("G4:4 F4:4 E4:4 D4:4", "G2+G3:16"),
    ("C4:4 C4:4 D4:4 E4:4", "C3+G3:16"),
    ("D4:6 C4:2 C4:8", "G2+F3:8 C3+E3:8"),
]

TWINKLE = [  # Traditional, C major
    ("C4:4 C4:4 G4:4 G4:4", "C3:16"),
    ("A4:4 A4:4 G4:8", "F3:8 C3:8"),
    ("F4:4 F4:4 E4:4 E4:4", "F3:8 C3:8"),
    ("D4:4 D4:4 C4:8", "G2:8 C3:8"),
    ("G4:4 G4:4 F4:4 F4:4", "C3:8 G2:8"),
    ("E4:4 E4:4 D4:8", "C3:8 G2:8"),
    ("G4:4 G4:4 F4:4 F4:4", "C3:8 G2:8"),
    ("E4:4 E4:4 D4:8", "C3:8 G2:8"),
    ("C4:4 C4:4 G4:4 G4:4", "C3:16"),
    ("A4:4 A4:4 G4:8", "F3:8 C3:8"),
    ("F4:4 F4:4 E4:4 E4:4", "F3:8 C3:8"),
    ("D4:4 D4:4 C4:8", "G2:8 C3:8~"),
]
# Final low C is tied over into a closing whole note so the bundled set exercises ties.
TWINKLE.append(("C4+E4+G4:16", "C3:16"))

MINUET = [  # Minuet in G, BWV Anh. 114 (attr. Christian Petzold), first section (repeated)
    ("D5:4 G4:2 A4:2 B4:2 C5:2", "G3+B3+D4:8 A3:4"),
    ("D5:4 G4:4 G4:4", "B3:12"),
    ("E5:4 C5:2 D5:2 E5:2 F#5:2", "C4:12"),
    ("G5:4 G4:4 G4:4", "B3:12"),
    ("C5:4 D5:2 C5:2 B4:2 A4:2", "A3:12"),
    ("B4:4 C5:2 B4:2 A4:2 G4:2", "G3:12"),
    ("F#4:4 G4:2 A4:2 B4:2 G4:2", "D4:4 B3:4 G3:4"),
    ("A4:12", "D4:4 D3:2 C4:2 B3:2 A3:2"),
    ("D5:4 G4:2 A4:2 B4:2 C5:2", "B3:8 A3:4"),
    ("D5:4 G4:4 G4:4", "G3:4 B3:4 G3:4"),
    ("E5:4 C5:2 D5:2 E5:2 F#5:2", "C4:12"),
    ("G5:4 G4:4 G4:4", "B3:4 C4:2 B3:2 A3:2 G3:2"),
    ("C5:4 D5:2 C5:2 B4:2 A4:2", "A3:8 F#3:4"),
    ("B4:4 C5:2 B4:2 A4:2 G4:2", "G3:8 B3:4"),
    ("A4:4 B4:2 A4:2 G4:2 F#4:2", "C4:4 D4:4 D3:4"),
    ("G4:12", "G3:8 G2:4"),
]

if __name__ == "__main__":
    out = Path(sys.argv[1])
    out.mkdir(parents=True, exist_ok=True)
    for name, title, composer, fifths, beats, bt, bpm, ms, rep in [
        ("ode_to_joy", "Ode to Joy", "Ludwig van Beethoven", 0, 4, 4, 100, ODE, None),
        ("twinkle_twinkle", "Twinkle Twinkle Little Star", "Traditional", 0, 4, 4, 90, TWINKLE, None),
        ("minuet_in_g", "Minuet in G", "Christian Petzold (attr.)", 1, 3, 4, 110, MINUET, (0, 15)),
    ]:
        check(ms, beats, bt)
        (out / f"{name}.musicxml").write_text(song_xml(title, composer, fifths, beats, bt, bpm, ms, rep))
        print("wrote", name)
