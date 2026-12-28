package com.pianotrainer.app.ui.settings

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.input.KeyboardType
import com.pianotrainer.app.data.AppSettings
import com.pianotrainer.app.data.ConverterClient
import com.pianotrainer.app.data.LibraryBackup
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pianotrainer.app.PianoApplication
import com.pianotrainer.app.ui.theme.PianoColors
import com.pianotrainer.input.InputState
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onCalibrate: () -> Unit) {
    val app = LocalContext.current.applicationContext as PianoApplication
    val midi = app.midi
    val state by midi.state.collectAsStateWithLifecycle()
    val scanning by midi.scanning.collectAsStateWithLifecycle()
    val found by midi.scanResults.collectAsStateWithLifecycle()
    val usb by midi.usbDevices.collectAsStateWithLifecycle()
    val settings by app.settings.settings.collectAsStateWithLifecycle()
    // Bumped after permission / Bluetooth prompts so the screen re-reads their state.
    var refresh by remember { mutableIntStateOf(0) }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refresh++
        if (midi.hasPermissions()) { if (midi.isBluetoothOn) midi.startScan() }
    }
    val enableBt = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        refresh++
        if (midi.isBluetoothOn) midi.startScan()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Piano & settings") },
                navigationIcon = { IconButton(onClick = { midi.stopScan(); onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            @Suppress("UNUSED_EXPRESSION") refresh

            // ---------------- Connection
            Text("Piano connection", style = MaterialTheme.typography.titleMedium)
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val (label, color) = when (val st = state) {
                        is InputState.Connected -> "Connected to ${st.name}" to PianoColors.Perfect
                        is InputState.Connecting -> "Connecting to ${st.name}…" to PianoColors.Good
                        is InputState.Failed -> st.reason + (midi.remembered?.let { " · retrying ${it.name}" } ?: "") to PianoColors.Miss
                        InputState.Disconnected -> "Not connected" to MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Text(label, color = color, fontWeight = FontWeight.SemiBold)
                    midi.remembered?.let { r ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Remembered: ${r.name}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            if (state !is InputState.Connected) TextButton(onClick = { midi.connectBluetooth(r.address, r.name) }) { Text("Reconnect") }
                            TextButton(onClick = { midi.disconnect(forget = true) }) { Text("Forget") }
                        }
                    }
                    if (!midi.isMidiSupported) Text("This phone doesn't support MIDI.", color = PianoColors.Miss)
                }
            }

            when {
                !midi.hasPermissions() -> {
                    Text("To find your FP-90X over Bluetooth, allow access to nearby devices.", style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = { permissionLauncher.launch(midi.requiredPermissions()) }) { Text("Allow Bluetooth access") }
                }
                !midi.isBluetoothOn -> {
                    Text("Bluetooth is off.", style = MaterialTheme.typography.bodyMedium)
                    @Suppress("MissingPermission")
                    Button(onClick = { enableBt.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }) { Text("Turn on Bluetooth") }
                }
                else -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = { if (scanning) midi.stopScan() else midi.startScan() }) { Text(if (scanning) "Stop searching" else "Search for pianos") }
                        if (scanning) { Spacer(Modifier.width(12.dp)); CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
                    }
                    Text(
                        "On the FP-90X, turn Bluetooth on (press the Bluetooth button) and keep the piano close. " +
                            "Connect here in the app, not in Android's Bluetooth settings.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    found.forEach { d ->
                        DeviceRow(Icons.Default.Bluetooth, d.name, "Signal ${d.rssi} dBm") { midi.connectBluetooth(d.address, d.name) }
                    }
                    if (!scanning && found.isEmpty()) Text("No Bluetooth MIDI devices found yet.", style = MaterialTheme.typography.bodySmall)
                }
            }
            usb.forEach { d -> DeviceRow(Icons.Default.Usb, d.name, "USB MIDI") { midi.connectUsb(d) } }
            if (state is InputState.Connected) OutlinedButton(onClick = { midi.disconnect() }) { Text("Disconnect") }

            HorizontalDivider()

            // ---------------- Songs through the piano
            Text("Songs through the piano", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("When a piano is connected, it plays the songs instead of the phone.", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.width(12.dp))
                Switch(checked = settings.soundOnPiano, onCheckedChange = { on -> app.settings.update { it.copy(soundOnPiano = on) } })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = settings.pianoChannel == AppSettings.FP90X_CHANNEL,
                    onClick = { app.settings.update { it.copy(pianoChannel = AppSettings.FP90X_CHANNEL) } },
                    label = { Text("Sound set on the piano") },
                )
                FilterChip(
                    selected = settings.pianoChannel == 1,
                    onClick = { app.settings.update { it.copy(pianoChannel = 1) } },
                    label = { Text("Basic piano") },
                )
            }
            Text(
                "\"Sound set on the piano\" uses whatever tone is selected on the FP-90X (MIDI channel 4). " +
                    "\"Basic piano\" uses channel 1, which suits most other pianos.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val canSend by midi.canSendToPiano.collectAsStateWithLifecycle()
            var testing by remember { mutableStateOf(false) }
            OutlinedButton(enabled = canSend && !testing, onClick = {
                testing = true
                val channel = settings.pianoChannel
                app.appScope.launch { // app scope, so the notes are released even if you leave this screen
                    val chord = listOf(60, 64, 67)
                    chord.forEach { midi.sendNote(channel, true, it, 80); delay(250) }
                    delay(700)
                    chord.forEach { midi.sendNote(channel, false, it, 0) }
                    testing = false
                }
            }) { Text(if (canSend) "Play a test chord on the piano" else "Connect a piano to test") }

            HorizontalDivider()

            // ---------------- Calibration
            Text("Latency calibration", style = MaterialTheme.typography.titleMedium)
            Text(
                "Sound delay adjustment: ${settings.outputLatencyAdjustMs.roundToInt()} ms · " +
                    "Piano input delay: ${if (settings.midiCalibrated) "${settings.midiOffsetMs.roundToInt()} ms" else "not measured"}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Button(onClick = onCalibrate) { Text("Calibrate") }

            HorizontalDivider()

            // ---------------- Scoring
            Text("Timing windows", style = MaterialTheme.typography.titleMedium)
            Text("Perfect: ±${settings.perfectMs.roundToInt()} ms")
            Slider(
                value = settings.perfectMs.toFloat(), valueRange = 20f..100f, steps = 15,
                onValueChange = { v -> app.settings.update { it.copy(perfectMs = v.toDouble(), goodMs = maxOf(it.goodMs, v.toDouble())) } },
            )
            Text("Good: ±${settings.goodMs.roundToInt()} ms")
            Slider(
                value = settings.goodMs.toFloat(), valueRange = 50f..250f, steps = 39,
                onValueChange = { v -> app.settings.update { it.copy(goodMs = v.toDouble(), perfectMs = minOf(it.perfectMs, v.toDouble())) } },
            )
            TextButton(onClick = { app.settings.update { it.copy(perfectMs = 50.0, goodMs = 100.0) } }) { Text("Reset to 50 / 100 ms") }

            HorizontalDivider()

            // ---------------- Library backup
            BackupSection(app.backup)

            HorizontalDivider()

            // ---------------- PDF converter
            ConverterSection(settings.converterAddress) { addr -> app.settings.update { it.copy(converterAddress = addr) } }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun DeviceRow(icon: androidx.compose.ui.graphics.vector.ImageVector, name: String, detail: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(name, fontWeight = FontWeight.SemiBold)
                Text(detail, style = MaterialTheme.typography.bodySmall)
            }
            Text("Connect", color = PianoColors.RightHand)
        }
    }
}

@Composable
private fun BackupSection(backup: LibraryBackup) {
    val state by backup.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        uri?.let(backup::use)
    }
    Text("Library backup", style = MaterialTheme.typography.titleMedium)
    Text(
        "Your songs are stored on this phone. Keep a second copy in one file, on the phone or in Google Drive: " +
            "sheet music with your corrections, recordings, folders and scores. It updates itself after every change.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    state.fileName?.let { name ->
        Text(listOfNotNull(name, state.place).joinToString(" · "), fontWeight = FontWeight.SemiBold)
        state.savedAt?.let {
            Text("Last saved ${DateUtils.formatDateTime(LocalContext.current, it, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)}",
                style = MaterialTheme.typography.bodySmall)
        }
    }
    state.error?.let { Text(it, color = PianoColors.Miss, style = MaterialTheme.typography.bodySmall) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.fileName == null) {
            Button(onClick = { picker.launch(LibraryBackup.SUGGESTED_NAME) }) { Text("Choose where to save") }
        } else {
            Button(enabled = !state.saving, onClick = backup::saveNow) { Text("Save now") }
            TextButton(enabled = !state.saving, onClick = { picker.launch(LibraryBackup.SUGGESTED_NAME) }) { Text("Change") }
            TextButton(enabled = !state.saving, onClick = backup::stop) { Text("Turn off") }
        }
        if (state.saving) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
    }
    Text(
        "To get everything back, for example on a new phone, open the backup file with the Import button in the library.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun ConverterSection(saved: String, onSave: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var text by rememberSaveable(saved) { mutableStateOf(saved) }
    var status by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var testing by remember { mutableStateOf(false) }
    Text("PDF converter on your PC", style = MaterialTheme.typography.titleMedium)
    Text(
        "The PC is only needed while a new PDF is being converted. After that the song is stored on this phone. " +
            "Run the converter on the PC (start-converter.bat) and type the address it shows, " +
            "like 192.168.1.20:8765. The phone must be on the same Wi-Fi.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedTextField(
        value = text, onValueChange = { text = it; status = null },
        label = { Text("PC address") }, placeholder = { Text("192.168.1.20:8765") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        modifier = Modifier.fillMaxWidth(),
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Button(enabled = !testing && text.isNotBlank(), onClick = {
            onSave(text.trim())
            testing = true
            scope.launch {
                status = try {
                    "Connected to converter ${ConverterClient.ping(text)}" to true
                } catch (e: Exception) {
                    (e.message ?: "Couldn't connect") to false
                }
                testing = false
            }
        }) { Text("Save and test") }
        if (testing) { Spacer(Modifier.width(12.dp)); CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
    }
    status?.let { (msg, ok) -> Text(msg, color = if (ok) PianoColors.Perfect else PianoColors.Miss, style = MaterialTheme.typography.bodySmall) }
}
