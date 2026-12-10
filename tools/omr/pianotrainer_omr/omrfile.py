"""Reads an Audiveris .omr project (a zip) for what the correction editor needs:
the page image, where each measure sits on the page, and how sure Audiveris was
about each notehead.

Layout of the zip (Audiveris 5.x):
  book.xml
  sheet#N/BINARY.png      binarised page image, the coordinate space of everything below
  sheet#N/sheet#N.xml     <picture width height>, <interline main>, <page><system> with
                          <part><staff left right><lines><line><point x y>..., and
                          <stack id left right expected duration excess special> per measure,
                          plus <head pitch shape grade ctx-grade staff><bounds x y w h> inters.
"""
from __future__ import annotations

import re
import zipfile
from dataclasses import dataclass, field
from fractions import Fraction
import xml.etree.ElementTree as ET


@dataclass
class Staff:
    id: int
    left: int
    right: int
    top: float
    bottom: float


@dataclass
class Stack:
    left: int
    right: int
    expected: Fraction | None
    duration: Fraction | None
    excess: Fraction | None


@dataclass
class Head:
    staff: int
    x: float
    y: float
    w: float
    h: float
    grade: float
    ctx_grade: float

    @property
    def cx(self): return self.x + self.w / 2

    @property
    def cy(self): return self.y + self.h / 2


@dataclass
class System:
    staves: list[Staff]
    stacks: list[Stack]
    top: float = 0.0      # band the editor shows: halfway to the neighbouring systems
    bottom: float = 0.0

    @property
    def staff_top(self): return min(s.top for s in self.staves)

    @property
    def staff_bottom(self): return max(s.bottom for s in self.staves)


@dataclass
class Sheet:
    number: int
    width: int
    height: int
    interline: int
    image_png: bytes
    systems: list[System] = field(default_factory=list)
    heads: list[Head] = field(default_factory=list)


def _frac(v):
    if v is None or v == "": return None
    try: return Fraction(v)
    except (ValueError, ZeroDivisionError): return None


def read_omr(path: str) -> list[Sheet]:
    z = zipfile.ZipFile(path)
    names = z.namelist()
    sheets = []
    for n in names:
        m = re.match(r"sheet#(\d+)/sheet#\1\.xml$", n)
        if m: sheets.append((int(m.group(1)), n))
    sheets.sort()
    out = []
    for number, n in sheets:
        root = ET.fromstring(z.read(n))
        pic = root.find(".//picture")
        il = root.find(".//interline")
        img_name = f"sheet#{number}/BINARY.png"
        sheet = Sheet(
            number=number,
            width=int(pic.get("width")) if pic is not None else 0,
            height=int(pic.get("height")) if pic is not None else 0,
            interline=int(il.get("main")) if il is not None else 20,
            image_png=z.read(img_name) if img_name in names else b"",
        )
        for sys_el in root.iter("system"):
            staves = []
            for st in sys_el.iter("staff"):
                ys = [float(p.get("y")) for line in st.iter("line") for p in line.iter("point")]
                if not ys or st.get("id") is None: continue
                staves.append(Staff(int(st.get("id")), int(float(st.get("left", 0))),
                                    int(float(st.get("right", 0))), min(ys), max(ys)))
            stacks = []
            for sk in sys_el.findall("stack"):
                # A courtesy measure at the end of a system (key/time change) isn't a real bar.
                if sk.get("special") == "CAUTIONARY": continue
                stacks.append(Stack(int(float(sk.get("left"))), int(float(sk.get("right"))),
                                    _frac(sk.get("expected")), _frac(sk.get("duration")),
                                    _frac(sk.get("excess"))))
            if staves and stacks:
                sheet.systems.append(System(staves, stacks))
        for h in root.iter("head"):
            b = h.find("bounds")
            if b is None or h.get("staff") is None: continue
            sheet.heads.append(Head(int(h.get("staff")), float(b.get("x")), float(b.get("y")),
                                    float(b.get("w")), float(b.get("h")),
                                    float(h.get("grade", 0)), float(h.get("ctx-grade", h.get("grade", 0)))))
        _assign_bands(sheet)
        out.append(sheet)
    return out


def _assign_bands(sheet: Sheet):
    """Give each system a vertical band to crop: its staves plus every notehead attached to
    them (low ledger-line notes can hang far below), with some headroom, but never past the
    midpoint to the neighbouring system's content."""
    systems = sorted(sheet.systems, key=lambda s: s.staff_top)
    il = sheet.interline
    content = []
    for s in systems:
        ids = {st.id for st in s.staves}
        ys = [(h.y, h.y + h.h) for h in sheet.heads if h.staff in ids]
        top = min([s.staff_top] + [a for a, _ in ys]) - 2 * il
        bottom = max([s.staff_bottom] + [b for _, b in ys]) + 2 * il
        content.append((top, bottom))
    for i, s in enumerate(systems):
        top, bottom = content[i]
        if i > 0: top = max(top, (content[i - 1][1] + content[i][0]) / 2)
        if i + 1 < len(systems): bottom = min(bottom, (content[i][1] + content[i + 1][0]) / 2)
        s.top = max(0.0, top)
        s.bottom = min(float(sheet.height or bottom), bottom)
    sheet.systems = systems


def system_for_y(sheet: Sheet, y: float):
    """The system a point belongs to: the one whose band contains it, else the nearest."""
    best, best_d = None, None
    for s in sheet.systems:
        d = 0.0 if s.top <= y < s.bottom else min(abs(y - s.top), abs(y - s.bottom))
        if best is None or d < best_d: best, best_d = s, d
    return best
