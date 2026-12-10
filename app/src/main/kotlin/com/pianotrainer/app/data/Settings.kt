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
    )

    fun update(block: (AppSettings) -> AppSettings) {
        val s = block(_settings.value)
        prefs.edit()
            .putFloat("outputAdjust", s.outputLatencyAdjustMs.toFloat())
            .putFloat("midiOffset", s.midiOffsetMs.toFloat())
            .putBoolean("midiCalibrated", s.midiCalibrated)
            .putFloat("perfectMs", s.perfectMs.toFloat())
            .putFloat("goodMs", s.goodMs.toFloat())
            .apply()
        _settings.value = s
    }
}
