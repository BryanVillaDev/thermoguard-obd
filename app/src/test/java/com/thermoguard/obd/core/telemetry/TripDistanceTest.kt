package com.thermoguard.obd.core.telemetry

import org.junit.Assert.assertEquals
import org.junit.Test

class TripDistanceTest {

    /** [kmh] constante cada [stepMs] durante [seconds], empezando en [from]. */
    private fun TripDistance.drive(kmh: Double, seconds: Int, from: Long = 0, stepMs: Long = 1500) {
        var t = from
        while (t <= from + seconds * 1000L) { onSpeed(kmh, t); t += stepMs }
    }

    @Test fun integratesSpeed() {
        val d = TripDistance()
        d.drive(60.0, 600) // 10 min a 60 km/h
        assertEquals(10.0, d.km, 0.05)
    }

    @Test fun gapsAndFailedReadingsAddNothing() {
        val d = TripDistance()
        d.onSpeed(60.0, 0)
        d.onSpeed(60.0, 60_000) // 1 min sin datos: desconexion
        d.onSpeed(null, 61_000)
        d.onSpeed(60.0, 62_000)
        assertEquals(0.0, d.km, 1e-9)
    }

    @Test fun counterRecoversKmLostInDisconnection() {
        val d = TripDistance()
        d.onDistanceSinceClear(1200.0)
        d.drive(60.0, 300) // 5 km integrados
        d.onDistanceSinceClear(1212.0) // 12 km segun la ECU: hubo un corte
        assertEquals(11.0, d.km, 1e-9)
    }

    @Test fun counterOnlyBoundsWithinItsResolution() {
        val d = TripDistance()
        d.onDistanceSinceClear(500.0)
        d.drive(60.0, 270) // 4,5 km
        d.onDistanceSinceClear(504.0)
        assertEquals(4.5, d.km, 0.05)
    }

    @Test fun counterResetKeepsAccumulatedDelta() {
        val d = TripDistance()
        d.onDistanceSinceClear(65530.0)
        d.onDistanceSinceClear(65535.0)
        d.onDistanceSinceClear(3.0) // reinicio del contador: el viaje no se pierde ni se vuelve negativo
        d.onDistanceSinceClear(6.0)
        d.drive(60.0, 480) // 8 km
        assertEquals(8.0, d.km, 0.05)
    }
}
