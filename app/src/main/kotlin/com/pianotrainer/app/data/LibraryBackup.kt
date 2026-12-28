package com.pianotrainer.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.net.toUri
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.pianotrainer.app.PianoApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit

data class BackupState(
    /** The backup file's name, or null when no backup is set up. */
    val fileName: String? = null,
    /** "Google Drive", or null for anywhere else. */
    val place: String? = null,
    val savedAt: Long? = null,
    val saving: Boolean = false,
    val error: String? = null,
)

/**
 * Keeps one file, on the phone or in Google Drive, up to date with the whole library.
 *
 * The file is picked in Android's own file picker, so no Google sign-in is needed here: the Drive
 * app takes what's written and uploads it. (Drive offers single files there, not folders.)
 */
class LibraryBackup(
    private val context: Context,
    private val repository: SongRepository,
    private val scope: CoroutineScope,
) {
    // Its own file, because Android's device backup must not carry it over: access to the
    // picked file doesn't move to another phone.
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val saving = Mutex()

    private val _state = MutableStateFlow(
        BackupState(
            fileName = prefs.getString("name", null),
            place = prefs.getString("place", null),
            savedAt = prefs.getLong("savedAt", 0).takeIf { it > 0 },
            error = prefs.getString("error", null),
        ),
    )
    val state: StateFlow<BackupState> = _state.asStateFlow()

    private val target: Uri? get() = prefs.getString("uri", null)?.toUri()

    /** Schedules a save whenever the library changes. */
    @OptIn(FlowPreview::class)
    fun start() {
        scope.launch {
            combine(repository.songs, repository.folders) { _, _ -> }.debounce(1000).collect {
                if (target != null && _state.value.error == null && repository.fingerprint() != prefs.getString("fingerprint", null)) schedule()
            }
        }
    }

    /** Starts backing up to [uri], a file just made in the file picker. */
    fun use(uri: Uri) {
        scope.launch {
            saving.withLock {
                release()
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                val kept = runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }.isSuccess
                if (!kept) {
                    _state.value = BackupState(error = "That place doesn't let the app keep saving to it. Pick another one.")
                    return@launch
                }
                val name = withContext(Dispatchers.IO) { displayName(uri) } ?: "Library backup"
                val place = if (uri.authority.orEmpty().startsWith("com.google.android.apps.docs")) "Google Drive" else null
                prefs.edit().putString("uri", uri.toString()).putString("name", name).putString("place", place).apply()
                _state.value = BackupState(fileName = name, place = place)
            }
            save(force = true)
        }
    }

    /** Stops backing up. The file stays where it is. */
    fun stop() {
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
        scope.launch { saving.withLock { release(); _state.value = BackupState() } }
    }

    fun saveNow() { scope.launch { save(force = true) } }

    /** Returns false when trying again later might help. */
    suspend fun save(force: Boolean = false): Boolean = saving.withLock {
        // A save that has begun is finished, so a newer one can't leave half a file behind.
        withContext(NonCancellable + Dispatchers.IO) {
            val uri = target ?: return@withContext true
            val fingerprint = repository.fingerprint()
            if (!force && fingerprint == prefs.getString("fingerprint", null)) return@withContext true
            _state.value = _state.value.copy(saving = true)
            // Built here first, so the time the backup file is open and incomplete is short.
            val copy = File(context.cacheDir, "library-backup.zip")
            try {
                copy.outputStream().use { repository.writeArchive(it) }
                openForReplacing(uri).use { out -> copy.inputStream().use { it.copyTo(out) } }
                val now = System.currentTimeMillis()
                prefs.edit().putString("fingerprint", fingerprint).putLong("savedAt", now).remove("error").apply()
                _state.value = _state.value.copy(savedAt = now, saving = false, error = null)
                true
            } catch (e: Exception) {
                val gone = e is SecurityException || e is FileNotFoundException
                if (gone || force) {
                    fail(if (gone) "The app can't reach the backup file any more. It may have been moved or deleted. Choose where to save again."
                         else "The last backup didn't go through (${e.message ?: e.javaClass.simpleName}).")
                } else {
                    _state.value = _state.value.copy(saving = false)
                }
                gone
            } finally {
                copy.delete()
            }
        }
    }

    fun fail(message: String) {
        prefs.edit().putString("error", message).apply()
        _state.value = _state.value.copy(saving = false, error = message)
    }

    private fun schedule() {
        val work = OneTimeWorkRequestBuilder<BackupWorker>()
            .setInitialDelay(10, TimeUnit.SECONDS) // one save for a run of edits
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, work)
    }

    /** Providers differ in how they spell "empty the file, then write": Drive refuses "wt" but takes "rwt". */
    private fun openForReplacing(uri: Uri): OutputStream {
        var refused: Exception? = null
        for (mode in listOf("wt", "rwt", "w")) {
            try {
                context.contentResolver.openOutputStream(uri, mode)?.let { return it }
            } catch (e: SecurityException) {
                throw e
            } catch (e: Exception) {
                refused = e
            }
        }
        throw refused ?: IOException("the file couldn't be opened")
    }

    private fun release() {
        target?.let {
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    it, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
        }
        prefs.edit().clear().apply()
    }

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()

    companion object {
        const val PREFS = "library_backup"
        const val SUGGESTED_NAME = "Piano Trainer library.zip"
        private const val WORK = "library-backup"
    }
}

/** Runs a scheduled backup, also when the app has been left or closed in the meantime. */
class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val backup = (applicationContext as PianoApplication).backup
        return when {
            backup.save() -> Result.success()
            runAttemptCount < 4 -> Result.retry()
            else -> {
                backup.fail("The last backups didn't go through. Tap Save now to try again.")
                Result.failure()
            }
        }
    }
}
