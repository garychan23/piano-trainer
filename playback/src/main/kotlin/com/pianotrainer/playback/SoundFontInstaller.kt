package com.pianotrainer.playback

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * TinySoundFont loads from a file path, so the bundled SoundFont is copied out of the
 * APK once (about 32 MB) and reused afterwards.
 */
object SoundFontInstaller {
    const val ASSET_NAME = "soundfonts/GeneralUser-GS.sf2"

    suspend fun install(context: Context): File = withContext(Dispatchers.IO) {
        val target = File(context.filesDir, "GeneralUser-GS.sf2")
        val expected = context.assets.openFd(ASSET_NAME).use { it.length }
        if (!target.exists() || target.length() != expected) {
            val tmp = File(target.path + ".tmp")
            context.assets.open(ASSET_NAME).use { input -> tmp.outputStream().use { input.copyTo(it, 1 shl 16) } }
            tmp.renameTo(target)
        }
        target
    }
}
