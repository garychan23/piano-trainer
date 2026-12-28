package com.pianotrainer.app.ui.library

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import com.pianotrainer.app.data.FolderEntity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Piano
import com.pianotrainer.input.InputState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.pianotrainer.app.PianoApplication
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pianotrainer.app.data.SongEntity
import com.pianotrainer.app.data.SongRepository
import com.pianotrainer.app.ui.theme.PianoColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    pendingImport: Uri?,
    onPendingImportHandled: () -> Unit,
    onOpenSong: (Long) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenEditor: (Long) -> Unit,
    onOpenSheet: (Long) -> Unit,
    onRecord: () -> Unit,
    vm: LibraryViewModel = viewModel(),
) {
    val songs by vm.songs.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val importing by vm.importing.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var confirmDelete by remember { mutableStateOf<SongEntity?>(null) }
    val query by vm.query.collectAsStateWithLifecycle()
    val folders by vm.folders.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val sort by vm.sort.collectAsStateWithLifecycle()
    var sortMenu by remember { mutableStateOf(false) }
    var newFolderFor by remember { mutableStateOf<SongEntity?>(null) }
    var newFolderDialog by remember { mutableStateOf(false) }
    var folderActions by remember { mutableStateOf<FolderEntity?>(null) }
    var renameFolder by remember { mutableStateOf<FolderEntity?>(null) }
    var moveSong by remember { mutableStateOf<SongEntity?>(null) }
    val app = LocalContext.current.applicationContext as PianoApplication
    val backup by app.backup.state.collectAsStateWithLifecycle()
    var crashReport by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        crashReport = withContext(Dispatchers.IO) { app.crashFile.takeIf { it.exists() }?.readText() }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        vm.import(uris)
    }

    LaunchedEffect(pendingImport) {
        if (pendingImport != null) {
            vm.import(listOf(pendingImport))
            onPendingImportHandled()
        }
    }
    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it); vm.messageShown() }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Piano Trainer", fontWeight = FontWeight.Bold) },
                actions = {
                    Box {
                        IconButton(onClick = { sortMenu = true }) { Icon(Icons.AutoMirrored.Filled.Sort, "Sort") }
                        DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                            LibrarySort.entries.forEach { o ->
                                DropdownMenuItem(
                                    text = { Text(o.label) },
                                    leadingIcon = { if (o == sort) Icon(Icons.Default.Check, null) else Spacer(Modifier.size(24.dp)) },
                                    onClick = { vm.setSort(o); sortMenu = false },
                                )
                            }
                        }
                    }
                    val midiState by app.midi.state.collectAsStateWithLifecycle()
                    TextButton(onClick = onOpenSettings) {
                        Icon(
                            Icons.Default.Piano, null,
                            tint = when (midiState) {
                                is InputState.Connected -> PianoColors.Perfect
                                is InputState.Connecting -> PianoColors.Good
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            when (val st = midiState) {
                                is InputState.Connected -> st.name
                                is InputState.Connecting -> "Connecting…"
                                else -> "Connect piano"
                            },
                            maxLines = 1,
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ExtendedFloatingActionButton(
                    onClick = onRecord,
                    icon = { Icon(Icons.Default.FiberManualRecord, null, tint = PianoColors.HitLine) },
                    text = { Text("Record") },
                )
                ExtendedFloatingActionButton(
                    onClick = { if (importing == null) picker.launch(arrayOf("*/*")) },
                    icon = { Icon(Icons.Default.Add, null) },
                    text = { Text(if (importing != null) "Importing…" else "Import PDF / MusicXML / MIDI") },
                )
            }
        },
    ) { padding ->
        when (val list = songs) {
            null -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = query,
                onValueChange = vm::setQuery,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                placeholder = { Text("Search sheet music") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = if (query.isNotEmpty()) ({
                    IconButton(onClick = { vm.setQuery("") }) { Icon(Icons.Default.Close, "Clear search") }
                }) else null,
                singleLine = true,
                shape = RoundedCornerShape(28.dp),
            )
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 164.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (query.isBlank()) item {
                    FolderBar(
                        folders = folders, filter = filter,
                        onPick = vm::setFilter,
                        onLongPress = { folderActions = it },
                        onNew = { newFolderDialog = true },
                    )
                }
                if (sort == LibrarySort.CUSTOM) item {
                    Text("My order: use the arrows on each song to move it.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                backup.error?.let { problem ->
                    item {
                        Card(
                            Modifier.fillMaxWidth().clickable(onClick = onOpenSettings),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        ) { Text("Library backup: $problem", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium) }
                    }
                }
                importing?.let { status ->
                    item {
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                                Text(status, style = MaterialTheme.typography.bodyMedium)
                                Spacer(Modifier.padding(top = 8.dp))
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
                if (list.isEmpty()) item {
                    Text(
                        if (query.isNotBlank()) "No sheet music matches \"${query.trim()}\"."
                        else if (filter is FolderFilter.In) "This folder is empty. Use a song's ⋮ menu to move it here, or import while the folder is open."
                        else "Setting up your library…",
                        Modifier.padding(16.dp),
                    )
                }
                itemsIndexed(list, key = { _, it -> it.id }) { index, song ->
                    SongCard(
                        song,
                        folderName = folders.firstOrNull { it.id == song.folderId }?.name?.takeIf { filter == FolderFilter.All },
                        onClick = { if (song.format == SongRepository.FORMAT_RECORDING) onOpenSheet(song.id) else onOpenSong(song.id) },
                        onDelete = { confirmDelete = song },
                        onEdit = if (song.format == SongRepository.FORMAT_OMR) ({ onOpenEditor(song.id) }) else null,
                        onMoveToFolder = { moveSong = song },
                        onUp = if (sort == LibrarySort.CUSTOM && index > 0) ({ vm.move(song, -1) }) else null,
                        onDown = if (sort == LibrarySort.CUSTOM && index < list.lastIndex) ({ vm.move(song, 1) }) else null,
                        showOrderArrows = sort == LibrarySort.CUSTOM,
                    )
                }
            }
            }
        }
    }

    crashReport?.let { report ->
        val clipboard = LocalClipboardManager.current
        val dismiss = { app.crashFile.delete(); crashReport = null }
        AlertDialog(
            onDismissRequest = { dismiss() },
            title = { Text("The app closed unexpectedly last time") },
            text = {
                Column {
                    Text("Copy this report and paste it to Claude so the problem can be fixed.")
                    Spacer(Modifier.padding(top = 8.dp))
                    Text(
                        report.take(1500), fontFamily = FontFamily.Monospace, fontSize = 10.sp,
                        modifier = Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
                    )
                }
            },
            confirmButton = { TextButton(onClick = { clipboard.setText(AnnotatedString(report)); dismiss() }) { Text("Copy report") } },
            dismissButton = { TextButton(onClick = { dismiss() }) { Text("Dismiss") } },
        )
    }

    if (newFolderDialog || newFolderFor != null) {
        NameDialog("New folder", "", onDismiss = { newFolderDialog = false; newFolderFor = null }) { name ->
            vm.createFolder(name, newFolderFor)
            newFolderDialog = false; newFolderFor = null
        }
    }
    renameFolder?.let { f ->
        NameDialog("Rename folder", f.name, onDismiss = { renameFolder = null }) { name -> vm.renameFolder(f.id, name); renameFolder = null }
    }
    folderActions?.let { f ->
        AlertDialog(
            onDismissRequest = { folderActions = null },
            title = { Text(f.name) },
            text = { Text("Deleting a folder keeps its songs in your library.") },
            confirmButton = { TextButton(onClick = { renameFolder = f; folderActions = null }) { Text("Rename") } },
            dismissButton = { TextButton(onClick = { vm.deleteFolder(f.id); folderActions = null }) { Text("Delete folder") } },
        )
    }
    moveSong?.let { song ->
        AlertDialog(
            onDismissRequest = { moveSong = null },
            title = { Text("Move “${song.title}” to") },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    val pick = { id: Long? -> vm.moveToFolder(song, id); moveSong = null }
                    TextButton(onClick = { pick(null) }) { Text(if (song.folderId == null) "✓ No folder" else "No folder") }
                    folders.forEach { f ->
                        TextButton(onClick = { pick(f.id) }) { Text(if (song.folderId == f.id) "✓ ${f.name}" else f.name) }
                    }
                    TextButton(onClick = { newFolderFor = song; moveSong = null }) { Text("+ New folder…") }
                }
            },
            confirmButton = { TextButton(onClick = { moveSong = null }) { Text("Cancel") } },
        )
    }

    confirmDelete?.let { song ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Remove “${song.title}”?") },
            text = { Text("This removes the song and its progress from the app. The original file isn't touched.") },
            confirmButton = { TextButton(onClick = { vm.delete(song); confirmDelete = null }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SongCard(
    song: SongEntity,
    folderName: String?,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    onEdit: (() -> Unit)?,
    onMoveToFolder: () -> Unit,
    onUp: (() -> Unit)?,
    onDown: (() -> Unit)?,
    showOrderArrows: Boolean,
) {
    var menu by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (showOrderArrows) {
                Column {
                    IconButton(onClick = { onUp?.invoke() }, enabled = onUp != null, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.KeyboardArrowUp, "Move up") }
                    IconButton(onClick = { onDown?.invoke() }, enabled = onDown != null, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.KeyboardArrowDown, "Move down") }
                }
                Spacer(Modifier.width(6.dp))
            } else {
                Icon(Icons.Default.MusicNote, null, tint = if (song.bundled) PianoColors.LeftHand else PianoColors.RightHand, modifier = Modifier.size(32.dp))
                Spacer(Modifier.width(14.dp))
            }
            Column(Modifier.weight(1f)) {
                // The whole name, wrapped over as many lines as it needs.
                Text(song.title, style = MaterialTheme.typography.titleMedium)
                val details = listOfNotNull(
                    song.composer,
                    "${song.measureCount} bars",
                    formatDuration(song.durationMs),
                    when {
                        song.bundled -> "Built-in"
                        song.format == SongRepository.FORMAT_OMR -> "From PDF"
                        song.format == SongRepository.FORMAT_RECORDING -> "Recorded"
                        else -> song.format.lowercase().replaceFirstChar { it.uppercase() }
                    },
                    folderName?.let { "📁 $it" },
                ).joinToString(" · ")
                Text(details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (song.progress > 0f) {
                    Spacer(Modifier.padding(top = 6.dp))
                    LinearProgressIndicator(progress = { song.progress }, modifier = Modifier.fillMaxWidth())
                }
                song.bestScore?.let { Text("Best: $it%", style = MaterialTheme.typography.labelMedium) }
                if (onEdit != null && song.reviewCount > 0) {
                    Text(
                        "${song.reviewCount} bar${if (song.reviewCount == 1) "" else "s"} to check",
                        style = MaterialTheme.typography.labelMedium, color = PianoColors.Good,
                    )
                }
            }
            if (onEdit != null) {
                TextButton(onClick = onEdit) {
                    Icon(Icons.Default.Edit, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (song.reviewCount > 0) "Check" else "Edit")
                }
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Move to folder…") }, leadingIcon = { Icon(Icons.Default.Folder, null) },
                        onClick = { menu = false; onMoveToFolder() })
                    if (!song.bundled) DropdownMenuItem(text = { Text("Remove from library") }, leadingIcon = { Icon(Icons.Default.Delete, null) },
                        onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}

/** "All songs", one chip per folder (long-press to rename or delete), and "+ Folder". */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun FolderBar(
    folders: List<FolderEntity>,
    filter: FolderFilter,
    onPick: (FolderFilter) -> Unit,
    onLongPress: (FolderEntity) -> Unit,
    onNew: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FolderChip("All songs", filter == FolderFilter.All, onClick = { onPick(FolderFilter.All) }, onLongClick = null)
        folders.forEach { f ->
            FolderChip("📁 ${f.name}", filter == FolderFilter.In(f.id), onClick = { onPick(FolderFilter.In(f.id)) }, onLongClick = { onLongPress(f) })
        }
        FolderChip("+ Folder", false, onClick = onNew, onLongClick = null)
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun FolderChip(label: String, selected: Boolean, onClick: () -> Unit, onLongClick: (() -> Unit)?) {
    val bg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Box(
        Modifier.background(bg, RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) { Text(label, color = fg, style = MaterialTheme.typography.labelLarge) }
}

@Composable
private fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it.take(60) }, singleLine = true, label = { Text("Name") }) },
        confirmButton = { TextButton(onClick = { onDone(text) }, enabled = text.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}
