package com.thermoguard.obd.core.thermal

import com.thermoguard.obd.core.obd.Elm327Parser
import com.thermoguard.obd.core.obd.Metric
import com.thermoguard.obd.core.obd.PidDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalAnalysisEngineTest {

    private val engine = ThermalAnalysisEngine()

    /** Alimenta una lectura por segundo desde [fromSec] durante [seconds] con c(t) en segundos. */
    private fun feed(fromSec: Int, seconds: Int, c: (Int) -> Double): ThermalStatus {
        var s = engine.status
        for (t in fromSec..fromSec + seconds) s = engine.onCoolant(c(t), t * 1000L)
        return s
    }

    @Test fun criticalImmediatelyOnFirstReading() {
        val v = PidDecoder.decodeResponse(Metric.COOLANT, Elm327Parser.parse("41 05 96\r\r", "0105"))
        assertEquals(110.0, v!!, 0.0)
        val s = engine.onCoolant(v, 1_000)
        assertEquals(ThermalState.CRITICAL, s.state)
        assertEquals(110.0, s.currentC!!, 0.0)
        assertFalse(s.isStale)
    }

    @Test fun hysteresisWarningElevated() {
        assertEquals(ThermalState.WARNING, engine.onCoolant(105.0, 0).state)
        assertEquals(ThermalState.WARNING, engine.onCoolant(104.0, 1_000).state)
        assertEquals(ThermalState.ELEVATED, engine.onCoolant(102.9, 2_000).state)
    }

    @Test fun hysteresisCritical() {
        assertEquals(ThermalState.CRITICAL, engine.onCoolant(110.0, 0).state)
        assertEquals(ThermalState.CRITICAL, engine.onCoolant(108.5, 1_000).state)
        assertEquals(ThermalState.WARNING, engine.onCoolant(107.9, 2_000).state)
    }

    @Test fun trendFromLinearData() {
        val s = feed(0, 45) { 90 + 3.0 * it / 60 }
        assertEquals(3.0, s.trendCPerMin!!, 0.01)
    }

    @Test fun trendNullWithShortSpan() {
        val s = feed(0, 20) { 90 + 3.0 * it / 60 }
        assertNull(s.trendCPerMin)
    }

    @Test fun staleThenSensorUnavailable() {
        engine.onCoolant(92.0, 0)
        val fresh = engine.tick(5_000)
        assertFalse(fresh.isStale)
        val stale = engine.tick(5_001)
        assertTrue(stale.isStale)
        assertEquals(ThermalState.STABLE, stale.state)
        assertNull(stale.trendCPerMin)
        assertEquals(ThermalState.SENSOR_UNAVAILABLE, engine.tick(10_001).state)
    }

    @Test fun disconnectionIsImmediate() {
        assertEquals(ThermalState.STABLE, engine.onCoolant(92.0, 0).state)
        val s = engine.onConnectionChanged(false, 500)
        assertEquals(ThermalState.CONNECTION_LOST, s.state)
        assertEquals(ThermalState.STABLE, s.lastLevel)
    }

    @Test fun noDataNeverBecomesZero() {
        assertNull(engine.onCoolant(null, 0).currentC)
        engine.onCoolant(92.0, 1_000)
        val s = engine.onCoolant(null, 2_000)
        assertEquals(92.0, s.currentC!!, 0.0)
        assertEquals(92.0, s.minC!!, 0.0)
        assertEquals(1_000L, s.lastValidAt)
    }

    @Test fun rapidRiseWhenHot() {
        val s = feed(0, 40) { 96 + 4.0 * it / 60 }
        assertTrue(s.rapidRise)
    }

    @Test fun noRapidRiseWhenCold() {
        val s = feed(0, 40) { 30 + 4.0 * it / 60 }
        assertFalse(s.rapidRise)
    }

    @Test fun idleAnomaly() {
        var s = engine.status
        for (t in 0..35) {
            engine.onVehicleContext(0.0, 750.0, t * 1000L)
            s = engine.onCoolant(101 + 2.0 * t / 60, t * 1000L)
            if (t == 20) assertFalse(s.idleAnomaly)
        }
        assertTrue(s.idleAnomaly)
        assertNotNull(s.idleAvgC)
        assertTrue(s.secondsIdleEngineOn >= 34.0)
    }

    @Test fun idleStreakMeasuresRiseSinceStopAndResetsWhenMoving() {
        engine.onVehicleContext(40.0, 2000.0, 0)
        engine.onCoolant(95.0, 0)
        var s = engine.status
        for (t in 1..60) {
            engine.onVehicleContext(0.0, 750.0, t * 1000L)
            s = engine.onCoolant(95.0 + 3.0 * t / 60, t * 1000L)
        }
        assertEquals(59.0, s.idleStreakSec, 1e-9)
        assertEquals(3.0, s.idleStreakRiseC!!, 0.01)
        engine.onVehicleContext(30.0, 1800.0, 61_000)
        s = engine.onCoolant(97.0, 61_000)
        assertEquals(0.0, s.idleStreakSec, 1e-9)
        assertNull(s.idleStreakRiseC)
        assertTrue(s.secondsIdleEngineOn >= 59.0)
    }

    @Test fun noIdleAnomalyWhenMoving() {
        var s = engine.status
        for (t in 0..35) {
            engine.onVehicleContext(50.0, 2000.0, t * 1000L)
            s = engine.onCoolant(101 + 2.0 * t / 60, t * 1000L)
        }
        assertFalse(s.idleAnomaly)
    }

    @Test fun timeAboveThresholdsAccumulates() {
        var s = feed(0, 9) { 106.0 }
        assertEquals(9.0, s.secondsAboveElevated, 1e-9)
        assertEquals(9.0, s.secondsAboveWarning, 1e-9)
        assertEquals(0.0, s.secondsAboveCritical, 1e-9)
        // Un hueco largo cuenta como maximo 5 s.
        s = engine.onCoolant(106.0, 29_000)
        assertEquals(14.0, s.secondsAboveWarning, 1e-9)
    }
}
