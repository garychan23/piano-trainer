package com.pianotrainer.app

import android.app.Application
import androidx.room.Room
import com.pianotrainer.app.data.AppDatabase
import com.pianotrainer.app.data.LibraryBackup
import com.pianotrainer.app.data.SettingsStore
import com.pianotrainer.app.data.SongRepository
import com.pianotrainer.midi.MidiConnectionManager
import com.pianotrainer.playback.Player
import com.pianotrainer.playback.SoundFontInstaller
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import com.pianotrainer.app.audio.PianoOutput
import java.io.File

/** Simple manual dependency container (no DI framework needed at this size). */
class PianoApplication : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var repository: SongRepository
        private set

    /** Keeps a copy of the library in a file on the phone or in Google Drive. */
    lateinit var backup: LibraryBackup
        private set

    lateinit var settings: SettingsStore
        private set

    /** Bluetooth / USB MIDI connection to the piano, shared by every screen. */
    lateinit var midi: MidiConnectionManager
        private set

    /** Sends songs to the piano over MIDI when "Play through the piano" is on. */
    @Volatile var pianoOutput: PianoOutput? = null
        private set

    /** One audio engine for the whole app, created once the SoundFont is on disk. */
    lateinit var player: Deferred<Player?>
        private set

    override fun onCreate() {
        super.onCreate()
        installCrashLogger()
        val db = Room.databaseBuilder(this, AppDatabase::class.java, "piano.db")
            .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3)
            .build()
        settings = SettingsStore(this)
        repository = SongRepository(this, db.songDao(), settings, db.folderDao())
        appScope.launch { runCatching { repository.seedBundledSongs() } }
        backup = LibraryBackup(this, repository, appScope).also { it.start() }
        midi = MidiConnectionManager(this, appScope)
        player = appScope.async(Dispatchers.IO) {
            runCatching { Player.create(SoundFontInstaller.install(this@PianoApplication).absolutePath) }.getOrNull()
        }
        // Keep the engines in step with calibration.
        appScope.launch {
            settings.settings.collect { s ->
                midi.inputOffsetMs = s.midiOffsetMs
                player.await()?.outputLatencyAdjustMs = s.outputLatencyAdjustMs
                pianoOutput?.channel = s.pianoChannel
            }
        }
        // Route the song to the piano when that's switched on and the piano can receive.
        appScope.launch {
            val p = player.await() ?: return@launch
            val out = PianoOutput(p, midi)
            out.channel = settings.settings.value.pianoChannel
            pianoOutput = out
            combine(settings.settings, midi.canSendToPiano) { s, can -> s.soundOnPiano && can }
                .distinctUntilChanged()
                .collect { on -> if (on) out.start() else out.stop() }
        }
        midi.autoConnect()
    }

    /** File holding the last crash's stack trace, shown once on the next launch so it can be shared. */
    val crashFile: File get() = File(filesDir, "last_crash.txt")

    private fun installCrashLogger() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                crashFile.writeText(
                    "Piano Trainer ${packageManager.getPackageInfo(packageName, 0).versionName}\n" +
                        "Android ${android.os.Build.VERSION.RELEASE} (${android.os.Build.MODEL})\n" +
                        "Thread: ${thread.name}\n\n" + e.stackTraceToString()
                )
            }
            previous?.uncaughtException(thread, e)
        }
    }
}
