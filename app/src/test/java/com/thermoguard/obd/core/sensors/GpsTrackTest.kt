package com.thermoguard.obd.core.sensors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class GpsTrackTest {

    /** Metros por grado de latitud con el radio de [GpsTrack]. */
    private val mPerDegLat = Math.toRadians(1.0) * GpsTrack.EARTH_RADIUS_M

    private fun fix(t: Long, lat: Double, lon: Double = -74.0, alt: Double? = null, acc: Double = 5.0, speed: Double? = 10.0, vAcc: Double? = 3.0) =
        GpsFix(t, lat, lon, alt, acc, speed, vAcc)

    @Test fun haversineMatchesAKnownDistance() {
        // Del ecuador al polo por un meridiano: un cuarto de circunferencia, 10 007,5 km.
        assertEquals(10_007_557.2, GpsTrack.haversineM(0.0, -74.0, 90.0, -74.0), 1.0)
        // Un grado de longitud sobre el ecuador mide lo mismo que uno de latitud.
        assertEquals(mPerDegLat, GpsTrack.haversineM(0.0, 0.0, 0.0, 1.0), 1e-6)
    }

    @Test fun distanceOfAKnownRoute() {
        // Hacia el norte por un meridiano, 0,0001 grados por segundo (~11 m/s) durante 0,01 grados.
        val g = GpsTrack()
        for (i in 0..100) assertTrue(g.onFix(fix(i * 1000L, 4.6 + i * 0.0001, speed = 11.1)))
        assertEquals(0.01 * mPerDegLat, g.distanceM, 0.01)
        assertEquals(11.1 * 3.6, g.speedKmh!!.value, 1e-9)
        assertEquals(100_000L, g.speedKmh!!.timeMs)
    }

    @Test fun inaccurateFixIsRejected() {
        val g = GpsTrack()
        g.onFix(fix(0, 4.6))
        assertFalse(g.onFix(fix(1000, 4.6005, acc = 40.0))) // 55 m de un salto con 40 m de precision
        assertEquals(0.0, g.distanceM, 1e-9)
        assertTrue(g.onFix(fix(2000, 4.6001)))
        assertEquals(0.0001 * mPerDegLat, g.distanceM, 0.01)
    }

    @Test fun impossibleJumpIsRejected() {
        val g = GpsTrack()
        g.onFix(fix(0, 4.6))
        assertFalse(g.onFix(fix(1000, 4.601))) // 111 m en 1 s = 400 km/h
        assertTrue(g.onFix(fix(2000, 4.6002)))
        assertEquals(0.0002 * mPerDegLat, g.distanceM, 0.01)
    }

    @Test fun outOfOrderFixIsRejected() {
        val g = GpsTrack()
        g.onFix(fix(5000, 4.6))
        assertFalse(g.onFix(fix(5000, 4.6001)))
        assertFalse(g.onFix(fix(4000, 4.6001)))
    }

    @Test fun noDriftWhileParked() {
        // 10 min parado: el GPS dice 0,2 m/s y los fixes bailan dentro de su precision (10 m).
        val g = GpsTrack()
        val rnd = Random(7)
        for (i in 0..600) {
            val lat = 4.6 + rnd.nextDouble(-4.9, 4.9) / mPerDegLat
            g.onFix(fix(i * 1000L, lat, acc = 10.0, speed = 0.2))
        }
        assertEquals(0.0, g.distanceM, 1e-9)
    }

    @Test fun slowCreepBeyondAccuracyStillCounts() {
        // Trancon a 0,3 m/s: cada 1 m no suma, pero al pasar la precision (5 m) se cuenta lo recorrido.
        val g = GpsTrack()
        for (i in 0..300) g.onFix(fix(i * 1000L, 4.6 + i * 0.3 / mPerDegLat, speed = 0.3))
        assertEquals(90.0, g.distanceM, 5.0)
    }

    @Test fun gradeOfAnEightPercentRamp() {
        // 10 m/s hacia el norte subiendo 0,8 m cada 10 m.
        val g = GpsTrack()
        for (i in 0..40) g.onFix(fix(i * 1000L, 4.6 + i * 10.0 / mPerDegLat, alt = 2600.0 + i * 0.8))
        assertEquals(8.0, g.gradePct!!.value, 0.05)
        assertEquals(40_000L, g.gradePct!!.timeMs)
        assertEquals(2632.0, g.altitudeM!!.value, 0.01)
    }

    @Test fun gradeNeedsAFullWindow() {
        val g = GpsTrack()
        for (i in 0..4) g.onFix(fix(i * 1000L, 4.6 + i * 10.0 / mPerDegLat, alt = 2600.0 + i))
        assertNull(g.gradePct) // 40 m < 50 m
        assertEquals(2600.0, GpsTrack().apply { onFix(fix(0, 4.6, alt = 2600.0)) }.altitudeM!!.value, 1e-9)
    }

    @Test fun badVerticalAccuracyGivesNoAltitudeNorGrade() {
        val g = GpsTrack()
        for (i in 0..20) g.onFix(fix(i * 1000L, 4.6 + i * 10.0 / mPerDegLat, alt = 2600.0 + i * 0.8))
        g.onFix(fix(21_000, 4.6 + 210.0 / mPerDegLat, alt = 2616.8, vAcc = 30.0))
        assertNull(g.altitudeM)
        assertNull(g.gradePct)
        g.onFix(fix(22_000, 4.6 + 220.0 / mPerDegLat, alt = 2617.6, vAcc = null))
        assertNull(g.gradePct)
        // Vuelve a salir tras juntar otra ventana completa.
        for (i in 23..30) g.onFix(fix(i * 1000L, 4.6 + i * 10.0 / mPerDegLat, alt = 2600.0 + i * 0.8))
        assertEquals(8.0, g.gradePct!!.value, 0.01)
    }

    @Test fun noiseWithFixedSeed() {
        // 2 km a 15 m/s con 3 m de ruido horizontal y 2 m vertical sobre una rampa del 8 %.
        val g = GpsTrack()
        val rnd = Random(42)
        fun gauss() = java.util.Random(rnd.nextLong()).nextGaussian()
        for (i in 0..133) {
            val north = i * 15.0 + 3 * gauss()
            val east = 3 * gauss()
            val lat = 4.6 + north / mPerDegLat
            val lon = -74.0 + east / (mPerDegLat * Math.cos(Math.toRadians(4.6)))
            g.onFix(fix(i * 1000L, lat, lon, alt = 2600.0 + i * 15.0 * 0.08 + 2 * gauss(), acc = 6.0, speed = 15.0))
        }
        // El ruido entre fixes independientes alarga la ruta (~ sigma^2 / paso): se tolera 5 %.
        assertEquals(1995.0, g.distanceM, 0.05 * 1995.0)
        assertEquals(8.0, g.gradePct!!.value, 3.0)
    }
}
