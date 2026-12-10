package com.pianotrainer.app.data

import android.content.Context
import com.pianotrainer.game.ScoringConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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
    /** Play the song's notes through the connected piano instead of the phone. */
    val soundOnPiano: Boolean = false,
    /** Where the PDF converter runs on the PC, e.g. "192.168.1.20:8765". */
    val converterAddress: String = "",
    /** Library order: RECENT, TITLE, ADDED or CUSTOM. */
    val librarySort: String = "RECENT",
) {
    val scoring: ScoringConfig get() = ScoringConfig(perfectMs, goodMs.coerceAtLeast(perfectMs))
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
        soundOnPiano = prefs.getBoolean("soundOnPiano", false),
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
            .putBoolean("soundOnPiano", s.soundOnPiano)
            .putString("converterAddress", s.converterAddress.trim())
            .putString("librarySort", s.librarySort)
            .apply()
        _settings.value = s
    }
}
