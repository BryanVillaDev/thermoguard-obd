package com.thermoguard.obd.core.telemetry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArrivalDetectorTest {

    @Test fun offersOncePerStopAfterDriving() {
        val a = ArrivalDetector()
        assertFalse("sin haber rodado no hay llegada", a.onSpeed(0.0, 0))
        assertFalse(a.onSpeed(0.0, 40_000))
        assertFalse(a.onSpeed(30.0, 50_000))
        assertFalse(a.onSpeed(0.0, 60_000))
        assertFalse("un hueco sin dato no reinicia ni cuenta", a.onSpeed(null, 80_000))
        assertTrue(a.onSpeed(0.0, 90_000))
        assertFalse("una sola oferta por parada", a.onSpeed(0.0, 200_000))
        // Arrastrarse a 5 km/h en el trancon reinicia la espera pero no rearma la oferta.
        assertFalse(a.onSpeed(5.0, 210_000))
        assertFalse(a.onSpeed(0.0, 250_000))
        // Rodar de nuevo rearma.
        assertFalse(a.onSpeed(40.0, 300_000))
        assertFalse(a.onSpeed(0.0, 310_000))
        assertEquals(true, a.onSpeed(0.0, 340_000))
    }
}
