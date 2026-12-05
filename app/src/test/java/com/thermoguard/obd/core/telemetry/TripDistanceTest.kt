package com.thermoguard.obd.core.telemetry

import com.thermoguard.obd.core.obd.ElmResponse
import com.thermoguard.obd.core.obd.Metric
import com.thermoguard.obd.core.obd.PidDecoder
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
        d.onDistanceSinceClear(1200.0, 0)
        d.drive(60.0, 300) // 5 km integrados; el resto del viaje fue sin Bluetooth
        d.onDistanceSinceClear(1212.0, 12 * 60_000L) // 12 km en 12 min segun la ECU
        assertEquals(11.0, d.km, 1e-9)
    }

    @Test fun counterNeverInflatesTheIntegratedDistance() {
        val d = TripDistance()
        d.onDistanceSinceClear(500.0, 0)
        d.drive(60.0, 270) // 4,5 km
        d.onDistanceSinceClear(504.0, 270_000)
        assertEquals(4.5, d.km, 0.05)
    }

    /** Caso real: motor y caja contestan 0131 con contadores distintos y se alternan. */
    @Test fun twoModulesWithDifferentCountersDoNotAddTheirDifference() {
        val d = TripDistance()
        var t = 0L
        repeat(60) { i ->
            d.onDistanceSinceClear(if (i % 2 == 0) 5000.0 else 4836.0, t)
            t += 30_000
        }
        d.drive(50.0, 1800) // 30 min a 50 km/h = 25 km
        assertEquals(25.0, d.km, 0.1)
    }

    @Test fun counterResetIsIgnored() {
        val d = TripDistance()
        d.onDistanceSinceClear(65530.0, 0)
        d.onDistanceSinceClear(3.0, 30_000) // reinicio del contador: ni negativo ni salto
        d.drive(60.0, 480) // 8 km
        assertEquals(8.0, d.km, 0.05)
    }

    @Test fun decoderTakesTheHighestCounterWhenSeveralModulesAnswer() {
        val r = ElmResponse.Ok(listOf("41311388", "413112E4")) // 5000 y 4836 km
        assertEquals(5000.0, PidDecoder.decodeResponse(Metric.DISTANCE_SINCE_CLEAR, r)!!, 1e-9)
    }
}

class StoredDistanceTest {
    @Test fun integratesStoredSamplesAndSkipsGaps() {
        val pts = (0..1800).map { it * 2000L to 60.0 } + listOf(3_700_000L to 60.0, 3_702_000L to null, 3_704_000L to 60.0)
        val km = com.thermoguard.obd.data.database.ThermoGuardDatabase.integrateSpeed(pts)
        assertEquals(60.0, km.last(), 0.01) // 1 h a 60 km/h; el hueco y la lectura nula no suman
    }
}
