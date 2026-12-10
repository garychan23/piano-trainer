"""Note-level comparison of an OMR result against ground-truth MusicXML (no repeat unrolling).

Each note is (measure index, onset in quarters, MIDI pitch, duration in quarters). Reports
precision/recall for pitch+onset ("notes right") and for pitch+onset+duration ("rhythm too").
"""
import sys, zipfile, collections
import xml.etree.ElementTree as ET

STEP = {"C": 0, "D": 2, "E": 4, "F": 5, "G": 7, "A": 9, "B": 11}

def read(path):
    if path.endswith(".mxl"):
        z = zipfile.ZipFile(path)
        name = next(n for n in z.namelist() if not n.startswith("META-INF") and n.endswith(".xml"))
        return ET.fromstring(z.read(name))
    return ET.parse(path).getroot()

def notes(path):
    root = read(path)
    out = collections.Counter()
    for part in root.iter("part"):
        div = 1
        for mi, m in enumerate(part.iter("measure")):
            cur = last = 0.0
            for el in m:
                if el.tag == "attributes" and el.find("divisions") is not None:
                    div = float(el.find("divisions").text)
                elif el.tag == "backup": cur -= float(el.findtext("duration")) / div
                elif el.tag == "forward": cur += float(el.findtext("duration")) / div
                elif el.tag == "note":
                    if el.find("grace") is not None: continue
                    d = float(el.findtext("duration", "0")) / div
                    start = last if el.find("chord") is not None else cur
                    if el.find("chord") is None: last = cur; cur += d
                    p = el.find("pitch")
                    if p is None: continue
                    midi = (int(p.findtext("octave")) + 1) * 12 + STEP[p.findtext("step")] + round(float(p.findtext("alter", "0")))
                    out[(mi, round(start, 3), midi, round(d, 3))] += 1
    return out

def prf(gt, got, key):
    g = collections.Counter(); o = collections.Counter()
    for k, n in gt.items(): g[key(k)] += n
    for k, n in got.items(): o[key(k)] += n
    tp = sum((g & o).values())
    return tp / max(1, sum(o.values())), tp / max(1, sum(g.values()))

if __name__ == "__main__":
    gt, got = notes(sys.argv[1]), notes(sys.argv[2])
    p1, r1 = prf(gt, got, lambda k: k[:3])
    p2, r2 = prf(gt, got, lambda k: k)
    print(f"notes={sum(gt.values())} pitch+onset P={p1:.3f} R={r1:.3f} | +duration P={p2:.3f} R={r2:.3f}")
