pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "PianoApp"

include(":app")
include(":core:model")      // Song model + timing math (pure Kotlin)
include(":core:import")     // MusicXML / MXL / MIDI import (pure Kotlin). OMR client joins here in M4.
include(":core:input")      // NoteInput interface shared by MIDI and mic input (pure Kotlin)
include(":core:game")       // Timeline, keyboard layout, falling-notes viewport (pure Kotlin)
include(":core:transcribe") // Recorded playing -> notation, MusicXML and page layout (pure Kotlin)
include(":playback")        // Native SoundFont synth (TinySoundFont + Oboe) and transport
include(":midi")            // Bluetooth LE and USB MIDI input (FP-90X)
