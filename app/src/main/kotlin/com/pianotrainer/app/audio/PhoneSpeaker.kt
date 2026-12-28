package com.pianotrainer.app.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import com.pianotrainer.playback.Player

/**
 * Keeps "play on the phone" on the phone. A digital piano is often an audio device too (the FP-90X is,
 * over USB and as Bluetooth speakers), and Android then sends all sound there. While [wanted], the
 * phone's own speaker is used instead. Headphones and other speakers are left alone.
 */
class PhoneSpeaker(context: Context, private val player: Player) {
    private val audio = context.getSystemService(AudioManager::class.java)

    var wanted: Boolean = false
        set(on) { field = on; update() }

    /** Name of the connected MIDI piano, to recognise its audio side. */
    var pianoName: String? = null
        set(name) { field = name; update() }

    init {
        audio.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = update()
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = update()
        }, Handler(Looper.getMainLooper()))
    }

    @Synchronized private fun update() {
        val outputs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val soundGoesToPiano = outputs.any { it.type in EXTERNAL && isPiano(it.productName?.toString().orEmpty(), pianoName) }
        val speaker = outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
        player.setOutputDevice(if (wanted && soundGoesToPiano && speaker != null) speaker.id else 0)
    }

    companion object {
        private val EXTERNAL = setOf(
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER,
        )

        /** The same instrument shows up as, for example, "FP-90X MIDI" and "FP-90X Audio". */
        internal fun isPiano(audioName: String, midiName: String?): Boolean {
            val name = audioName.lowercase()
            val model = midiName?.lowercase()?.split(' ')?.firstOrNull { it.length >= 4 && it != "midi" && it != "bluetooth" && it != "piano" }
            return "roland" in name || "fp-90" in name || (model != null && model in name)
        }
    }
}
