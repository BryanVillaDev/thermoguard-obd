package com.thermoguard.obd.core.thermal

import com.thermoguard.obd.core.alerts.AlertLevel
import com.thermoguard.obd.core.alerts.AlertPolicy
import com.thermoguard.obd.core.alerts.AlertReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Los 6 casos obligatorios de la mejora termica, mas perfil aprendido y prediccion. */
class ThermalIntelligenceTest {

    private class Run(val intel: ThermalIntelligence = ThermalIntelligence()) {
        val engine = ThermalAnalysisEngine()
        val policy = AlertPolicy()
        val closed = mutableListOf<RecoveryEvent>()
        var anomalySeenAtC: Double? = null
        var t = 0L

        /** Una lectura por segundo durante [sec] s; temperatura interpolada de [fromC] a [toC]. */
        fun seg(sec: Int, fromC: Double, toC: Double, speed: (Int) -> Double, rpm: Double = 750.0, load: (Int) -> Double = { 20.0 }) {
            for (k in 0 until sec) {
                val c = Math.round(fromC + (toC - fromC) * k / sec).toDouble() // el PID 0105 es entero
                val s = VehicleInput(t, c, speed(k), rpm, load(k))
                engine.onVehicleContext(s.speedKmh, s.rpm, t)
                engine.onCoolant(c, t)
                val u = intel.onSample(s)
                u.closed?.let { closed += it }
                if (u.insight.idle.anomaly && anomalySeenAtC == null) anomalySeenAtC = c
                t += 1000
            }
        }

        fun decision() = policy.evaluate(engine.status.copy(idleAnomaly = intel.insight.idle.anomaly), t)
    }

    private val stopped: (Int) -> Double = { 0.0 }

    @Test fun case1_mountainClimbAndDescentIsDrivingRecoveryWithZeroFanCycles() {
        val r = Run()
        r.seg(60, 94.0, 94.0, { 60.0 }, rpm = 2200.0) { 40.0 }
        r.seg(180, 94.0, 102.0, { k -> 40.0 + (k % 20) }, rpm = 3000.0) { 82.0 }
        assertEquals(DrivingContext.HIGH_LOAD_DRIVING, r.intel.insight.context)
        r.seg(240, 102.0, 83.0, { 60.0 }, rpm = 1800.0) { 10.0 }
        r.seg(150, 83.0, 83.0, { 60.0 }, rpm = 1800.0) { 25.0 }
        assertTrue(r.closed.isNotEmpty())
        assertTrue(r.closed.all { it.type == RecoveryType.PASSIVE_COOLING })
        assertEquals(0, r.intel.insight.fanCycles)
        assertTrue(r.closed.none { it.fan.inferred })
    }

    @Test fun case2_stoppedWithWorkingFanIsOneProbableCycleWithEvidence() {
        val r = Run()
        r.seg(60, 94.0, 94.0, stopped)
        r.seg(120, 94.0, 102.0, stopped)
        r.seg(40, 102.0, 94.0, stopped)
        r.seg(30, 94.0, 97.0, stopped)
        assertEquals(1, r.intel.insight.fanCycles)
        val e = r.closed.single()
        assertEquals(RecoveryType.PROBABLE_FAN_COOLING, e.type)
        assertTrue(e.fan.inferred)
        assertNotEquals(Evidence.INSUFFICIENT, e.fan.evidence)
        assertEquals(102.0, e.peakC, 0.0)
        assertEquals(94.0, e.minC, 0.0)
        // Inferido, nunca confirmado: no existe un estado "confirmado" en el modelo.
        assertTrue(RecoveryType.entries.none { it.name.contains("CONFIRMED") })
    }

    @Test fun case3_intermittentFailureRaisesIdleAnomalyBeforeWarningThenEscalatesByRealTemperature() {
        val r = Run()
        r.seg(60, 95.0, 95.0, stopped)
        r.seg(80, 95.0, 100.0, stopped)
        r.seg(60, 100.0, 103.0, stopped)
        val anomalyAt = r.anomalySeenAtC
        assertNotNull("la anomalia debe dispararse antes de 105 °C", anomalyAt)
        assertTrue(anomalyAt!! < 105.0)
        assertEquals(AlertReason.IDLE_ANOMALY, r.decision().reason)
        r.seg(50, 103.0, 106.0, stopped)
        val d = r.decision()
        assertEquals(AlertReason.WARNING_TEMP, d.reason)
        assertEquals(0, r.intel.insight.fanCycles)
    }

    @Test fun case4_connectionLossDuringDescentIsInvalidAndNotLearned() {
        val r = Run()
        r.seg(60, 94.0, 94.0, stopped)
        r.seg(120, 94.0, 102.0, stopped)
        r.seg(15, 102.0, 98.0, stopped)
        val e = r.intel.onInterruption()
        assertNotNull(e)
        assertEquals(SampleQuality.BAD, e!!.quality)
        assertEquals(RecoveryType.UNDETERMINED, e.type)
        assertFalse(e.fan.inferred)
        assertTrue(VehicleThermalProfile.fanObservations(1, e, 105.0).isEmpty())
        assertEquals(0, r.intel.insight.fanCycles)
        r.engine.tick(r.t + 11_000)
        assertEquals(AlertLevel.MONITORING_LOST, r.policy.evaluate(r.engine.status, r.t + 11_000).level)
    }

    @Test fun case5_coolingWhenStartingToMoveIsNotAttributedToTheFan() {
        val r = Run()
        r.seg(60, 96.0, 96.0, stopped)
        r.seg(60, 96.0, 102.0, stopped)
        r.seg(70, 102.0, 95.0, { k -> minOf(50.0, k * 2.0) }, rpm = 1800.0) { 35.0 }
        r.seg(130, 95.0, 95.0, { 50.0 }, rpm = 1800.0) { 35.0 }
        val e = r.closed.single()
        assertTrue(e.type == RecoveryType.PASSIVE_COOLING || e.type == RecoveryType.MIXED_COOLING)
        assertFalse(e.fan.inferred)
        assertEquals(0, r.intel.insight.fanCycles)
    }

    @Test fun case6_criticalDuringClimbIsImmediateRegardlessOfContext() {
        val r = Run()
        r.seg(60, 100.0, 100.0, { 50.0 }, rpm = 3200.0) { 85.0 }
        r.seg(60, 100.0, 111.0, { 45.0 }, rpm = 3200.0) { 88.0 }
        assertEquals(DrivingContext.HIGH_LOAD_DRIVING, r.intel.insight.context)
        val d = r.decision()
        assertEquals(AlertLevel.CRITICAL, d.level)
        assertEquals(AlertReason.CRITICAL_TEMP, d.reason)
        assertTrue(d.fireNow)
    }

    @Test fun predictionOnlyWithSustainedRiseAndStableContext() {
        val r = Run()
        r.seg(60, 98.0, 98.0, stopped)
        r.seg(80, 98.0, 100.0, stopped)
        val p = r.intel.insight.prediction
        assertNotNull(p)
        assertTrue(p!!.trendCPerMin > 0.5)
        assertNotNull(p.secondsToWarning)
        // Arrancar a moverse cambia el contexto y la velocidad: la estimacion se cancela.
        r.seg(5, 100.0, 100.0, { k -> 10.0 + k * 8 }, rpm = 2000.0) { 50.0 }
        assertNull(r.intel.insight.prediction)
    }

    @Test fun fanReferenceNeedsFiveCyclesInThreeSessions() {
        fun cycles(sessions: List<Long>) = sessions.flatMap { s ->
            listOf(ThermalObservation(s, 0, ObservationKind.FAN_PEAK, null, 101.0), ThermalObservation(s, 0, ObservationKind.FAN_TROUGH, null, 96.0))
        }
        assertFalse(VehicleThermalProfile.build(cycles(listOf(1, 2, 3, 3))).fanReady)
        assertFalse(VehicleThermalProfile.build(cycles(listOf(1, 1, 1, 2, 2))).fanReady)
        val p = VehicleThermalProfile.build(cycles(listOf(1, 1, 2, 2, 3)))
        assertTrue(p.fanReady)
        assertEquals(101.0, p.fanPeak!!.p50, 0.0)
    }

    @Test fun abnormalOrWeakCyclesAreNotLearned() {
        val r = Run()
        r.seg(60, 94.0, 94.0, stopped)
        r.seg(120, 94.0, 102.0, stopped)
        r.seg(40, 102.0, 94.0, stopped)
        r.seg(30, 94.0, 97.0, stopped)
        val e = r.closed.single()
        assertEquals(4, VehicleThermalProfile.fanObservations(1, e, 105.0).size)
        assertTrue(VehicleThermalProfile.fanObservations(1, e.copy(peakC = 106.0), 105.0).isEmpty())
        assertTrue(VehicleThermalProfile.fanObservations(1, e.copy(fan = e.fan.copy(evidence = Evidence.LOW)), 105.0).isEmpty())
    }

    @Test fun robustStatistics() {
        val v = listOf(90.0, 91.0, 92.0, 93.0, 140.0)
        assertEquals(92.0, Robust.median(v)!!, 0.0)
        assertEquals(1.0, Robust.mad(v)!!, 0.0)
        // Una lectura suelta no tuerce la pendiente.
        val pts = (0..20).map { it * 1000L to 90.0 + it * 0.05 } + listOf(21_000L to 120.0)
        assertEquals(3.0, Robust.theilSen(pts)!!, 0.2)
    }

    /**
     * Repite un CSV real exportado por la app. Solo corre si THERMOGUARD_REPLAY_CSV apunta al archivo
     * (los viajes reales no se versionan); imprime las recuperaciones para calibrar.
     */
    @Test fun replayRealCsvIfProvided() {
        val path = System.getenv("THERMOGUARD_REPLAY_CSV") ?: return
        val lines = File(path).readLines()
        val h = lines.first().split(',')
        fun col(r: List<String>, n: String) = h.indexOf(n).takeIf { it >= 0 }?.let { r.getOrNull(it) }?.toDoubleOrNull()
        val intel = ThermalIntelligence()
        val closed = mutableListOf<RecoveryEvent>()
        var prevT: Long? = null
        for (l in lines.drop(1)) {
            val r = l.split(',')
            val t = java.time.OffsetDateTime.parse(r[0]).toInstant().toEpochMilli()
            if (prevT != null && t - prevT > 5_000) intel.onInterruption()?.let { closed += it }
            prevT = t
            intel.onSample(VehicleInput(t, col(r, "coolant_temp_c"), col(r, "speed_kmh"), col(r, "rpm"), col(r, "engine_load_pct"))).closed?.let { closed += it }
        }
        closed.forEach {
            println("REPLAY ${it.type} ${it.peakC}->${it.minC} ${it.durationSec}s vel=${it.avgSpeedKmh?.toInt()} detenido=${it.stoppedFraction} " +
                "antes=${it.stoppedBeforePeakSec}s ctx=${it.context} calidad=${it.quality} ventilador=${it.fan.inferred}/${it.fan.evidence} ${it.fan.reasons}")
        }
        assertTrue(closed.filter { it.fan.inferred }.all { it.stoppedFraction == 1.0 })
    }
}
