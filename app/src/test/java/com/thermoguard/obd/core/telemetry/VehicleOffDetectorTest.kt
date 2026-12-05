package com.thermoguard.obd.core.telemetry

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VehicleOffDetectorTest {
    private val min = 60_000L

    @Test fun idleAtATrafficLightIsNotOff() {
        val d = VehicleOffDetector(0)
        for (t in 0..20) d.onRpm(720.0, t * min)
        assertFalse(d.isOff(20 * min + 4 * min))
    }

    @Test fun engineStoppedWithIgnitionOnTurnsOffAfterTimeout() {
        val d = VehicleOffDetector(0)
        d.onRpm(800.0, 10 * min)
        for (t in 11..20) d.onRpm(0.0, t * min)
        assertFalse(d.isOff(14 * min))
        assertTrue(d.isOff(15 * min))
    }

    @Test fun silentEcuOrNoDataCountsAsOffFromTheStart() {
        val d = VehicleOffDetector(0)
        d.onRpm(null, min)
        assertFalse(d.isOff(4 * min))
        assertTrue(d.isOff(5 * min))
    }

    @Test fun engineDataFallbackKeepsItAlive() {
        val d = VehicleOffDetector(0)
        d.onEngineData(4 * min)
        assertFalse(d.isOff(8 * min))
    }
}
