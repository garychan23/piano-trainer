"""PDF -> Piano Trainer score package.

A package is a zip the app imports:
  layout.json        pages, and for every written measure: page, box on the page, confidence, reasons
  score.musicxml     the recognised score (confidence also stored per measure, invisibly)
  pages/page-N.png   the page images the boxes refer to (what the correction editor shows)
"""
from __future__ import annotations

import datetime as _dt
import glob
import hashlib
import io
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile
from dataclasses import dataclass

import pymupdf

from . import __version__
from .omrfile import read_omr, Sheet, system_for_y
from .score import (read_mxl_bytes, merge_movements, check_measures, add_confidence, to_bytes,
                    fix_time_signatures, has_tempo, set_start_tempo)
from .vector import pdf_page_noteheads, page_is_raster, pdf_start_tempo

LOW = 0.75   # the app highlights measures below this
HIGH = 0.9


class ConvertError(Exception):
    pass


# ---------------------------------------------------------------- Audiveris

def cache_root() -> str:
    base = os.environ.get("PTOMR_CACHE") or os.path.join(
        os.environ.get("LOCALAPPDATA") or os.path.expanduser("~/.cache"), "pianotrainer-omr")
    return os.path.join(base, "audiveris")


def find_audiveris(explicit: str | None = None) -> list[str]:
    """Command prefix that runs Audiveris. Order: --audiveris, $AUDIVERIS, the usual
    Windows install folders, then PATH."""
    cands = []
    if explicit: cands.append(explicit)
    if os.environ.get("AUDIVERIS"): cands.append(os.environ["AUDIVERIS"])
    if os.name == "nt":
        for base in (os.environ.get("ProgramFiles", r"C:\Program Files"),
                     os.environ.get("LOCALAPPDATA", "")):
            if not base: continue
            cands += glob.glob(os.path.join(base, "Audiveris*", "Audiveris.exe"))
            cands += glob.glob(os.path.join(base, "Audiveris*", "bin", "Audiveris.bat"))
            cands += glob.glob(os.path.join(base, "Programs", "Audiveris*", "Audiveris.exe"))
    for name in ("Audiveris", "audiveris"):
        p = shutil.which(name)
        if p: cands.append(p)
    for c in cands:
        if c and os.path.exists(c):
            return [c]
    raise ConvertError("Couldn't find Audiveris. Install it, or pass --audiveris \"C:\\path\\to\\Audiveris.exe\" "
                       "(or set the AUDIVERIS environment variable).")


def run_audiveris(cmd: list[str], input_path: str, out_dir: str, timeout: int = 1800, log=print) -> tuple[str, list[str]]:
    args = cmd + ["-batch", "-export", "-output", out_dir, "--", input_path]
    log(f"  Audiveris: {os.path.basename(input_path)}")
    proc = subprocess.run(args, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=timeout,
                          creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
    stem = os.path.splitext(os.path.basename(input_path))[0]
    omr = os.path.join(out_dir, stem + ".omr")
    mxls = sorted(glob.glob(os.path.join(glob.escape(out_dir), glob.escape(stem) + "*.mxl")),
                  key=lambda p: [int(x) if x.isdigit() else x for x in re.split(r"(\d+)", p)])
    if not os.path.exists(omr) or not mxls:
        tail = proc.stdout.decode("utf-8", "replace")[-2000:]
        raise ConvertError(f"Audiveris didn't produce a score for {os.path.basename(input_path)}.\n{tail}")
    return omr, mxls


# ---------------------------------------------------------------- input preparation

def prepare_input(pdf_path: str, work: str, log=print) -> tuple[str, list[dict]]:
    """Vector PDFs go to Audiveris untouched. If any page is a scan, every page is rendered
    (scans cleaned up with OpenCV) into an image PDF so page numbering stays the same."""
    doc = pymupdf.open(pdf_path)
    raster = [page_is_raster(p) for p in doc]
    info = [{"page": i + 1, "kind": "scan" if r else "vector"} for i, r in enumerate(raster)]
    if not any(raster):
        return pdf_path, info
    from . import preprocess  # OpenCV only needed for scans
    out = pymupdf.open()
    for i, page in enumerate(doc):
        if raster[i]:
            img, meta = preprocess.preprocess_page(page, dpi=300)
            info[i].update(meta)
            log(f"  page {i + 1}: scan cleaned up (deskew {meta['deskewDegrees']} deg)")
        else:
            img = preprocess.render_page(page, dpi=300)
        png = preprocess.encode_png(img)
        h, w = img.shape
        p = out.new_page(width=w * 72 / 300, height=h * 72 / 300)
        p.insert_image(p.rect, stream=png)
    stem = os.path.splitext(os.path.basename(pdf_path))[0]
    prepared = os.path.join(work, stem + ".pdf")
    out.save(prepared)
    return prepared, info


# ---------------------------------------------------------------- confidence

@dataclass
class MeasureLayout:
    index: int
    number: str
    page: int
    bbox: list[int]
    staff: list[int]
    heads: int
    printed: int | None
    uncertain: int
    rhythm_ok: bool
    rhythm_note: str | None
    confidence: float
    reasons: list[str]


def _beats(fr) -> str:
    q = float(fr)
    return f"{q:g}"


def calibrate_glyphs(glyphs, sx, sy, sheet):
    """PDF glyph positions -> page pixels. Music fonts differ in where a notehead's origin
    sits (Opus/Inkpen vs SMuFL), so measure the typical offset between printed heads and
    the heads Audiveris found on this page, and remove it before matching."""
    pts = [(gx * sx, gy * sy) for gx, gy in glyphs]
    if not sheet.heads: return pts
    il = sheet.interline
    dxs, dys = [], []
    for x, y in pts:
        best = None
        for h in sheet.heads:
            dx, dy = h.cx - x, h.cy - y
            if abs(dx) <= 1.5 * il and abs(dy) <= 1.5 * il:
                d = dx * dx + dy * dy
                if best is None or d < best[0]: best = (d, dx, dy)
        if best: dxs.append(best[1]); dys.append(best[2])
    if len(dxs) < 10: return pts
    dxs.sort(); dys.sort()
    mx, my = dxs[len(dxs) // 2], dys[len(dys) // 2]
    return [(x + mx, y + my) for x, y in pts]


def match_heads(points, heads, interline) -> int:
    """How many printed noteheads have a detected head on the same spot. A head half a
    staff space off is a different pitch, so the vertical tolerance is tight."""
    free = list(heads)
    matched = 0
    for (x, y) in sorted(points):
        best, best_d = None, None
        for h in free:
            dx, dy = abs(h.cx - x), abs(h.cy - y)
            if dx <= 0.9 * interline and dy <= 0.3 * interline:
                d = dx + 2 * dy
                if best is None or d < best_d: best, best_d = h, d
        if best is not None:
            free.remove(best)
            matched += 1
    return matched


def measure_confidence(heads, printed, uncertain, mean_ctx, rhythm_ok, misplaced=0) -> tuple[float, list[str]]:
    """0..1. The main signal is agreement between the noteheads Audiveris found and the
    noteheads the PDF actually drew there; then whether the beats add up; then how sure
    Audiveris was about each head in context."""
    c = 1.0
    reasons = []
    if printed is not None:
        if printed != heads:
            hi, lo = max(printed, heads), min(printed, heads)
            c *= (lo / hi) ** 1.5 if hi else 1.0
            c = min(c, 0.7)
            if heads < printed:
                reasons.append(f"found {heads} of the {printed} notes printed here")
            else:
                reasons.append(f"found {heads} notes but only {printed} are printed here")
        elif misplaced > 0:
            c *= max(0.3, 1 - misplaced / max(1, printed)) ** 1.5
            c = min(c, 0.7)
            reasons.append(f"{misplaced} note{'s' if misplaced > 1 else ''} may be on the wrong line or space")
    else:
        c *= 0.92  # nothing to cross-check against
    if not rhythm_ok:
        c *= 0.55
        reasons.append("beats don't add up to the time signature")
    if heads:
        frac = uncertain / heads
        c *= 1 - 0.6 * frac
        if uncertain:
            reasons.append(f"{uncertain} notehead{'s' if uncertain > 1 else ''} looked uncertain")
        c *= 0.85 + 0.15 * min(1.0, mean_ctx / 0.9)
    return round(max(0.0, min(1.0, c)), 3), reasons


def build_layout(sheets: list[Sheet], pdf_path: str, checks, input_is_original: bool) -> list[MeasureLayout]:
    doc = pymupdf.open(pdf_path)
    glyphs_by_page = {}
    if input_is_original:
        for i, page in enumerate(doc):
            glyphs_by_page[i] = (pdf_page_noteheads(page), page.rect.width, page.rect.height)
    out = []
    mi = 0
    for si, sheet in enumerate(sheets):
        glyphs, pw, ph = glyphs_by_page.get(sheet.number - 1, (None, 1, 1))
        # A music font whose noteheads we don't recognise gives a near-zero count: don't
        # treat that as "Audiveris invented every note", just skip the cross-check.
        if glyphs is not None and len(glyphs) < 0.5 * len(sheet.heads):
            glyphs = None
        sx = sheet.width / pw if glyphs is not None else 1
        sy = sheet.height / ph if glyphs is not None else 1
        if glyphs is not None:
            glyphs = calibrate_glyphs(glyphs, sx, sy, sheet)
            sx = sy = 1.0
        for system in sheet.systems:
            staff_ids = {s.id for s in system.staves}
            for stack in system.stacks:
                if mi >= len(checks): break
                chk = checks[mi]
                hs = [h for h in sheet.heads if h.staff in staff_ids and stack.left <= h.cx < stack.right]
                uncertain = sum(1 for h in hs if h.ctx_grade < 0.5)
                mean_ctx = sum(h.ctx_grade for h in hs) / len(hs) if hs else 1.0
                printed = None
                misplaced = 0
                if glyphs is not None:
                    pts = [(gx * sx, gy * sy) for (gx, gy) in glyphs
                           if stack.left <= gx * sx < stack.right and system_for_y(sheet, gy * sy) is system]
                    printed = len(pts)
                    misplaced = printed - match_heads(pts, hs, sheet.interline)
                note = None
                if not chk.rhythm_ok and chk.worst_total is not None:
                    note = f"{_beats(chk.worst_total)} of {_beats(chk.expected)} beats"
                conf, reasons = measure_confidence(len(hs), printed, uncertain, mean_ctx, chk.rhythm_ok, misplaced)
                if note: reasons = [r.replace("beats don't add up to the time signature",
                                              f"beats add up to {note}") for r in reasons]
                out.append(MeasureLayout(
                    index=mi, number=chk.number, page=si,
                    bbox=[stack.left, int(system.top), stack.right - stack.left, int(system.bottom - system.top)],
                    staff=[int(system.staff_top), int(system.staff_bottom)],
                    heads=len(hs), printed=printed, uncertain=uncertain,
                    rhythm_ok=chk.rhythm_ok, rhythm_note=note, confidence=conf, reasons=reasons))
                mi += 1
    # Any measures Audiveris exported that we couldn't place on a page (rare): keep them, unplaced.
    while mi < len(checks):
        chk = checks[mi]
        out.append(MeasureLayout(mi, chk.number, -1, [0, 0, 0, 0], [0, 0], 0, None, 0, chk.rhythm_ok, None,
                                 0.5, ["couldn't locate this measure on the page"]))
        mi += 1
    return out


# ---------------------------------------------------------------- package

def title_for(pdf_path: str) -> str:
    """The file name is the most reliable title: PDF metadata titles are often leftovers
    ("score-3ff95...", "Blackmill---One.mp3") from whatever made the file."""
    stem = os.path.splitext(os.path.basename(pdf_path))[0]
    return re.sub(r"\s+", " ", stem.replace("_", " ")).strip() or "Untitled"


def convert(pdf_path: str, out_path: str | None = None, audiveris: str | None = None, log=print) -> tuple[str, dict]:
    """Converts one PDF and writes the package next to it (or to out_path). Returns (path, summary)."""
    pdf_path = os.path.abspath(pdf_path)
    title = title_for(pdf_path)
    log(f"Converting {os.path.basename(pdf_path)}")
    with tempfile.TemporaryDirectory(prefix="ptomr-") as work:
        # Audiveris names outputs after the input file; a plain name avoids odd characters.
        safe = os.path.join(work, "input.pdf")
        shutil.copyfile(pdf_path, safe)
        prepared, page_info = prepare_input(safe, work, log)
        # Audiveris output is cached by the PDF's hash, so re-converting (after a converter
        # update, or the same file sent twice) skips the slow recognition step.
        digest = hashlib.sha256(open(pdf_path, "rb").read()).hexdigest()[:24]
        out_dir = os.path.join(cache_root(), digest)
        cached = glob.glob(os.path.join(out_dir, "*.omr"))
        if cached and glob.glob(os.path.join(out_dir, "*.mxl")):
            log("  using the cached recognition result")
            omr_path = cached[0]
            mxls = sorted(glob.glob(os.path.join(out_dir, "*.mxl")),
                          key=lambda p: [int(x) if x.isdigit() else x for x in re.split(r"(\d+)", p)])
        else:
            tmp_out = os.path.join(work, "out")
            os.makedirs(tmp_out)
            omr_path, mxls = run_audiveris(find_audiveris(audiveris), prepared, tmp_out, log=log)
            os.makedirs(out_dir, exist_ok=True)
            for p in [omr_path] + mxls:
                shutil.copy2(p, out_dir)
            omr_path = os.path.join(out_dir, os.path.basename(omr_path))
            mxls = [os.path.join(out_dir, os.path.basename(p)) for p in mxls]
        trees = [read_mxl_bytes(open(p, "rb").read()) for p in mxls]
        tree = merge_movements(trees) if len(trees) > 1 else trees[0]
        checks = check_measures(tree)
        time_fixes = fix_time_signatures(tree, checks)
        if time_fixes:
            for f in time_fixes: log(f"  fixed {f}")
            checks = check_measures(tree)
        sheets = read_omr(omr_path)
        layout = build_layout(sheets, safe, checks, input_is_original=(prepared == safe))
        add_confidence(tree, [m.confidence for m in layout])
        tempo = None
        if not has_tempo(tree):
            tempo = pdf_start_tempo(pymupdf.open(pdf_path))
            if tempo:
                set_start_tempo(tree, round(tempo, 1))
                log(f"  tempo from the PDF: {tempo:g} quarter notes per minute")
        # The work title in the MusicXML is usually empty or "Untitled" from OMR.
        root = tree.getroot()
        work_el = root.find("work")
        if work_el is None:
            work_el = root.makeelement("work", {})
            root.insert(0, work_el)
        wt = work_el.find("work-title")
        if wt is None:
            wt = work_el.makeelement("work-title", {})
            work_el.append(wt)
        wt.text = title

        low = sum(1 for m in layout if m.confidence < LOW)
        summary = {
            "measures": len(layout),
            "lowConfidence": low,
            "meanConfidence": round(sum(m.confidence for m in layout) / max(1, len(layout)), 3),
            "notesFound": sum(m.heads for m in layout),
            "notesPrinted": (sum(m.printed for m in layout) if all(m.printed is not None for m in layout) else None),
            "rhythmOk": sum(1 for m in layout if m.rhythm_ok),
            "verifiedAgainstPdf": all(m.printed is not None for m in layout),
            "timeSignatureFixes": time_fixes,
            "startTempo": tempo,
        }
        doc = {
            "format": "pianotrainer-omr",
            "version": 1,
            "title": title,
            "source": os.path.basename(pdf_path),
            "engine": "Audiveris",
            "converter": __version__,
            "created": _dt.datetime.now().astimezone().isoformat(timespec="seconds"),
            "thresholds": {"low": LOW, "high": HIGH},
            "pages": [{"image": f"pages/page-{s.number}.png", "width": s.width, "height": s.height,
                       **({k: v for k, v in page_info[s.number - 1].items() if k != "page"}
                          if s.number - 1 < len(page_info) else {})}
                      for s in sheets],
            "measures": [{
                "index": m.index, "number": m.number, "page": m.page, "bbox": m.bbox, "staff": m.staff,
                "confidence": m.confidence, "reasons": m.reasons, "notesFound": m.heads,
                "notesPrinted": m.printed, "uncertainHeads": m.uncertain, "rhythmOk": m.rhythm_ok,
            } for m in layout],
            "summary": summary,
        }
        if out_path is None:
            out_path = os.path.splitext(pdf_path)[0] + ".pianoscore.zip"
        tmp = out_path + ".part"
        with zipfile.ZipFile(tmp, "w", zipfile.ZIP_DEFLATED) as z:
            z.writestr("layout.json", json.dumps(doc, indent=1, ensure_ascii=False))
            z.writestr("score.musicxml", to_bytes(tree))
            for s in sheets:
                z.writestr(f"pages/page-{s.number}.png", s.image_png, compress_type=zipfile.ZIP_STORED)
        os.replace(tmp, out_path)
    log(f"  {summary['measures']} measures, {low} to check, mean confidence {summary['meanConfidence']:.2f}"
        + (f", {summary['notesFound']}/{summary['notesPrinted']} notes found" if summary["notesPrinted"] else ""))
    return out_path, summary
