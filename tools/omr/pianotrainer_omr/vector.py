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
