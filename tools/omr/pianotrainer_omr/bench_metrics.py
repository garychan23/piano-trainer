"""Benchmark metrics for OMR output on born-digital PDFs.

Ground truth proxy: noteheads drawn with music-font glyphs in the PDF's text layer
(MuseScore MScore/Leland/Bravura, Sibelius Opus/Inkpen). Compared per page with the
pitched notes the OMR engine produced, plus a rhythm check: the share of measures whose
voices add up to the time signature.
"""
import sys, zipfile, collections
import xml.etree.ElementTree as ET
import pymupdf

NOTEHEADS = {
    # SMuFL (Leland, Bravura, Petaluma...)
    "smufl": {0xE0A2, 0xE0A3, 0xE0A4},
    # MuseScore 2 "MScore" private encoding: whole, half, black
    # (MuseScore 3's "MScore" font moved to SMuFL codepoints, so accept both.)
    "mscore": {0xE12B, 0xE12C, 0xE12D, 0xE0A2, 0xE0A3, 0xE0A4},
    # Sibelius Opus/Inkpen (Mac Roman bytes 0xCF black, 0xFA half, 'w' whole)
    "opus": {0x0153, 0x02D9, 0x77},
    "inkpen": {0xF0CF, 0xF0FA, 0xF077},
}

def font_family(font):
    f = font.lower()
    if "text" in f or "special" in f or "script" in f: return None
    if "mscore" in f: return "mscore"
    if "opus" in f or "maestro" in f: return "opus"  # Finale's Maestro shares Opus's layout
    if "inkpen" in f: return "inkpen"
    if any(k in f for k in ("leland", "bravura", "petaluma", "emmentaler", "finale")): return "smufl"
    return None

def pdf_noteheads(path):
    """Noteheads per page, or None for pages whose notation isn't drawn with a music font."""
    doc = pymupdf.open(path)
    out = []
    for page in doc:
        n, seen_music_font = 0, False
        for b in page.get_text("rawdict")["blocks"]:
            for l in b.get("lines", []):
                for s in l["spans"]:
                    fam = font_family(s["font"])
                    if not fam: continue
                    seen_music_font = True
                    n += sum(1 for ch in s["chars"] if ord(ch["c"]) in NOTEHEADS[fam])
        out.append(n if seen_music_font else None)
    return out

def read_score(path):
    if path.endswith(".mxl"):
        z = zipfile.ZipFile(path)
        name = next(n for n in z.namelist() if not n.startswith("META-INF") and n.endswith(".xml"))
        return ET.fromstring(z.read(name))
    return ET.parse(path).getroot()

def omr_stats(path):
    """Pitched notes per page (page breaks from <print new-page>) and the rhythm-valid measure share."""
    root = read_score(path)
    pages = collections.Counter()
    measures_ok = measures_total = 0
    for part in root.iter("part"):
        page = 0
        divisions, beats, beat_type = 1, 4, 4
        for m in part.iter("measure"):
            pr = m.find("print")
            if pr is not None and pr.get("new-page") == "yes": page += 1
            voices = collections.Counter()
            cursor, maxc = 0, 0
            for el in m:
                if el.tag == "attributes":
                    d = el.find("divisions"); divisions = int(float(d.text)) if d is not None else divisions
                    t = el.find("time")
                    if t is not None and t.find("beats") is not None:
                        try: beats, beat_type = int(t.find("beats").text), int(t.find("beat-type").text)
                        except ValueError: pass
                elif el.tag == "note":
                    if el.find("grace") is not None: 
                        if el.find("pitch") is not None: pages[page] += 1
                        continue
                    dur = int(float(el.findtext("duration", "0")))
                    if el.find("pitch") is not None: pages[page] += 1
                    if el.find("chord") is None:
                        voices[el.findtext("voice", "1")] += dur
                elif el.tag == "backup": pass
            expected = beats * 4 * divisions // beat_type
            implicit = m.get("implicit") == "yes"
            if voices:
                measures_total += 1
                if implicit or all(v == expected for v in voices.values()): measures_ok += 1
    return dict(pages), measures_ok, measures_total

if __name__ == "__main__":
    pdf, omr = sys.argv[1], sys.argv[2]
    gt = pdf_noteheads(pdf)
    pages, ok, total = omr_stats(omr)
    print(gt, pages, ok, total)
