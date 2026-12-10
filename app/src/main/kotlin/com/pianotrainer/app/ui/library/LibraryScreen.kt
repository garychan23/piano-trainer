package com.pianotrainer.app.ui.library

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
    vm: LibraryViewModel = viewModel(),
) {
    val songs by vm.songs.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val importing by vm.importing.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var confirmDelete by remember { mutableStateOf<SongEntity?>(null) }
    val app = LocalContext.current.applicationContext as PianoApplication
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
            ExtendedFloatingActionButton(
                onClick = { if (importing == null) picker.launch(arrayOf("*/*")) },
                icon = { Icon(Icons.Default.Add, null) },
                text = { Text(if (importing != null) "Importing…" else "Import PDF / MusicXML / MIDI") },
            )
        },
    ) { padding ->
        when (val list = songs) {
            null -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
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
                if (list.isEmpty()) item { Text("Setting up your library…", Modifier.padding(16.dp)) }
                items(list, key = { it.id }) { song ->
                    SongCard(
                        song,
                        onClick = { onOpenSong(song.id) },
                        onDelete = { confirmDelete = song },
                        onEdit = if (song.format == SongRepository.FORMAT_OMR) ({ onOpenEditor(song.id) }) else null,
                    )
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
private fun SongCard(song: SongEntity, onClick: () -> Unit, onDelete: () -> Unit, onEdit: (() -> Unit)?) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.MusicNote, null, tint = if (song.bundled) PianoColors.LeftHand else PianoColors.RightHand, modifier = Modifier.size(32.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(song.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val details = listOfNotNull(
                    song.composer,
                    "${song.measureCount} bars",
                    formatDuration(song.durationMs),
                    when {
                        song.bundled -> "Built-in"
                        song.format == SongRepository.FORMAT_OMR -> "From PDF"
                        else -> song.format.lowercase().replaceFirstChar { it.uppercase() }
                    },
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
            if (!song.bundled) IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, "Remove") }
        }
    }
}

private fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}
