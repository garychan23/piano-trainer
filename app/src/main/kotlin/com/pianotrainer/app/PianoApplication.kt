package com.pianotrainer.app

import android.app.Application
import androidx.room.Room
import com.pianotrainer.app.data.AppDatabase
import com.pianotrainer.app.data.SongRepository
import com.pianotrainer.playback.Player
import com.pianotrainer.playback.SoundFontInstaller
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/** Simple manual dependency container (no DI framework needed at this size). */
class PianoApplication : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var repository: SongRepository
        private set

    /** One audio engine for the whole app, created once the SoundFont is on disk. */
    lateinit var player: Deferred<Player?>
        private set

    override fun onCreate() {
        super.onCreate()
        val db = Room.databaseBuilder(this, AppDatabase::class.java, "piano.db").build()
        repository = SongRepository(this, db.songDao())
        appScope.launch { runCatching { repository.seedBundledSongs() } }
        player = appScope.async(Dispatchers.IO) {
            runCatching { Player.create(SoundFontInstaller.install(this@PianoApplication).absolutePath) }.getOrNull()
        }
    }
}
