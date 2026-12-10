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

    private val _importing = MutableStateFlow(false)
    val importing: StateFlow<Boolean> = _importing.asStateFlow()

    fun import(uri: Uri, onImported: (Long) -> Unit = {}) {
        viewModelScope.launch {
            _importing.value = true
            try {
                val id = repo.import(uri)
                _message.value = "Song imported"
                onImported(id)
            } catch (e: Exception) {
                _message.value = e.message ?: "Import failed"
            } finally {
                _importing.value = false
            }
        }
    }

    fun delete(song: SongEntity) {
        viewModelScope.launch { repo.delete(song) }
    }

    fun messageShown() { _message.value = null }
}
