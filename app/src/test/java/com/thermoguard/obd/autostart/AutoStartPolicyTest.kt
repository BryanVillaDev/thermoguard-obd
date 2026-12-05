package com.thermoguard.obd.autostart

import com.thermoguard.obd.autostart.AutoStartPolicy.OnConnect
import com.thermoguard.obd.data.preferences.AutoStartSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoStartPolicyTest {
    private val car = "AA:BB:CC:DD:EE:FF"
    private val obd = "11:22:33:44:55:66"
    private val s = AutoStartSettings(enabled = true, triggerAddress = car, obdAddress = obd, obdName = "OBDII")
    private val now = 10_000_000L

    @Test fun startsWhenTriggerConnects() {
        assertEquals(OnConnect.Start(obd, "OBDII"), AutoStartPolicy.onConnected(s, car, running = false, lastStartAt = 0, now = now))
    }

    @Test fun addressMatchIsCaseInsensitive() {
        assertTrue(AutoStartPolicy.onConnected(s, car.lowercase(), false, 0, now) is OnConnect.Start)
    }

    @Test fun ignoresOtherDevicesDisabledOrRunning() {
        assertEquals(OnConnect.Ignore, AutoStartPolicy.onConnected(s, obd, false, 0, now))
        assertEquals(OnConnect.Ignore, AutoStartPolicy.onConnected(s.copy(enabled = false), car, false, 0, now))
        assertEquals(OnConnect.Ignore, AutoStartPolicy.onConnected(s, car, running = true, lastStartAt = 0, now = now))
        assertEquals(OnConnect.Ignore, AutoStartPolicy.onConnected(s, null, false, 0, now))
    }

    @Test fun debouncesRepeatedConnects() {
        val started = now - 5_000
        assertEquals(OnConnect.Ignore, AutoStartPolicy.onConnected(s, car, false, started, now))
        assertTrue(AutoStartPolicy.onConnected(s, car, false, now - AutoStartPolicy.DEBOUNCE_MS, now) is OnConnect.Start)
    }

    @Test fun needsObdWhenNoAdapterSaved() {
        assertEquals(OnConnect.NeedsObd, AutoStartPolicy.onConnected(s.copy(obdAddress = null), car, false, 0, now))
    }

    @Test fun disconnectSchedulesOnlyForTriggerWithStopEnabled() {
        assertTrue(AutoStartPolicy.onDisconnected(s, car))
        assertFalse(AutoStartPolicy.onDisconnected(s, obd))
        assertFalse(AutoStartPolicy.onDisconnected(s.copy(stopOnDisconnect = false), car))
    }

    @Test fun stopsOnlyAfterFullGraceWhileStillDisconnected() {
        val gone = s.copy(triggerDisconnectedAt = now - AutoStartPolicy.GRACE_MS)
        assertTrue(AutoStartPolicy.shouldStopAfterGrace(gone, running = true, simulated = false, now = now))
        // Se reconecto (timestamp borrado) dentro de la gracia: el viaje sigue.
        assertFalse(AutoStartPolicy.shouldStopAfterGrace(s, true, false, now))
        // Gracia incompleta (desconexion mas reciente que la alarma).
        assertFalse(AutoStartPolicy.shouldStopAfterGrace(s.copy(triggerDisconnectedAt = now - 1_000), true, false, now))
        assertFalse(AutoStartPolicy.shouldStopAfterGrace(gone, running = false, simulated = false, now = now))
        assertFalse(AutoStartPolicy.shouldStopAfterGrace(gone, running = true, simulated = true, now = now))
        assertFalse(AutoStartPolicy.shouldStopAfterGrace(gone.copy(stopOnDisconnect = false), true, false, now))
    }

    @Test fun suggestsCarAudioButNeverTheObdAdapter() {
        assertTrue(AutoStartPolicy.looksLikeCar("BT-Receiver", null))
        assertTrue(AutoStartPolicy.looksLikeCar("CAR MUSIC", null))
        assertTrue(AutoStartPolicy.looksLikeCar("XYZ123", 0x0400))
        assertFalse(AutoStartPolicy.looksLikeCar("OBDII", 0x0400))
        assertFalse(AutoStartPolicy.looksLikeCar("V-LINK", null))
        assertFalse(AutoStartPolicy.looksLikeCar("Galaxy Buds", 0x0100))
    }
}
