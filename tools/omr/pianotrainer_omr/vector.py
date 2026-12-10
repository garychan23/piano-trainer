"""Reads the noteheads a notation program drew with its music font, straight from a
born-digital PDF. That gives an independent count of how many notes each measure
really has, which is the strongest confidence signal we have: if Audiveris found
fewer heads than the PDF drew in a measure, it missed something there.
"""
from __future__ import annotations

from .bench_metrics import NOTEHEADS, font_family


def pdf_page_noteheads(page):
    """(cx, cy) centres in PDF points of every font-drawn notehead on the page,
    or None when the page has no music-font text (raster scans, Flat.io exports)."""
    out, seen = [], False
    for b in page.get_text("rawdict")["blocks"]:
        for l in b.get("lines", []):
            for s in l["spans"]:
                fam = font_family(s["font"])
                if not fam: continue
                seen = True
                for ch in s["chars"]:
                    if ord(ch["c"]) in NOTEHEADS[fam]:
                        x0, y0, x1, y1 = ch["bbox"]
                        # Glyph boxes include the font's ascent; the head sits on the origin line.
                        ox, oy = ch["origin"]
                        out.append(((x0 + x1) / 2, oy))
    return out if seen else None


def page_is_raster(page) -> bool:
    """True when the page is essentially one big picture (a scan) rather than vector notation."""
    area = page.rect.width * page.rect.height
    if area <= 0: return False
    covered = 0.0
    for info in page.get_image_info():
        x0, y0, x1, y1 = info["bbox"]
        covered += max(0, x1 - x0) * max(0, y1 - y0)
    if covered / area < 0.5: return False
    # Pages with a picture behind vector notation (a background, a logo) still count as vector.
    return len(page.get_drawings()) < 50 and pdf_page_noteheads(page) is None


# Metronome-mark note symbols -> length in quarter notes.
_MET_NOTES = {0xECA3: 2.0, 0xECA5: 1.0, 0xECA7: 0.5, 0x2669: 1.0, 0x266A: 0.5}
_MET_DOT = {0xECB7, 0x2E}
_OPUS_NOTES = {"h": 2.0, "q": 1.0, "e": 0.5}


def pdf_start_tempo(doc) -> float | None:
    """The opening metronome mark ("♩ = 82", "q. = 69") from the first page's text, as
    quarter notes per minute. Audiveris doesn't read these, and without one every song
    would play at 120."""
    import re
    page = doc[0]
    lines = []
    for b in page.get_text("rawdict")["blocks"]:
        for l in b.get("lines", []):
            chars = [(ch["c"], s["font"]) for s in l["spans"] for ch in s["chars"]]
            lines.append((l["bbox"][1], chars))
    for _, chars in sorted(lines, key=lambda t: t[0]):
        text = "".join(c for c, _ in chars)
        m = re.search(r"=\s*(?:c\.\s*|ca\.?\s*)?(\d{2,3})(?!\d)", text)
        if not m: continue
        bpm = float(m.group(1))
        if not 20 <= bpm <= 300: continue
        before = chars[:m.start()]
        unit, dotted = 1.0, False
        for c, font in reversed(before[-4:]):
            o = ord(c)
            if o in _MET_DOT and unit == 1.0 and not dotted and c != "=":
                dotted = True
            elif o in _MET_NOTES:
                unit = _MET_NOTES[o]; break
            elif c in _OPUS_NOTES and ("opus" in font.lower() or "engraver" in font.lower() or "text" in font.lower()):
                unit = _OPUS_NOTES[c]; break
        return bpm * unit * (1.5 if dotted else 1.0)
    return None
