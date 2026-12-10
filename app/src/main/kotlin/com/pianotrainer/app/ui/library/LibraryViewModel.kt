package com.pianotrainer.app.ui.library

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pianotrainer.app.PianoApplication
import com.pianotrainer.app.data.SongEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class LibraryViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = (app as PianoApplication).repository

    val songs: StateFlow<List<SongEntity>?> = repo.songs.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** Status line while an import runs (a PDF conversion can take a minute), or null. */
    private val _importing = MutableStateFlow<String?>(null)
    val importing: StateFlow<String?> = _importing.asStateFlow()

    fun import(uris: List<Uri>) {
        if (uris.isEmpty() || _importing.value != null) return
        viewModelScope.launch {
            _importing.value = "Importing…"
            var added = 0
            val errors = mutableListOf<String>()
            for (uri in uris) {
                try {
                    added += repo.import(uri) { _importing.value = it }.size
                } catch (e: Exception) {
                    errors += e.message ?: "Import failed"
                }
            }
            _importing.value = null
            _message.value = when {
                errors.isNotEmpty() && added == 0 -> errors.first()
                errors.isNotEmpty() -> "Added $added song${if (added == 1) "" else "s"}. ${errors.size} failed: ${errors.first()}"
                added == 0 -> "Those songs are already in your library"
                else -> "Added $added song${if (added == 1) "" else "s"}"
            }
        }
    }

    fun delete(song: SongEntity) {
        viewModelScope.launch { repo.delete(song) }
    }

    fun messageShown() { _message.value = null }
}
