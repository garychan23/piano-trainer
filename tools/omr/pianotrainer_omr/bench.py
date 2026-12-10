"""Benchmark OMR engines on a folder of PDFs.

Ground truth comes from the PDFs themselves: born-digital scores draw every notehead with
a music-font glyph, so we know how many notes each page really has. For every engine we
report notes found vs printed (per page, so a miss on one page can't hide behind an extra
on another) and the share of measures whose beats add up.

Audiveris always runs. homr and oemer run when their command-line tools are installed
(pip install homr / pip install oemer; both use the GPU if PyTorch/ONNX can see it).
"""
from __future__ import annotations

import collections
import csv
import os
import shutil
import subprocess
import tempfile
import time

import pymupdf

from .convert import convert, ConvertError
from .score import read_mxl_bytes, check_measures
from .vector import pdf_page_noteheads, page_is_raster


def _pitched_per_page(tree) -> dict[int, int]:
    pages = collections.Counter()
    part = tree.getroot().find("part")
    page = 0
    for m in part.findall("measure") if part is not None else []:
        pr = m.find("print")
        if pr is not None and pr.get("new-page") == "yes": page += 1
    for p in tree.getroot().findall("part"):
        page = 0
        for m in p.findall("measure"):
            pr = m.find("print")
            if pr is not None and pr.get("new-page") == "yes": page += 1
            pages[page] += sum(1 for n in m.iter("note") if n.find("pitch") is not None)
    return pages


def _page_score(printed: list[int | None], found: dict[int, int]) -> tuple[int, int, int]:
    """(printed total, found total, notes that agree page by page = sum of min per page)."""
    p = f = agree = 0
    for i, n in enumerate(printed):
        if n is None: continue
        g = found.get(i, 0)
        p += n; f += g; agree += min(n, g)
    return p, f, agree


def _image_engine(cmd_name: str, pdf: str, work: str):
    """Runs homr/oemer page by page on 300 DPI renders and returns one MusicXML tree per page."""
    from . import preprocess
    exe = shutil.which(cmd_name)
    if not exe: return None
    doc = pymupdf.open(pdf)
    trees = []
    for i, page in enumerate(doc):
        img = preprocess.render_page(page, 300)
        png = os.path.join(work, f"{cmd_name}-p{i + 1}.png")
        with open(png, "wb") as f: f.write(preprocess.encode_png(img))
        if cmd_name == "homr":
            subprocess.run([exe, png], stdout=subprocess.DEVNULL, stderr=subprocess.STDOUT, timeout=1800)
            out = os.path.splitext(png)[0] + ".musicxml"
        else:
            subprocess.run([exe, png, "-o", work], stdout=subprocess.DEVNULL, stderr=subprocess.STDOUT, timeout=1800)
            out = os.path.join(work, os.path.splitext(os.path.basename(png))[0] + ".musicxml")
        trees.append(read_mxl_bytes(open(out, "rb").read()) if os.path.exists(out) else None)
    return trees


def bench(folder: str, out_dir: str, audiveris: str | None = None, engines=("audiveris", "homr", "oemer"), log=print):
    os.makedirs(out_dir, exist_ok=True)
    pdfs = sorted(f for f in os.listdir(folder) if f.lower().endswith(".pdf"))
    rows = []
    for name in pdfs:
        path = os.path.join(folder, name)
        doc = pymupdf.open(path)
        if any(page_is_raster(p) for p in doc):
            log(f"{name}: scanned pages, no printed-notehead ground truth (converted, not scored)")
        printed = [pdf_page_noteheads(p) for p in doc]
        printed = [len(g) if g is not None else None for g in printed]
        for engine in engines:
            t = time.time()
            row = {"file": name, "engine": engine, "pages": len(doc)}
            try:
                if engine == "audiveris":
                    pkg = os.path.join(out_dir, os.path.splitext(name)[0] + ".pianoscore.zip")
                    _, s = convert(path, pkg, audiveris, log=log)
                    import zipfile, io
                    tree = read_mxl_bytes(zipfile.ZipFile(pkg).read("score.musicxml"))
                    found = _pitched_per_page(tree)
                    checks = check_measures(tree)
                    row.update(lowConfidence=s["lowConfidence"], meanConfidence=s["meanConfidence"])
                else:
                    with tempfile.TemporaryDirectory() as work:
                        trees = _image_engine(engine, path, work)
                    if trees is None:
                        log(f"  {engine} isn't installed, skipping"); continue
                    found, checks = {}, []
                    for i, tr in enumerate(trees):
                        if tr is None: continue
                        found[i] = sum(_pitched_per_page(tr).values())
                        checks += check_measures(tr)
                p, f, agree = _page_score(printed, found)
                row.update(printed=p or None, found=f, recall=round(agree / p, 3) if p else None,
                           precision=round(agree / f, 3) if f and p else None,
                           measures=len(checks), rhythmOk=sum(1 for c in checks if c.rhythm_ok))
            except (ConvertError, subprocess.SubprocessError, OSError) as e:
                row["error"] = str(e)[:200]
            row["seconds"] = round(time.time() - t, 1)
            rows.append(row)
            log(f"  {engine}: {row}")
    keys = ["file", "engine", "pages", "printed", "found", "recall", "precision", "measures", "rhythmOk",
            "lowConfidence", "meanConfidence", "seconds", "error"]
    with open(os.path.join(out_dir, "bench.csv"), "w", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, keys); w.writeheader()
        for r in rows: w.writerow({k: r.get(k, "") for k in keys})
    with open(os.path.join(out_dir, "bench.md"), "w", encoding="utf-8") as f:
        f.write("| File | Engine | Notes found / printed | Recall | Precision | Measures with correct beats | Seconds |\n")
        f.write("|---|---|---|---|---|---|---|\n")
        for r in rows:
            nf = f"{r.get('found', '')} / {r.get('printed') or 'n/a'}"
            rb = f"{r.get('rhythmOk', '')} / {r.get('measures', '')}"
            f.write(f"| {r['file']} | {r['engine']} | {nf} | {r.get('recall', '') or ''} | "
                    f"{r.get('precision', '') or ''} | {rb} | {r.get('seconds')} |\n")
        tot = collections.defaultdict(lambda: [0, 0, 0, 0, 0])
        for r in rows:
            if r.get("printed"):
                t = tot[r["engine"]]
                t[0] += r["printed"]; t[1] += r["found"]; t[2] += round(r["recall"] * r["printed"])
                t[3] += r["rhythmOk"]; t[4] += r["measures"]
        f.write("\n| Engine | Recall (all files) | Precision | Measures with correct beats |\n|---|---|---|---|\n")
        for e, (p, fo, ag, ok, ms) in tot.items():
            f.write(f"| {e} | {ag / p:.3f} | {ag / max(1, fo):.3f} | {ok}/{ms} |\n")
    log(f"Wrote {os.path.join(out_dir, 'bench.md')}")
    return rows
