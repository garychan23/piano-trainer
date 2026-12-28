package com.pianotrainer.midi

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiInputPort
import android.media.midi.MidiManager
import android.media.midi.MidiOutputPort
import android.media.midi.MidiReceiver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.pianotrainer.input.InputKind
import com.pianotrainer.input.InputState
import com.pianotrainer.input.MidiByteParser
import com.pianotrainer.input.NoteEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicIntegerArray

/** A Bluetooth LE MIDI device found by scanning. */
data class FoundDevice(val address: String, val name: String, val rssi: Int)

/** A USB (or other non-Bluetooth) MIDI device the system already knows about. */
data class UsbMidiDevice(val id: Int, val name: String, internal val info: MidiDeviceInfo)

data class RememberedDevice(val address: String, val name: String)

/**
 * Owns the MIDI connection to the piano: BLE scanning, opening Bluetooth or USB MIDI
 * devices, remembering the piano, reconnecting automatically after drop-outs, and turning
 * incoming bytes into [NoteEvent]s.
 */
class MidiConnectionManager(context: Context, private val scope: CoroutineScope) {
    private val app = context.applicationContext
    private val midi: MidiManager? = app.getSystemService(MidiManager::class.java)
    private val bluetooth = app.getSystemService(BluetoothManager::class.java)?.adapter
    private val prefs = app.getSharedPreferences("midi", Context.MODE_PRIVATE)
    private val handler = Handler(Looper.getMainLooper())

    private val _state = MutableStateFlow<InputState>(InputState.Disconnected)
    val state: StateFlow<InputState> = _state.asStateFlow()

    private val _kind = MutableStateFlow<InputKind?>(null)
    val kind: StateFlow<InputKind?> = _kind.asStateFlow()

    private val _events = MutableSharedFlow<NoteEvent>(extraBufferCapacity = 512, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Played notes, timestamped on the System.nanoTime() clock with the input offset removed. */
    val events: SharedFlow<NoteEvent> = _events.asSharedFlow()

    private val _scanResults = MutableStateFlow<List<FoundDevice>>(emptyList())
    val scanResults: StateFlow<List<FoundDevice>> = _scanResults.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val _usbDevices = MutableStateFlow<List<UsbMidiDevice>>(emptyList())
    val usbDevices: StateFlow<List<UsbMidiDevice>> = _usbDevices.asStateFlow()

    /** Calibrated MIDI input delay in ms, subtracted from every event's timestamp. */
    @Volatile var inputOffsetMs: Double = 0.0

    private var device: MidiDevice? = null
    private var port: MidiOutputPort? = null
    /** Port for sending to the piano (the device's *input* port), if it has one. */
    @Volatile private var toPiano: MidiInputPort? = null

    private val _canSend = MutableStateFlow(false)
    /** True when the connected piano accepts MIDI from the phone (so songs can play through it). */
    val canSendToPiano: StateFlow<Boolean> = _canSend.asStateFlow()
    private var connectedInfoId: Int? = null
    private var wantConnected = false
    private var reconnectJob: Job? = null
    private var scanStopJob: Job? = null

    /** A Bluetooth connection being made. Only the latest one counts; what an older one opens is closed again. */
    private class Opening(val since: Long = SystemClock.elapsedRealtime())
    private var opening: Opening? = null

    val isMidiSupported: Boolean get() = midi != null
    val isBluetoothOn: Boolean get() = bluetooth?.isEnabled == true

    val remembered: RememberedDevice?
        get() {
            val a = prefs.getString("address", null) ?: return null
            return RememberedDevice(a, prefs.getString("name", null) ?: "Piano")
        }

    /** Keys the player is holding down on the piano right now (1 = down). */
    private val held = AtomicIntegerArray(128)

    fun isKeyHeld(pitch: Int): Boolean = pitch in 0..127 && held.get(pitch) == 1

    private val receiver = object : MidiReceiver() {
        private val parser = MidiByteParser { ev ->
            when (ev) {
                is NoteEvent.On -> held.set(ev.pitch, 1)
                is NoteEvent.Off -> held.set(ev.pitch, 0)
                is NoteEvent.Sustain -> {}
            }
            _events.tryEmit(ev)
        }
        override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) {
            // Android stamps MIDI data on the System.nanoTime() clock; 0 means "now".
            val t = (if (timestamp > 0) timestamp else System.nanoTime()) - (inputOffsetMs * 1e6).toLong()
            parser.feed(msg, offset, count, t)
        }
    }

    private val deviceCallback = object : MidiManager.DeviceCallback() {
        override fun onDeviceAdded(info: MidiDeviceInfo) {
            refreshUsbDevices()
            // Plugging in a USB piano connects it straight away if nothing else is connected.
            if (info.type == MidiDeviceInfo.TYPE_USB && device == null && info.outputPortCount > 0) connect(info, InputKind.MIDI_USB)
        }

        override fun onDeviceRemoved(info: MidiDeviceInfo) {
            refreshUsbDevices()
            if (info.id == connectedInfoId) onConnectionLost("${deviceName(info)} disconnected")
        }
    }

    init {
        midi?.let {
            @Suppress("DEPRECATION")
            it.registerDeviceCallback(deviceCallback, handler)
            refreshUsbDevices()
        }
    }

    // ------------------------------------------------------------------ permissions

    fun requiredPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    fun hasPermissions(): Boolean = requiredPermissions().all {
        ContextCompat.checkSelfPermission(app, it) == PackageManager.PERMISSION_GRANTED
    }

    // ------------------------------------------------------------------ scanning

    private val scanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val name = result.scanRecord?.deviceName ?: runCatching { result.device.name }.getOrNull() ?: "Unnamed MIDI device"
            val found = FoundDevice(result.device.address, name, result.rssi)
            _scanResults.value = (_scanResults.value.filter { it.address != found.address } + found).sortedByDescending { it.rssi }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.w(TAG, "BLE scan failed: $errorCode")
            _scanning.value = false
        }
    }

    @SuppressLint("MissingPermission")
    fun startScan() {
        val scanner = bluetooth?.bluetoothLeScanner ?: return
        if (!hasPermissions() || _scanning.value) return
        _scanResults.value = emptyList()
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(BLE_MIDI_SERVICE)).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(listOf(filter), settings, scanCallback)
        _scanning.value = true
        scanStopJob?.cancel()
        scanStopJob = scope.launch { delay(15_000); stopScan() }
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        if (!_scanning.value) return
        runCatching { bluetooth?.bluetoothLeScanner?.stopScan(scanCallback) }
        _scanning.value = false
    }

    // ------------------------------------------------------------------ connecting

    /** Connect to a Bluetooth MIDI device and remember it for next time. */
    fun connectBluetooth(address: String, name: String) {
        stopScan()
        prefs.edit().putString("address", address).putString("name", name).apply()
        wantConnected = true
        openBluetooth(address, name)
    }

    fun connectUsb(dev: UsbMidiDevice) {
        wantConnected = true
        connect(dev.info, InputKind.MIDI_USB)
    }

    /** Called on app start and when the game screen opens: reconnect to whatever we used last. */
    fun autoConnect() {
        if (device != null || midi == null) return
        _usbDevices.value.firstOrNull()?.let { connect(it.info, InputKind.MIDI_USB); return }
        val r = remembered ?: return
        if (!hasPermissions() || !isBluetoothOn) return
        wantConnected = true
        openBluetooth(r.address, r.name)
    }

    fun disconnect(forget: Boolean = false) {
        wantConnected = false
        reconnectJob?.cancel()
        closeDevice()
        if (forget) prefs.edit().clear().apply()
        _state.value = InputState.Disconnected
        _kind.value = null
    }

    @SuppressLint("MissingPermission")
    private fun openBluetooth(address: String, name: String) {
        val mm = midi ?: return
        val bt = bluetooth ?: run { _state.value = InputState.Failed("This phone has no Bluetooth"); return }
        if (!hasPermissions()) { _state.value = InputState.Failed("Bluetooth permission needed"); return }
        if (!bt.isEnabled) { _state.value = InputState.Failed("Bluetooth is off"); scheduleReconnect(); return }
        closeDevice()
        _state.value = InputState.Connecting(name)
        val btDevice = runCatching { bt.getRemoteDevice(address) }.getOrNull()
            ?: run { _state.value = InputState.Failed("Unknown device"); return }
        val mine = Opening()
        opening = mine
        openBluetooth(mm, btDevice, name, mine, triesLeft = 6)
    }

    private fun openBluetooth(mm: MidiManager, btDevice: BluetoothDevice, name: String, mine: Opening, triesLeft: Int, early: MidiDevice? = null) {
        mm.openBluetoothDevice(btDevice, { d ->
            when {
                opening !== mine -> runCatching { d?.close() }
                d == null -> onConnectionLost("Couldn't reach $name")
                // Android can hand over the piano before it knows its ports: then its info is null and no
                // port can be opened yet. Holding on to it keeps the link up while asking again.
                infoOf(d) == null && triesLeft > 0 -> handler.postDelayed({
                    if (opening === mine) openBluetooth(mm, btDevice, name, mine, triesLeft - 1, d) else runCatching { d.close() }
                }, 500)
                else -> attach(d, name, InputKind.MIDI_BLUETOOTH)
            }
            runCatching { early?.close() }
        }, handler)
    }

    /** The device's description. Declared as always there, but null when Android isn't ready with it. */
    @Suppress("USELESS_ELVIS")
    private fun infoOf(d: MidiDevice): MidiDeviceInfo? = d.info ?: null

    private fun connect(info: MidiDeviceInfo, kind: InputKind) {
        val mm = midi ?: return
        closeDevice()
        val name = deviceName(info)
        _state.value = InputState.Connecting(name)
        mm.openDevice(info, { d -> if (d == null) onConnectionLost("Couldn't open $name") else attach(d, name, kind) }, handler)
    }

    private fun attach(d: MidiDevice, name: String, kind: InputKind) {
        opening = null
        val info = infoOf(d)
        // The device's *output* port carries what the piano plays. Opening one can fail inside Android.
        val p = runCatching { (0 until (info?.outputPortCount ?: 0)).firstNotNullOfOrNull { d.openOutputPort(it) } }.getOrNull()
        if (info == null || p == null) {
            runCatching { d.close() }
            onConnectionLost(if (info == null) "$name isn't ready yet" else "$name has no MIDI output")
            return
        }
        p.connect(receiver)
        device = d
        port = p
        toPiano = if (info.inputPortCount > 0) runCatching { d.openInputPort(0) }.getOrNull() else null
        _canSend.value = toPiano != null
        connectedInfoId = info.id
        reconnectJob?.cancel()
        _kind.value = kind
        _state.value = InputState.Connected(name)
        Log.i(TAG, "Connected to $name ($kind)")
    }

    private fun onConnectionLost(reason: String) {
        closeDevice()
        _kind.value = null
        _state.value = InputState.Failed(reason)
        scheduleReconnect()
    }

    /** Keep retrying the remembered piano with growing gaps (2 s, 4 s, ... up to 30 s). */
    private fun scheduleReconnect() {
        if (!wantConnected) return
        val r = remembered ?: return
        if (reconnectJob?.isActive == true) return
        reconnectJob = scope.launch {
            var wait = 2_000L
            while (wantConnected && device == null) {
                delay(wait)
                if (device != null || !wantConnected) break
                handler.post {
                    // Connecting can take longer than the gap between tries; give it time to finish.
                    val busy = opening?.let { SystemClock.elapsedRealtime() - it.since < 20_000 } == true
                    if (device == null && wantConnected && !busy) openBluetooth(r.address, r.name)
                }
                wait = (wait * 2).coerceAtMost(30_000L)
            }
        }
    }

    /** Press or release a key on the piano, on MIDI [channel] 1..16. */
    fun sendNote(channel: Int, on: Boolean, pitch: Int, velocity: Int): Boolean = sendToPiano(
        byteArrayOf(((if (on) 0x90 else 0x80) or (channel - 1)).toByte(), pitch.toByte(), velocity.toByte()),
    )

    /** Send raw MIDI bytes to the piano now. Returns false if no piano is connected. */
    fun sendToPiano(bytes: ByteArray, offset: Int = 0, count: Int = bytes.size): Boolean {
        val p = toPiano ?: return false
        return runCatching { p.send(bytes, offset, count) }.isSuccess
    }

    /** All Notes Off + Sustain Off on every channel. Also lifts the player's own pedal, so not for a simple pause. */
    fun silencePiano() {
        val msg = ByteArray(16 * 6)
        for (ch in 0 until 16) {
            val i = ch * 6
            msg[i] = (0xB0 or ch).toByte(); msg[i + 1] = 123; msg[i + 2] = 0
            msg[i + 3] = (0xB0 or ch).toByte(); msg[i + 4] = 64; msg[i + 5] = 0
        }
        sendToPiano(msg)
    }

    private fun closeDevice() {
        opening = null
        runCatching { toPiano?.close() }
        toPiano = null
        _canSend.value = false
        runCatching { port?.disconnect(receiver) }
        runCatching { port?.close() }
        runCatching { device?.close() }
        for (i in 0 until held.length()) held.set(i, 0)
        port = null
        device = null
        connectedInfoId = null
    }

    private fun refreshUsbDevices() {
        val mm = midi ?: return
        val infos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            mm.getDevicesForTransport(MidiManager.TRANSPORT_MIDI_BYTE_STREAM).toList()
        } else {
            @Suppress("DEPRECATION") mm.devices.toList()
        }
        _usbDevices.value = infos.filter { it.type == MidiDeviceInfo.TYPE_USB && it.outputPortCount > 0 }
            .map { UsbMidiDevice(it.id, deviceName(it), it) }
    }

    private fun deviceName(info: MidiDeviceInfo): String =
        info.properties.getString(MidiDeviceInfo.PROPERTY_NAME)
            ?: info.properties.getString(MidiDeviceInfo.PROPERTY_PRODUCT)
            ?: "MIDI device"

    companion object {
        private const val TAG = "PianoMidi"
        /** Standard Bluetooth LE MIDI service. */
        val BLE_MIDI_SERVICE: java.util.UUID = java.util.UUID.fromString("03B80E5A-EDE8-4B33-A751-6CE34EC4C700")
    }
}
