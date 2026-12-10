"""Piano Trainer PDF converter.

  python -m pianotrainer_omr convert song.pdf [-o out.pianoscore.zip]
  python -m pianotrainer_omr batch "D:\\Claude Projects\\Piano App\\Sheet Music" [-o outdir]
  python -m pianotrainer_omr serve [--port 8765]
  python -m pianotrainer_omr bench "D:\\...\\Sheet Music" [-o bench-results] [--engines audiveris,homr,oemer]
"""
import argparse
import os
import sys
import zipfile

from . import __version__
from .convert import convert, ConvertError


def main(argv=None):
    ap = argparse.ArgumentParser(prog="pianotrainer_omr", description="Turn sheet-music PDFs into Piano Trainer scores.")
    ap.add_argument("--audiveris", help="path to Audiveris.exe if it isn't found automatically")
    ap.add_argument("--version", action="version", version=__version__)
    sub = ap.add_subparsers(dest="cmd", required=True)
    c = sub.add_parser("convert", help="convert one PDF")
    c.add_argument("pdf"); c.add_argument("-o", "--output")
    b = sub.add_parser("batch", help="convert every PDF in a folder, plus one library pack of them all")
    b.add_argument("folder"); b.add_argument("-o", "--output")
    b.add_argument("--skip", action="append", default=[], help="file name to skip (repeatable)")
    s = sub.add_parser("serve", help="let the phone app send PDFs to this PC")
    s.add_argument("--port", type=int, default=8765)
    be = sub.add_parser("bench", help="compare OMR engines on a folder of PDFs")
    be.add_argument("folder"); be.add_argument("-o", "--output", default="bench-results")
    be.add_argument("--engines", default="audiveris,homr,oemer")
    a = ap.parse_args(argv)

    try:
        if a.cmd == "convert":
            path, _ = convert(a.pdf, a.output, a.audiveris)
            print(f"Wrote {path}")
        elif a.cmd == "batch":
            out = a.output or os.path.join(a.folder, "Converted")
            os.makedirs(out, exist_ok=True)
            made, failed = [], []
            for name in sorted(os.listdir(a.folder)):
                if not name.lower().endswith(".pdf") or name in a.skip: continue
                target = os.path.join(out, os.path.splitext(name)[0].strip() + ".pianoscore.zip")
                if os.path.exists(target) and os.path.getmtime(target) > os.path.getmtime(os.path.join(a.folder, name)):
                    print(f"Already converted: {name}"); made.append(target); continue
                try:
                    convert(os.path.join(a.folder, name), target, a.audiveris); made.append(target)
                except ConvertError as e:
                    print(f"FAILED {name}: {e}"); failed.append(name)
            pack = os.path.join(out, "Piano Trainer library.zip")
            with zipfile.ZipFile(pack, "w", zipfile.ZIP_STORED) as z:
                for p in made: z.write(p, os.path.basename(p))
            print(f"\n{len(made)} converted, {len(failed)} failed. Library pack for the phone: {pack}")
        elif a.cmd == "serve":
            from .server import serve
            serve(a.port, a.audiveris)
        elif a.cmd == "bench":
            from .bench import bench
            bench(a.folder, a.output, a.audiveris, tuple(e.strip() for e in a.engines.split(",") if e.strip()))
    except ConvertError as e:
        print(e, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
