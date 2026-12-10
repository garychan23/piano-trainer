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
            staffs: dict[str, str] = {}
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
                elif el.tag == "forward":
                    # An invisible rest: still counts towards its voice's beats.
                    dur = Fraction(int(float(el.findtext("duration", "0") or 0)), divisions)
                    v = el.findtext("voice", "1")
                    voices[v] += dur
                    staffs.setdefault(v, el.findtext("staff", "1"))
                elif el.tag == "note":
                    if el.find("pitch") is not None: pitched += 1
                    if el.find("grace") is not None or el.find("chord") is not None or el.find("cue") is not None:
                        continue
                    dur = Fraction(int(float(el.findtext("duration", "0") or 0)), divisions)
                    v = el.findtext("voice", "1")
                    voices[v] += dur
                    staffs.setdefault(v, el.findtext("staff", "1"))
            expected = Fraction(beats * 4, beat_type)
            c = checks[i]
            if c is None:
                c = checks[i] = MeasureCheck(m.get("number", str(i + 1)), m.get("implicit") == "yes",
                                             expected, {}, 0)
            c.pitched += pitched
            for v, total in voices.items():
                c.voice_totals[f"{part.get('id')}:{staffs.get(v, '1')}:{v}"] = total
    out = [c for c in checks if c is not None]
    for i, c in enumerate(out):
        edge = i == 0 or i == len(out) - 1 or c.implicit
        # Any voice running past the bar is wrong. A second voice may legitimately cover only
        # part of the bar, but each staff needs one voice that fills it (except pickup/last bars).
        by_staff = collections.defaultdict(list)
        for key, total in c.voice_totals.items():
            if total > c.expected: c.rhythm_ok = False
            by_staff[key.rsplit(":", 1)[0]].append(total)
        if not edge and any(max(ts) < c.expected for ts in by_staff.values()):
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


def _time_for(quarters: Fraction) -> tuple[int, int] | None:
    """A time signature lasting [quarters] quarter notes: x/4 for small whole numbers of
    beats, compound 9/8 or 12/8 for longer bars of dotted beats, x/8 for odd eighths (7/8)."""
    eighths = quarters * 2
    if eighths.denominator != 1 or eighths <= 0: return None
    e = int(eighths)
    if quarters.denominator == 1 and quarters <= 5: return int(quarters), 4   # 2/4, 3/4, 5/4
    if e % 3 == 0 and e >= 9: return e, 8                                   # 9/8, 12/8
    if quarters.denominator == 1: return int(quarters), 4
    return e, 8


def _set_time(measure: ET.Element, beats: int, beat_type: int):
    attrs = measure.find("attributes")
    if attrs is None:
        attrs = ET.Element("attributes")
        idx = 0
        for j, el in enumerate(list(measure)):
            if el.tag == "print": idx = j + 1
        measure.insert(idx, attrs)
    t = attrs.find("time")
    if t is None:
        t = ET.Element("time")
        idx = 0
        for j, el in enumerate(list(attrs)):
            if el.tag in ("footnote", "level", "divisions", "key"): idx = j + 1
        attrs.insert(idx, t)
    for ch in list(t): t.remove(ch)
    t.attrib.clear()
    ET.SubElement(t, "beats").text = str(beats)
    ET.SubElement(t, "beat-type").text = str(beat_type)


def fix_time_signatures(tree: ET.ElementTree, checks: list[MeasureCheck], min_run: int = 3) -> list[str]:
    """Audiveris sometimes misreads a time signature (12/8 read as 4/4), which makes every
    bar look wrong. When several bars in a row all fill exactly the same other length, the
    notes are right and the signature isn't: rewrite it for that run (and restore it after)."""
    def fill(c: MeasureCheck):
        if not c.voice_totals: return None
        by_staff = collections.defaultdict(list)
        for key, total in c.voice_totals.items():
            by_staff[key.rsplit(":", 1)[0]].append(total)
        maxes = {max(v) for v in by_staff.values()}
        if len(maxes) != 1: return None
        f = maxes.pop()
        return f if f > 0 else None

    fills = [fill(c) for c in checks]
    parts = tree.getroot().findall("part")
    fixes = []
    n = len(checks)

    def plausible(f, expected):
        return f is not None and f != expected and expected / 2 <= f <= expected * 2 and _time_for(f) is not None

    # 1. A whole stretch under one signature where most bars agree on another length:
    #    the signature itself was misread (the odd bar that disagrees is a real error).
    runs = []
    i = 0
    while i < n:
        j = i
        while j + 1 < n and checks[j + 1].expected == checks[i].expected:
            j += 1
        runs.append((i, j))
        i = j + 1
    whole = set()
    for i, j in runs:
        counts = collections.Counter(f for f in fills[i:j + 1] if f is not None)
        if not counts: continue
        f, k = counts.most_common(1)[0]
        if j - i + 1 >= min_run and k >= 0.5 * (j - i + 1) and plausible(f, checks[i].expected):
            whole.add((i, j, f))
    # 2. Shorter runs of identical bars inside a stretch (a 9/8 passage in a 4/4 piece).
    segments = [(i, j, f) for i, j, f in whole]
    covered = {k for i, j, _ in whole for k in range(i, j + 1)}
    i = 0
    while i < n:
        f = fills[i]
        if i in covered or not plausible(f, checks[i].expected):
            i += 1; continue
        j = i
        while j + 1 < n and j + 1 not in covered and fills[j + 1] == f and checks[j + 1].expected == checks[i].expected:
            j += 1
        if j - i + 1 >= min_run: segments.append((i, j, f))
        i = j + 1
    for i, j, f in sorted(segments):
        sig = _time_for(f)
        orig = _time_for(checks[i].expected)
        if sig:
            for part in parts:
                ms = part.findall("measure")
                if i < len(ms): _set_time(ms[i], *sig)
                after = j + 1
                if orig and after < len(ms) and after < n and checks[after].expected == checks[i].expected:
                    has_time = ms[after].find("attributes/time") is not None
                    if not has_time: _set_time(ms[after], *orig)
            fixes.append(f"bars {checks[i].number}-{checks[j].number}: time signature read as "
                         f"{checks[i].expected} quarters, notes fill {sig[0]}/{sig[1]}")
    return fixes


def has_tempo(tree: ET.ElementTree) -> bool:
    root = tree.getroot()
    return any(s.get("tempo") for s in root.iter("sound")) or next(root.iter("metronome"), None) is not None


def set_start_tempo(tree: ET.ElementTree, qpm: float):
    """Adds the opening tempo (quarter notes per minute) to the first measure."""
    part = tree.getroot().find("part")
    m = part.find("measure") if part is not None else None
    if m is None: return
    d = ET.Element("direction", {"placement": "above"})
    dt = ET.SubElement(d, "direction-type")
    met = ET.SubElement(dt, "metronome")
    ET.SubElement(met, "beat-unit").text = "quarter"
    ET.SubElement(met, "per-minute").text = f"{qpm:g}"
    ET.SubElement(d, "sound", {"tempo": f"{qpm:g}"})
    idx = 0
    for j, el in enumerate(list(m)):
        if el.tag in ("print", "attributes"): idx = j + 1
        else: break
    m.insert(idx, d)
