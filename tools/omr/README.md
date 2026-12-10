# Piano Trainer PDF converter (runs on the PC)

Turns sheet-music PDFs into scores the phone app can play, with a confidence score for
every measure so the app's correction editor can take you straight to the bars that need
a look.

The phone can't do this itself: the best open-source recogniser (Audiveris) is a large Java
program, and the neural alternatives need a GPU. Your PC (Ryzen 5800, RTX 3070 Ti) runs it
in 20 to 60 seconds per song.

## One-time setup (Windows)

1. Install **Audiveris 5.11 or newer** with the Windows installer from
   <https://github.com/Audiveris/audiveris/releases> (it includes its own Java).
2. Install **Python 3.11 or newer** from <https://www.python.org/downloads/>. Tick
   "Add python.exe to PATH" in the installer.
3. Double-click `setup.bat` in this folder. It creates a private Python environment and
   checks that Audiveris is found.

If Audiveris is installed somewhere unusual, set the `AUDIVERIS` environment variable to
the full path of `Audiveris.exe`, or pass `--audiveris "C:\path\to\Audiveris.exe"`.

## Three ways to use it

**Convert from the phone.** Double-click `start-converter.bat` and leave the window open.
It prints an address like `192.168.1.20:8765`. In the app, open Settings, type that
address under "PDF converter on your PC", and tap "Save and test". From then on, picking a
PDF in the app's Import button sends it to the PC and brings the score back. The first time,
Windows asks whether Python may use the network: allow it on private networks.

**Convert the whole folder at once.** Double-click `convert-sheet-music.bat`. It converts
every PDF in `D:\Claude Projects\Piano App\Sheet Music` (skipping Hanon and the two scanned
Merry Christmas Mr. Lawrence copies) into `Sheet Music\Converted\`, and makes
`Piano Trainer library.zip`. Copy that one file to the phone (Google Drive, USB cable, or
email) and import it in the app: every song is added in one go.

**Benchmark engines.** `run-benchmark.bat` runs Audiveris (and homr and oemer if you've
installed them with `.venv\Scripts\python -m pip install homr oemer`) over the folder and
writes `bench-results\bench.md`.

Command-line equivalents:

```
.venv\Scripts\python -m pianotrainer_omr convert "song.pdf"
.venv\Scripts\python -m pianotrainer_omr batch "D:\Claude Projects\Piano App\Sheet Music"
.venv\Scripts\python -m pianotrainer_omr serve --port 8765
.venv\Scripts\python -m pianotrainer_omr bench "D:\...\Sheet Music" -o bench-results
```

Recognition results are cached by the PDF's contents (in `%LOCALAPPDATA%\pianotrainer-omr`),
so converting the same file again is instant.

## What happens to a PDF

1. **Vector or scan?** Born-digital PDFs (exports from MuseScore, Sibelius, Flat) go to
   Audiveris untouched: they're already perfectly clean. Scanned pages are rendered at
   300 DPI and cleaned with OpenCV: non-local-means denoise, deskew (the rotation that makes
   the staff lines' projection sharpest), dewarp (per-strip vertical offsets fitted with a
   smooth curve, for pages that bow near the spine), and adaptive threshold.
2. **Recognition.** Audiveris finds staves, measures, noteheads, rhythms and writes MusicXML,
   plus its project file with where everything is on the page.
3. **Confidence per measure** (0 to 1), from three independent checks:
   - *Notes printed vs found.* Notation programs draw every notehead with a music-font
     character, so the PDF itself says exactly how many noteheads each measure has, and
     where. Each printed head is matched to a recognised head on the same spot (a head half
     a staff space off is a different pitch). Missing, extra or misplaced heads lower the
     score the most.
   - *Rhythm.* Every voice's durations must add up to the time signature.
   - *Audiveris's own certainty* about each notehead in context.

   Below 0.75 the app flags the measure as "to check". The reasons are shown in the editor,
   e.g. "found 7 of the 9 notes printed here".
4. **Package.** `Song.pianoscore.zip` holds `score.musicxml` (confidence also stored in each
   measure as an invisible direction), `layout.json` (where each measure is on its page,
   confidence and reasons) and the page images the editor shows beside the notes.

## Why Audiveris

Measured on your PDFs (born-digital, so the printed noteheads are an exact answer key):
on the clean MuseScore and Sibelius exports it found every notehead in the right place
on most songs, and 90 to 100 % of measures had correct rhythm. It's weaker on handwritten-style
fonts (the Inkpen font in "Legends of Azeroth") and on very dense passages; those are the
measures the confidence score flags.

homr (a newer neural recogniser) is the strongest alternative and is worth comparing on
your PC with `run-benchmark.bat`. Its model files couldn't be downloaded in the cloud
workspace where this was built, so it hasn't been measured on your music yet. oemer is
older and generally less accurate than homr on printed piano music.
