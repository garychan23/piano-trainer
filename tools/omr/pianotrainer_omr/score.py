"""MusicXML helpers for the converter: per-measure rhythm checks, merging Audiveris
movements, and writing the confidence of each measure into the score itself."""
from __future__ import annotations

import collections
import io
import zipfile
from fractions import Fraction
import xml.etree.ElementTree as ET


def read_mxl_bytes(data: bytes) -> ET.ElementTree:
    if data[:2] == b"PK":
        z = zipfile.ZipFile(io.BytesIO(data))
        root_path = None
        if "META-INF/container.xml" in z.namelist():
            c = ET.fromstring(z.read("META-INF/container.xml"))
            for el in c.iter():
                if el.tag.endswith("rootfile") and el.get("full-path"):
                    root_path = el.get("full-path"); break
        name = root_path or next(n for n in z.namelist()
                                 if not n.startswith("META-INF") and n.endswith((".xml", ".musicxml")))
        data = z.read(name)
    return ET.ElementTree(ET.fromstring(data))


def merge_movements(trees: list[ET.ElementTree]) -> ET.ElementTree:
    """Audiveris writes one file per movement when it thinks a new piece starts on a later
    page (a big title, an indented first system). For a piano piece that's almost always
    the same song continuing, so append each movement's measures to the first one's parts."""
    base = trees[0]
    base_parts = base.getroot().findall("part")
    for t in trees[1:]:
        parts = t.getroot().findall("part")
        for bp, p in zip(base_parts, parts):
            for m in p.findall("measure"):
                bp.append(m)
    return base


class MeasureCheck:
    __slots__ = ("number", "implicit", "expected", "voice_totals", "pitched", "rhythm_ok")

    def __init__(self, number, implicit, expected, voice_totals, pitched):
        self.number = number
        self.implicit = implicit
        self.expected = expected
        self.voice_totals = voice_totals
        self.pitched = pitched
        self.rhythm_ok = True

    @property
    def worst_total(self):
        if not self.voice_totals: return None
        return max(self.voice_totals.values(), key=lambda v: abs(v - self.expected))


def check_measures(tree: ET.ElementTree) -> list[MeasureCheck]:
    """One entry per written measure (taken across all parts): does every voice add up to
    the time signature? A short first measure (pickup) and a short last measure are fine."""
    parts = tree.getroot().findall("part")
    if not parts: return []
    n = max(len(p.findall("measure")) for p in parts)
    checks: list[MeasureCheck | None] = [None] * n
    for part in parts:
        divisions = 1
        beats, beat_type = 4, 4
        for i, m in enumerate(part.findall("measure")):
            voices: dict[str, Fraction] = collections.Counter()
            pitched = 0
            for el in m:
                if el.tag == "attributes":
                    d = el.find("divisions")
                    if d is not None:
                        try: divisions = int(float(d.text))
                        except (TypeError, ValueError): pass
                    t = el.find("time")
                    if t is not None and t.find("beats") is not None:
                        try:
                            beats = int(t.findtext("beats").split("+")[0])
                            beat_type = int(t.findtext("beat-type"))
                        except (TypeError, ValueError): pass
                elif el.tag == "note":
                    if el.find("pitch") is not None: pitched += 1
                    if el.find("grace") is not None or el.find("chord") is not None or el.find("cue") is not None:
                        continue
                    dur = Fraction(int(float(el.findtext("duration", "0") or 0)), divisions)
                    voices[el.findtext("voice", "1")] += dur
            expected = Fraction(beats * 4, beat_type)
            c = checks[i]
            if c is None:
                c = checks[i] = MeasureCheck(m.get("number", str(i + 1)), m.get("implicit") == "yes",
                                             expected, {}, 0)
            c.pitched += pitched
            for v, total in voices.items():
                c.voice_totals[f"{part.get('id')}:{v}"] = total
    out = [c for c in checks if c is not None]
    for i, c in enumerate(out):
        edge = i == 0 or i == len(out) - 1 or c.implicit
        for total in c.voice_totals.values():
            if total > c.expected or (total < c.expected and not edge):
                c.rhythm_ok = False
    return out


def add_confidence(tree: ET.ElementTree, confidences: list[float]):
    """Store each measure's confidence in the MusicXML, as an invisible
    <other-direction> at the start of the measure in the first part, so a plain
    .musicxml file still carries it (the app reads it when there's no layout.json)."""
    parts = tree.getroot().findall("part")
    if not parts: return
    for m, conf in zip(parts[0].findall("measure"), confidences):
        d = ET.Element("direction")
        dt = ET.SubElement(d, "direction-type")
        od = ET.SubElement(dt, "other-direction", {"print-object": "no"})
        od.text = f"omr-confidence {conf:.2f}"
        # After <print>/<attributes> so the measure's setup still comes first.
        idx = 0
        for j, el in enumerate(list(m)):
            if el.tag in ("print", "attributes"): idx = j + 1
            else: break
        m.insert(idx, d)


def to_bytes(tree: ET.ElementTree) -> bytes:
    buf = io.BytesIO()
    buf.write(b'<?xml version="1.0" encoding="UTF-8"?>\n')
    buf.write(b'<!DOCTYPE score-partwise PUBLIC "-//Recordare//DTD MusicXML 4.0 Partwise//EN" '
              b'"http://www.musicxml.org/dtds/partwise.dtd">\n')
    tree.write(buf, encoding="utf-8", xml_declaration=False)
    return buf.getvalue()
