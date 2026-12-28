package com.pianotrainer.app.midi

import android.app.Application
import android.media.midi.MidiDevice
import android.os.Binder
import android.os.IBinder
import android.os.IInterface
import com.pianotrainer.input.InputKind
import com.pianotrainer.input.InputState
import com.pianotrainer.midi.MidiConnectionManager
import kotlinx.coroutines.MainScope
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MidiConnectionTest {
    /** A device as Android hands it over before it knows the ports: no info, and its ports can't be opened. */
    private fun unreadyDevice(): MidiDevice {
        val constructor = MidiDevice::class.java.declaredConstructors.maxBy { it.parameterCount }.apply { isAccessible = true }
        val args = constructor.parameterTypes.map { type ->
            when {
                type == IBinder::class.java -> Binder()
                IInterface::class.java.isAssignableFrom(type) -> Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, m, _ ->
                    if (m.name == "asBinder") Binder() else null
                }
                else -> null
            }
        }
        return constructor.newInstance(*args.toTypedArray()) as MidiDevice
    }

    /** Crashed up to 0.9.0 with a NullPointerException on MidiDeviceInfo.getOutputPortCount(). */
    @Test fun `a piano that isn't ready yet doesn't crash the app`() {
        val device = unreadyDevice()
        assertNull(device.info)
        val manager = MidiConnectionManager(RuntimeEnvironment.getApplication(), MainScope())
        val attach = MidiConnectionManager::class.java.getDeclaredMethod("attach", MidiDevice::class.java, String::class.java, InputKind::class.java)
        attach.isAccessible = true
        try {
            attach.invoke(manager, device, "FP-90X", InputKind.MIDI_BLUETOOTH)
        } catch (e: InvocationTargetException) {
            throw e.targetException
        }
        assertTrue(manager.state.value is InputState.Failed)
        assertFalse(manager.canSendToPiano.value)
    }
}
