# Piano Trainer (milestone 1)

Android app (Kotlin, Jetpack Compose, min SDK 26) that turns sheet music into a falling-notes
practice game. This is milestone 1: music model, MusicXML/MIDI import, falling-notes view and playback.

## What works in M1
- Song library (Room) with 3 built-in public-domain songs: Ode to Joy, Twinkle Twinkle, Minuet in G.
- Import MusicXML (`.musicxml`, `.xml`), compressed MusicXML (`.mxl`) and MIDI (`.mid`) via the
  Import button or "Open with" from the Files app. PDF import comes in milestone 4.
- Parser handles chords, rests, multiple voices (backup/forward), ties, key/time signatures,
  tempo markings, dynamics (mapped to velocity), repeats with 1st/2nd endings, D.C./D.S./Fine/Coda.
- Falling-notes screen (landscape, full screen): notes fall onto an on-screen keyboard zoomed to the
  song's range; right hand blue, left hand orange; bar lines with bar numbers; keys light up as they play.
  Drawn on a Canvas each frame without recomposition. Tap the on-screen keys to hear a pitch.
- Playback through a SoundFont synth (TinySoundFont + Oboe, GeneralUser GS piano), sequenced inside the
  audio callback so sound and visuals stay locked. Visuals are shifted by the reported output latency.
- Controls: play/pause, restart, tempo 25–150 %, mute right/left hand, metronome, loop a range of bars,
  seek bar (snaps to bar starts).

## Project layout
| Module | What it holds |
|---|---|
| `core/model` | `Song`, `Note`, `Measure`, `TempoMap` (beats ⇄ ms), pitch helpers. Pure Kotlin. |
| `core/import` | `MusicXmlParser`, `MidiFileParser`, `SongImporter` (format detection, .mxl). Pure Kotlin. OMR client joins here in M4. |
| `core/input` | `NoteInput` interface shared by MIDI (M2) and microphone (M5) input. |
| `core/game` | `Timeline` (song → ms events, metronome beats), `KeyboardLayout`. Scoring joins here in M2. |
| `playback` | Native synth (C++: TinySoundFont + Oboe) and the Kotlin `Player` transport. |
| `app` | Compose UI, view models, Room database. |
| `tools/make_bundled_songs.py` | Generates the bundled MusicXML songs. |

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
- GeneralUser GS SoundFont v2.0.3 by S. Christian Collins — free to use in software; licence in
  `app/src/main/assets/soundfonts/GeneralUser-GS-LICENSE.txt`
