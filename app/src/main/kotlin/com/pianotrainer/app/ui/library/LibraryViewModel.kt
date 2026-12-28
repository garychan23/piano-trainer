package com.pianotrainer.app.ui.library

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pianotrainer.app.PianoApplication
import com.pianotrainer.app.data.FolderEntity
import com.pianotrainer.app.data.SongEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class LibrarySort(val label: String) {
    RECENT("Recently played"),
    TITLE("Title A–Z"),
    ADDED("Recently added"),
    CUSTOM("My order"),
}

/** Which songs the library shows: everything, or one folder. */
sealed interface FolderFilter {
    data object All : FolderFilter
    data class In(val id: Long) : FolderFilter
}

class LibraryViewModel(app: Application) : AndroidViewModel(app) {
    private val pianoApp = app as PianoApplication
    private val repo = pianoApp.repository

    fun canEdit(song: SongEntity) = repo.canEdit(song)

    val folders: StateFlow<List<FolderEntity>> = repo.folders.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _filter = MutableStateFlow<FolderFilter>(FolderFilter.All)
    val filter: StateFlow<FolderFilter> = _filter.asStateFlow()

    val sort: StateFlow<LibrarySort> = MutableStateFlow(LibrarySort.RECENT).also { flow ->
        viewModelScope.launch {
            pianoApp.settings.settings.collect { s ->
                flow.value = runCatching { LibrarySort.valueOf(s.librarySort) }.getOrDefault(LibrarySort.RECENT)
            }
        }
    }

    private val _query = MutableStateFlow("")
    /** Search text; while it isn't blank the whole library is searched, whatever folder is open. */
    val query: StateFlow<String> = _query.asStateFlow()

    /** Songs to show, filtered by search or folder and sorted. Null while loading. */
    val songs: StateFlow<List<SongEntity>?> = combine(repo.songs, _filter, sort, _query) { all, f, order, q ->
        val words = q.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val shown = when {
            words.isNotEmpty() -> all.filter { song ->
                val text = (song.title + " " + (song.composer ?: "")).lowercase()
                words.all { it in text }
            }
            f is FolderFilter.In -> all.filter { it.folderId == f.id }
            else -> all
        }
        when (order) {
            LibrarySort.RECENT -> shown.sortedWith(compareBy<SongEntity> { it.bundled }.thenByDescending { it.lastPlayedAt ?: it.addedAt })
            LibrarySort.TITLE -> shown.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
            LibrarySort.ADDED -> shown.sortedByDescending { it.addedAt }
            LibrarySort.CUSTOM -> shown.sortedWith(compareBy<SongEntity> { it.sortOrder }.thenBy { it.id })
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /** Status line while an import runs (a PDF conversion can take a minute), or null. */
    private val _importing = MutableStateFlow<String?>(null)
    val importing: StateFlow<String?> = _importing.asStateFlow()

    fun setFilter(f: FolderFilter) { _filter.value = f; _query.value = "" }

    fun setQuery(q: String) { _query.value = q }

    fun setSort(s: LibrarySort) = pianoApp.settings.update { it.copy(librarySort = s.name) }

    /** Moves a song one place up or down in "My order" (within what's on screen). */
    fun move(song: SongEntity, delta: Int) {
        val list = songs.value ?: return
        val i = list.indexOfFirst { it.id == song.id }
        val j = i + delta
        if (i < 0 || j !in list.indices) return
        val ids = list.map { it.id }.toMutableList()
        ids.add(j, ids.removeAt(i))
        // Keep songs outside this folder where they were: renumber the whole library around the moved ones.
        viewModelScope.launch {
            val everything = repo.songs.first().sortedWith(compareBy<SongEntity> { it.sortOrder }.thenBy { it.id }).map { it.id }
            val visible = ids.toSet()
            val slots = everything.withIndex().filter { it.value in visible }.map { it.index }
            val merged = everything.toMutableList()
            slots.forEachIndexed { k, slot -> merged[slot] = ids[k] }
            repo.saveOrder(merged)
        }
    }

    fun createFolder(name: String, thenFile: SongEntity? = null) {
        viewModelScope.launch {
            val id = repo.createFolder(name)
            thenFile?.let { repo.moveToFolder(it.id, id) }
            if (thenFile == null) _filter.value = FolderFilter.In(id)
        }
    }

    fun renameFolder(id: Long, name: String) { viewModelScope.launch { repo.renameFolder(id, name) } }

    fun deleteFolder(id: Long) {
        viewModelScope.launch {
            repo.deleteFolder(id)
            if (_filter.value == FolderFilter.In(id)) _filter.value = FolderFilter.All
        }
    }

    fun moveToFolder(song: SongEntity, folderId: Long?) { viewModelScope.launch { repo.moveToFolder(song.id, folderId) } }

    fun import(uris: List<Uri>) {
        if (uris.isEmpty() || _importing.value != null) return
        viewModelScope.launch {
            _importing.value = "Importing…"
            var added = 0
            val errors = mutableListOf<String>()
            for (uri in uris) {
                try {
                    val ids = repo.import(uri) { _importing.value = it }
                    added += ids.size
                    // Importing while a folder is open files the new songs there, except restored ones that have their own.
                    (filter.value as? FolderFilter.In)?.let { f ->
                        ids.forEach { if (repo.get(it)?.folderId == null) repo.moveToFolder(it, f.id) }
                    }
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
