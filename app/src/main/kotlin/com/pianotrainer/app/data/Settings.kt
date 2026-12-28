package com.pianotrainer.app.data

import android.content.Context
import com.pianotrainer.game.ScoringConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where songs are heard while a piano is connected. Without one it's always the phone. */
enum class SongSound(val label: String) { PHONE("Phone"), PIANO("Piano"), BOTH("Both") }

data class AppSettings(
    /** Extra audio delay on top of what Android reports (e.g. Bluetooth headphones). */
    val outputLatencyAdjustMs: Double = 0.0,
    /** Measured MIDI input delay (piano -> phone), subtracted from every played note. */
    val midiOffsetMs: Double = 0.0,
    val midiCalibrated: Boolean = false,
    val perfectMs: Double = 50.0,
    val goodMs: Double = 100.0,
    /** Practice: the song waits for you to play each note. */
    val waitMode: Boolean = false,
    /** Practice: one bar of clicks before starting. */
    val countIn: Boolean = true,
    /** Whether a connected piano, the phone's speaker or both play the song's notes. */
    val songSound: SongSound = SongSound.PIANO,
    /** In Play, also sound the hands you play yourself, as a guide. */
    val guideMyPart: Boolean = false,
    /**
     * MIDI channel (1..16) songs are sent on. The FP-90X plays the sound selected on its panel
     * on channel 4 only; the other channels get its basic General MIDI sounds.
     */
    val pianoChannel: Int = FP90X_CHANNEL,
    /** Where the PDF converter runs on the PC, e.g. "192.168.1.20:8765". */
    val converterAddress: String = "",
    /** Library order: RECENT, TITLE, ADDED or CUSTOM. */
    val librarySort: String = "RECENT",
) {
    val soundOnPiano: Boolean get() = songSound != SongSound.PHONE
    val soundOnPhone: Boolean get() = songSound != SongSound.PIANO
    val scoring: ScoringConfig get() = ScoringConfig(perfectMs, goodMs.coerceAtLeast(perfectMs))

    companion object { const val FP90X_CHANNEL = 4 }
}

/** Small key-value store for calibration and scoring settings. */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private fun read() = AppSettings(
        outputLatencyAdjustMs = prefs.getFloat("outputAdjust", 0f).toDouble(),
        midiOffsetMs = prefs.getFloat("midiOffset", 0f).toDouble(),
        midiCalibrated = prefs.getBoolean("midiCalibrated", false),
        perfectMs = prefs.getFloat("perfectMs", 50f).toDouble(),
        goodMs = prefs.getFloat("goodMs", 100f).toDouble(),
        waitMode = prefs.getBoolean("waitMode", false),
        countIn = prefs.getBoolean("countIn", true),
        // Up to 0.6 this was a switch between phone and piano, saved as "songOnPiano". And before that
        // "soundOnPiano" was the key while this was off by default; every save wrote it, so its
        // false says nothing about what was wanted.
        songSound = prefs.getString("songSound", null)?.let { s -> SongSound.entries.firstOrNull { it.name == s } }
            ?: if (prefs.getBoolean("songOnPiano", true)) SongSound.PIANO else SongSound.PHONE,
        guideMyPart = prefs.getBoolean("guideMyPart", false),
        pianoChannel = prefs.getInt("pianoChannel", AppSettings.FP90X_CHANNEL).coerceIn(1, 16),
        converterAddress = prefs.getString("converterAddress", "") ?: "",
        librarySort = prefs.getString("librarySort", "RECENT") ?: "RECENT",
    )

    fun update(block: (AppSettings) -> AppSettings) {
        val s = block(_settings.value)
        prefs.edit()
            .putFloat("outputAdjust", s.outputLatencyAdjustMs.toFloat())
            .putFloat("midiOffset", s.midiOffsetMs.toFloat())
            .putBoolean("midiCalibrated", s.midiCalibrated)
            .putFloat("perfectMs", s.perfectMs.toFloat())
            .putFloat("goodMs", s.goodMs.toFloat())
            .putBoolean("waitMode", s.waitMode)
            .putBoolean("countIn", s.countIn)
            .putString("songSound", s.songSound.name)
            .putBoolean("guideMyPart", s.guideMyPart)
            .putInt("pianoChannel", s.pianoChannel)
            .putString("converterAddress", s.converterAddress.trim())
            .putString("librarySort", s.librarySort)
            .apply()
        _settings.value = s
    }
}
