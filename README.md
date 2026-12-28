# Piano Trainer (milestone 4)

Android app (Kotlin, Jetpack Compose, min SDK 26) that turns sheet music into a falling-notes
practice game. This is milestone 1: music model, MusicXML/MIDI import, falling-notes view and playback.

## What works in M1
- Song library (Room) with 3 built-in public-domain songs: Ode to Joy, Twinkle Twinkle, Minuet in G.
- Import MusicXML (`.musicxml`, `.xml`), compressed MusicXML (`.mxl`) and MIDI (`.mid`) via the
  Import button or "Open with" from the Files app.
- Parser handles chords, rests, multiple voices (backup/forward), ties, key/time signatures,
  tempo markings, dynamics (mapped to velocity), repeats with 1st/2nd endings, D.C./D.S./Fine/Coda.
- Falling-notes screen (landscape, full screen): notes fall onto an on-screen keyboard zoomed to the
  song's range; right hand blue, left hand orange; bar lines with bar numbers; keys light up as they play.
  Drawn on a Canvas each frame without recomposition. Tap the on-screen keys to hear a pitch.
- Playback through a SoundFont synth (TinySoundFont + Oboe, GeneralUser GS piano), sequenced inside the
  audio callback so sound and visuals stay locked. Visuals are shifted by the reported output latency.
- Controls: play/pause, restart, tempo 25–150 %, mute right/left hand, metronome, loop a range of bars,
  seek bar (snaps to bar starts).

## What milestone 2 adds
- **Piano connection** (Piano & settings): Bluetooth LE MIDI scan for the FP-90X, connect, remember it,
  reconnect automatically after drop-outs (2 s → 30 s back-off), USB MIDI as an alternative (auto-connects
  when plugged in). Permissions: BLUETOOTH_SCAN/CONNECT on Android 12+, location on 11 and older.
- **Play mode** on the song screen: notes are scored as you play them on the piano. Perfect ±50 ms,
  Good ±100 ms (adjustable), wrong pitch = miss, extra notes counted separately. Notes turn green/yellow/red,
  keys you hold light up purple, accuracy and combo show top right. "You play R / L" lets the app play the
  other hand.
- **End-of-song summary**: accuracy, early/late tendency, hardest bars, dynamics comparison (MIDI velocity
  vs the score's dynamics). Full runs from the start save a best score to the library.
- **Calibration**: (1) sound vs picture slider for output delay (Bluetooth headphones), (2) piano timing,
  where you play along with 16 clicks and the median delay is stored and removed from every note.
- Timing uses the audio clock: the native engine publishes (song position, CLOCK_MONOTONIC time) for each
  audio buffer, so MIDI timestamps map onto the song timeline exactly.
- Test harness: `PerformanceReplay` feeds recorded MIDI performances through the same byte parser and scorer.

## What milestone 3 adds
- **Practice options** (sliders icon on the song screen):
  - **Wait mode**: in Play, the song clock stops at each note until you play it (the gate lives in the
    native audio callback, so the accompaniment waits too). Timing isn't scored; wrong keys are counted.
  - **Count-in**: one bar of clicks at the tempo and meter of the bar you start from, with the beats
    counted on screen. Starting mid-song (loop) doesn't replay the bar before it.
  - **Play through the piano**: when the FP-90X is connected, the song's notes are sent to it over MIDI
    and it plays them on its own sound engine; the phone keeps the metronome only.
- Hand practice: in Play, "You play R / L" makes the app play the other hand (through the phone or piano).
- Native sequencer host test: `playback/src/test/native/run.sh` (stub Oboe, real TinySoundFont).

## What milestone 4 adds
- **PDF import** through the converter on the PC (`tools/omr`, see its README): Audiveris recognition,
  OpenCV clean-up for scanned pages, and a confidence score for every measure checked against the
  noteheads the PDF actually prints. Three ways in: send a PDF from the phone to the PC over Wi-Fi
  (Settings → PDF converter), import a converted `.pianoscore.zip`, or import a whole
  `Piano Trainer library.zip` made by `convert-sheet-music.bat`.
- **Correction editor** (Check / Edit on a converted song's card): the original page beside the
  recognised notes, measure by measure. Low-confidence bars are red in the bar strip with the reason
  ("found 7 of the 9 notes printed here"); "To check ▶" jumps between them and "Looks right" marks one
  done. Tap a note to change its pitch (semitone or octave), length, position or hand, or delete it;
  "Add notes" then tap the grid to add. Set the tempo, undo, and play or loop the bar you're on.
  Fixes are saved immediately in `corrections.json` next to the score and applied whenever the song
  loads, so each bar only needs fixing once (and a repeat of a bar is fixed everywhere it's played).
- MusicXML and MIDI import still work as before.

## What 0.5.0 adds
- **Songs play through the connected piano by default.** In Listen the piano plays the song; in Play it
  plays the hand you aren't playing. Notes go out on MIDI channel 4, the only channel on which the FP-90X
  uses the sound selected on its panel. Settings has the on/off switch, a channel choice and a test chord.
- **Play my part too** (practice options): the piano also plays your own hand or hands, softly.
- Keys you're holding are never re-struck or released by the song (`PianoKeySharing`).
- With the count-in or metronome on, piano notes are held back to match the phone's clicks.

## What 0.6.0 adds
- **Record** (button in the library): records what you play on the connected piano, or on the on-screen keys.
  With the metronome on you get a bar of clicks and the cleanest rhythm; with it off, play freely and the
  app works out the beat. Every take is saved to the library with its original timing.
- **Sheet music from a recording**: rhythm (down to 1/32, triplets, ties, crushed notes), left and right hand,
  key, 3/4 or 4/4 and bar lines are worked out and drawn as a two-staff piano score. Play it back as written
  or as you played it, or practise it as falling notes.
- **Adjust**: half/double tempo, time signature, bar line position, key, shortest note, triplets and how the
  hands are split. Tap a note to move it to the other hand or delete it. Everything can be undone.
- **Share** as PDF or MusicXML (opens in MuseScore).
- MusicXML import now uses the loudness stored on each note, when the file has it.

## What 0.9.0 adds
- **Edit a recording's notes**: tap a note to change its pitch, timing, length, hand, accent or roll, or delete it. "Add notes" puts new ones where you tap.
- **Choose where songs play**: phone, piano or both.
- **Lower staff clef** per recording (bass, treble, treble an octave lower), **12/8 time**, and **tempos you can type**.
- **Rolled chords and accents** are read from imported scores, found in recordings, played and drawn.

## What 0.9.1 adds
- Fixes a crash when Android hands over the Bluetooth piano before it knows its ports.
- **8va** for the upper staff of a recording: written an octave lower, sounding the same.
- **Move a note by a whole beat**, in recordings and imported songs, also across bar lines.
- MusicXML and MIDI imports can be edited too, not only songs from PDFs.

## Project layout
| Module | What it holds |
|---|---|
| `core/model` | `Song`, `Note`, `Measure`, `TempoMap` (beats ⇄ ms), pitch helpers, `ScoreCorrections` (editor fixes). Pure Kotlin. |
| `core/import` | `MusicXmlParser`, `MidiFileParser`, `SongImporter` (format detection, .mxl). Pure Kotlin. Reads the converter's per-measure confidence. |
| `core/input` | `NoteInput` interface (MIDI now, microphone in M5) and the raw MIDI byte parser. |
| `core/transcribe` | Recording -> written music: `RhythmFinder` (beat and rhythm), `HandSplitter`, `KeyFinder`, `Transcriber`, `MusicXmlWriter`, and `ScoreLayout` (engraving). Pure Kotlin. |
| `core/game` | `Timeline`, `KeyboardLayout`, `ScoringEngine` and the `PerformanceReplay` test harness. |
| `midi` | Bluetooth LE / USB MIDI connection manager and `MidiNoteInput`. |
| `playback` | Native synth (C++: TinySoundFont + Oboe) and the Kotlin `Player` transport. |
| `app` | Compose UI, view models, Room database. |
| `tools/make_bundled_songs.py` | Generates the bundled MusicXML songs. |
| `tools/omr` | The PC converter (Python): `convert`, `batch`, `serve` for the phone, `bench` for engine comparison. |

## Build
Open the folder in Android Studio (Ladybug or newer) and run, or from a terminal:
```
gradlew :app:assembleRelease      # APK at app/build/outputs/apk/release/app-release.apk
gradlew test                      # unit tests (parser, MIDI, timing math, timeline, keyboard)
```
Needs Android SDK 36, NDK 27.0.12077973 and CMake 3.22.1 (Android Studio installs them on first sync).
The release build is signed with your personal key if `keystore.properties` exists in the project root
(edit its `storeFile` path to where you keep `pianotrainer-release.jks`), otherwise with the debug key.
Always sign with the same key so updates install over the old version and keep your library.

## Third-party
- TinySoundFont (MIT) — `playback/src/main/cpp/third_party/tsf.h`
- Oboe (Apache 2.0)
- Bravura music font by Steinberg (SIL Open Font License), licence in `app/src/main/assets/fonts/Bravura-OFL.txt`
- GeneralUser GS SoundFont v2.0.3 by S. Christian Collins — free to use in software; licence in
  `app/src/main/assets/soundfonts/GeneralUser-GS-LICENSE.txt`
