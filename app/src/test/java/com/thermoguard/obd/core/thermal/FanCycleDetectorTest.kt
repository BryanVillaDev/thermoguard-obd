package com.thermoguard.obd.core.thermal

import com.thermoguard.obd.simulation.SimScenario
import com.thermoguard.obd.simulation.SimulatedVehicle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt
import kotlin.random.Random

class FanCycleDetectorTest {

    private var t = 0L

    /** Una lectura por segundo, como el PID 0105: entero. */
    private fun FanCycleDetector.feed(c: Int?, speed: Double? = 0.0, rpm: Double? = 750.0): FanCycleStatus {
        t += 1000
        return onSample(t, c?.toDouble(), speed, rpm)
    }

    /** Diente de sierra entero: sube de [low] a [high] en 120 s y baja en 30 s. */
    private fun sawtooth(low: Int, high: Int, periods: Int): List<Int> = (0 until periods * 150).map { s ->
        val p = s % 150
        val span = (high - low).toDouble()
        (if (p < 120) low + span * p / 120 else high - span * (p - 120) / 30).roundToInt()
    }

    /** Subida final para que el ultimo valle quede confirmado. */
    private fun riseFrom(low: Int, sec: Int) = (0 until sec).map { low + it / 24 }

    @Test fun healthySawtoothCountsCyclesAndLearnsBaseline() {
        val d = FanCycleDetector()
        // Punto de encendido de este auto: 98 °C, distinto del valor por defecto.
        val series = sawtooth(93, 98, 5) + riseFrom(93, 60)
        // El valle se confirma al subir 2 °C, unos 36 s despues del minimo.
        series.take(2 * 150 + 60).forEach { d.feed(it) }
        assertEquals(2, d.status.cycles)
        assertFalse(d.status.baselineLearned)
        assertEquals(100.0, d.status.baselineC, 0.0)

        series.drop(2 * 150 + 60).forEach { d.feed(it) }
        val s = d.status
        assertEquals(5, s.cycles)
        assertTrue(s.baselineLearned)
        assertEquals(98.0, s.baselineC, 0.0)
        val last = s.lastCycle!!
        assertEquals(98.0, last.peakC, 0.0)
        assertEquals(93.0, last.troughC, 0.0)
        assertTrue(last.dropSec in 20.0..45.0)
        assertTrue(last.periodSec!! in 140.0..160.0)
        assertTrue(last.riseSec!! in 100.0..130.0)
        assertFalse(s.suspectedFanMiss)
        assertTrue(s.secondsSinceLastDrop!! < 150)
    }

    @Test fun oneDegreeFlickerIsNotACycle() {
        val d = FanCycleDetector()
        val rnd = Random(7)
        // Estable en el limite 99/100 y luego una subida lenta con saltos de 1 °C hacia atras.
        repeat(600) { d.feed(99 + rnd.nextInt(2)) }
        repeat(200) { d.feed(100 + it / 100 + rnd.nextInt(2)) }
        assertEquals(0, d.status.cycles)
        assertNull(d.status.secondsSinceLastDrop)
        assertFalse(d.status.suspectedFanMiss)
    }

    @Test fun noCyclesOrSuspicionWhileMoving() {
        val d = FanCycleDetector()
        sawtooth(95, 100, 4).forEach { d.feed(it, speed = 40.0) }
        repeat(300) { d.feed(95 + it / 20, speed = 40.0) } // hasta 109 sin bajar
        assertEquals(0, d.status.cycles)
        assertFalse(d.status.suspectedFanMiss)
    }

    @Test fun missingSpeedOrRpmIsNotStopped() {
        val d = FanCycleDetector()
        sawtooth(95, 100, 3).forEach { d.feed(it, speed = null) }
        sawtooth(95, 100, 3).forEach { d.feed(it, rpm = null) }
        sawtooth(95, 100, 3).forEach { d.feed(it, rpm = 0.0) } // motor apagado
        assertEquals(0, d.status.cycles)
    }

    @Test fun noDropAboveBaselineRaisesSuspicionAndDropClearsIt() {
        val d = FanCycleDetector()
        repeat(160) { d.feed(95 + it / 20) } // 95 a 102
        assertFalse(d.status.suspectedFanMiss)
        repeat(44) { d.feed(103) } // en 103 (= 100 + 3) durante 44 s: aun no
        assertFalse(d.status.suspectedFanMiss)
        repeat(2) { d.feed(104) }
        assertTrue(d.status.suspectedFanMiss)
        assertTrue(d.status.text.contains("posible fallo"))
        // Sigue subiendo y oscila 1 °C: no se limpia.
        listOf(105, 104, 105, 106, 105).forEach { d.feed(it) }
        assertTrue(d.status.suspectedFanMiss)
        // Bajada de 2 °C desde el maximo (106): se limpia.
        d.feed(104)
        assertFalse(d.status.suspectedFanMiss)
        assertEquals(0L, d.status.secondsSinceLastDrop)
    }

    @Test fun flatAboveBaselineRaisesSuspicionAndBelowBaselineClears() {
        val d = FanCycleDetector()
        repeat(50) { d.feed(if (it % 2 == 0) 103 else 104) }
        assertTrue(d.status.suspectedFanMiss)
        // Bajar poco a poco sin un salto de 2 entre lecturas no limpia hasta pasar la base o bajar 2 del maximo.
        d.feed(103)
        assertTrue(d.status.suspectedFanMiss)
        d.feed(102)
        assertFalse(d.status.suspectedFanMiss)
    }

    @Test fun suspicionNeedsSustainedHoldNotJustCrossing() {
        val d = FanCycleDetector()
        // Toca 103 a ratos pero vuelve a 101 (bajo base + margen - 1): la cuenta se reinicia.
        repeat(10) { repeat(30) { d.feed(103) }; repeat(5) { d.feed(101) } }
        assertFalse(d.status.suspectedFanMiss)
    }

    @Test fun gapsProduceNeitherCyclesNorSuspicion() {
        val d = FanCycleDetector()
        // Cada bajada cae dentro de un hueco de 30 s: no hay pico confirmado sin datos.
        repeat(4) {
            (95..100).forEach { c -> repeat(20) { d.feed(c) } }
            repeat(30) { d.feed(null) }
            (95..97).forEach { c -> repeat(20) { d.feed(c) } }
            repeat(30) { d.feed(null) }
        }
        assertEquals(0, d.status.cycles)
        // Caliente pero con huecos de 15 s cada 30 s: nunca 45 s seguidos con datos.
        repeat(10) {
            repeat(30) { d.feed(106) }
            repeat(15) { d.feed(null) }
        }
        assertFalse(d.status.suspectedFanMiss)
        assertEquals(0, d.status.cycles)
    }

    @Test fun simulatedSessionNeverStoresPeaks() {
        val sim = FanCycleDetector(simulated = true)
        sawtooth(95, 100, 4).forEach { sim.feed(it) }
        riseFrom(95, 60).forEach { sim.feed(it) }
        assertEquals(4, sim.status.cycles)
        assertNull(sim.peaksToStore())

        val stored = listOf(98.0, 98.0, 99.0)
        val real = FanCycleDetector(storedPeaks = stored)
        assertTrue(real.status.baselineLearned)
        assertEquals(98.0, real.status.baselineC, 0.0)
        assertEquals(stored, real.peaksToStore())
        sawtooth(95, 100, 1).forEach { real.feed(it) }
        riseFrom(95, 60).forEach { real.feed(it) }
        assertEquals(stored + 100.0, real.peaksToStore())
    }

    @Test fun warmupThermostatDipBelowMinPeakIsNotLearned() {
        val d = FanCycleDetector()
        (80..90).forEach { c -> repeat(10) { d.feed(c) } }
        repeat(20) { d.feed(87) }
        repeat(60) { d.feed(88) }
        assertEquals(0, d.status.cycles)
    }

    /** Los escenarios del simulador usan tiempo real: a 10x siguen siendo detectables. */
    @Test fun simulatorScenariosAtTenX() {
        var now = 0L
        val ok = SimulatedVehicle(SimScenario.FAN_CYCLING_OK, 10.0) { now }
        val okDet = FanCycleDetector(simulated = true)
        while (now < 10 * 60_000L) {
            now += 1000
            okDet.onSample(now, ok.coolantC!!.roundToInt().toDouble(), ok.speedKmh, ok.rpm)
            assertFalse(okDet.status.suspectedFanMiss)
        }
        assertTrue(okDet.status.cycles >= 3)
        assertTrue(okDet.status.baselineLearned)
        assertEquals(100.0, okDet.status.baselineC, 0.0)

        now = 0L
        val bad = SimulatedVehicle(SimScenario.FAN_FAILURE, 10.0) { now }
        val badDet = FanCycleDetector(simulated = true)
        var suspectedAt: Long? = null
        while (now < 15 * 60_000L) {
            now += 1000
            badDet.onSample(now, bad.coolantC!!.roundToInt().toDouble(), bad.speedKmh, bad.rpm)
            if (badDet.status.suspectedFanMiss && suspectedAt == null) suspectedAt = now
        }
        assertEquals(3, badDet.status.cycles)
        assertTrue(suspectedAt!! in 600_000L..720_000L)
        assertEquals(112.0, bad.coolantC!!, 0.5)
    }
}
