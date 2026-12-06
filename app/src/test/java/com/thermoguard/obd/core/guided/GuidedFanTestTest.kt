package com.thermoguard.obd.core.guided

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.OffsetDateTime

class GuidedFanTestTest {

    private fun ready(t: GuidedFanTest = GuidedFanTest(), at: Long = 0) = t.apply { onSample(at, 88.0, 0.0, 750.0) }

    @Test fun preconditionsSayWhatFails() {
        val t = GuidedFanTest()
        assertEquals(Precondition.entries, t.start(0))
        t.onSample(0, 80.0, 5.0, 750.0)
        assertEquals(listOf(Precondition.SPEED_NOT_ZERO, Precondition.ECT_OUT_OF_RANGE), t.start(0))
        t.onSample(0, 93.0, 0.0, 300.0)
        assertEquals(listOf(Precondition.ENGINE_NOT_RUNNING, Precondition.ECT_OUT_OF_RANGE), t.start(0))
        assertEquals(FanTestPhase.IDLE, t.phase)
        t.onSample(0, 85.0, 0.0, 301.0)
        assertEquals(emptyList<Precondition>(), t.start(0))
        assertEquals(FanTestPhase.BASELINE_AC_OFF, t.phase)
    }

    @Test fun countdownThroughAllPhases() {
        val t = ready()
        t.start(0)
        var now = 0L
        fun step(to: Long) { while (now < to) { now += 1_000; t.onSample(now, 90.0, 0.0, 750.0) } }
        assertEquals(60_000L, t.remainingMs(0))
        step(59_000)
        assertEquals(1_000L, t.remainingMs(now))
        step(60_000)
        assertEquals(FanTestPhase.WAITING_AC_ON, t.phase)
        assertNull(t.remainingMs(now))
        step(75_000)
        assertEquals(FanTestPhase.WAITING_AC_ON, t.phase)
        t.onUserConfirmedAcOn(now)
        assertEquals(FanTestPhase.AC_ON, t.phase)
        assertEquals(90_000L, t.remainingMs(now))
        step(165_000)
        assertEquals(FanTestPhase.RECOVERY_AC_OFF, t.phase)
        assertEquals(60_000L, t.remainingMs(now))
        step(225_000)
        assertEquals(FanTestPhase.DONE, t.phase)
        assertNull(t.abort)
    }

    @Test fun abortsAtExactly100() {
        val t = ready()
        t.start(0)
        t.onSample(1_000, 99.9, 0.0, 750.0)
        assertEquals(FanTestPhase.BASELINE_AC_OFF, t.phase)
        t.onSample(2_000, 100.0, 0.0, 750.0)
        assertEquals(FanTestPhase.ABORTED, t.phase)
        assertEquals(AbortReason.ECT_TOO_HIGH, t.abort!!.reason)
        assertEquals(100.0, t.abort!!.ectC!!, 0.0)
        assertEquals("Apague el A/C y ponga el carro en marcha, o apague el motor en un sitio seguro.", t.abort!!.instruction)
    }

    @Test fun abortsAfterSixSecondsWithoutEct() {
        val t = ready()
        t.start(0)
        t.onSample(5_000, null, 0.0, 750.0)
        t.onSample(5_500, 300.0, 0.0, 750.0) // fuera de rango: no es ECT valida
        t.tick(6_000)
        assertEquals(FanTestPhase.BASELINE_AC_OFF, t.phase)
        t.tick(6_001)
        assertEquals(FanTestPhase.ABORTED, t.phase)
        assertEquals(AbortReason.ECT_LOST, t.abort!!.reason)
        assertEquals(6_001L, t.abort!!.atMs)
    }

    @Test fun thresholdCannotGoAbove100() {
        assertEquals(100.0, GuidedFanTest(105.0).abortEctC, 0.0)
        assertEquals(100.0, GuidedFanTest(Double.NaN).abortEctC, 0.0)
        val t = ready(GuidedFanTest(105.0))
        t.start(0)
        t.onSample(1_000, 100.0, 0.0, 750.0)
        assertEquals(AbortReason.ECT_TOO_HIGH, t.abort!!.reason)
        // Menor si se puede.
        val low = ready(GuidedFanTest(95.0))
        low.start(0)
        low.onSample(1_000, 95.0, 0.0, 750.0)
        assertEquals(AbortReason.ECT_TOO_HIGH, low.abort!!.reason)
    }

    @Test fun cancelStops() {
        val t = ready()
        t.start(0)
        t.cancel()
        assertEquals(FanTestPhase.CANCELLED, t.phase)
        t.onSample(1_000, 101.0, 0.0, 750.0)
        assertNull(t.abort)
    }

    private data class Row(val at: Long, val ect: Double?, val rpm: Double?, val speed: Double?)

    private fun trip1() = javaClass.getResource("/trips/1.csv")!!.readText().lines().drop(1).filter { it.isNotBlank() }.map { line ->
        val c = line.split(',')
        Row(OffsetDateTime.parse(c[0]).toInstant().toEpochMilli(), c[1].toDoubleOrNull(), c[2].toDoubleOrNull(), c[3].toDoubleOrNull())
    }

    /**
     * Alimenta todo el viaje con la maquina forzada en la fase con A/C (90 s: se vuelve a forzar al vencer) y
     * devuelve todos los abortos; tras uno se sigue con una maquina nueva desde la siguiente ECT valida, para
     * no esconder los que vengan despues.
     */
    private fun feedTrip1(): List<FanTestAbort> {
        val aborts = mutableListOf<FanTestAbort>()
        var t: GuidedFanTest? = null
        for (r in trip1()) {
            if (t == null && r.ect == null && aborts.isNotEmpty()) continue
            val m = t ?: GuidedFanTest().also { it.forcePhase(FanTestPhase.AC_ON, r.at); t = it }
            m.onSample(r.at, r.ect, r.speed, r.rpm)
            m.abort?.let { aborts += it; t = null }
            if (m.abort == null && m.phase != FanTestPhase.AC_ON) m.forcePhase(FanTestPhase.AC_ON, r.at)
        }
        return aborts
    }

    private fun List<FanTestAbort>.describe() = joinToString { "${it.reason} a las ${java.time.Instant.ofEpochMilli(it.atMs)}" }

    @Test fun realTrip1NeverAbortsForTemperature() {
        assertEquals(96.0, trip1().mapNotNull { it.ect }.max(), 0.0)
        val hot = feedTrip1().filter { it.reason == AbortReason.ECT_TOO_HIGH }
        assertTrue(hot.describe(), hot.isEmpty())
    }

    /**
     * Hallazgo del viaje real: al final (motor apagandose, RPM vacia desde 22:42:07) la ultima ECT llega a las
     * 22:42:09.558 y no vuelve; a las 22:42:15.565 pasan 6.007 s y la maquina aborta por perdida de ECT. Es el
     * unico hueco mayor que 6 s del viaje: durante la marcha nunca se dispara.
     */
    @Test fun realTrip1LosesEctOnlyAtTheEndOfTheTrip() {
        val lost = feedTrip1().filter { it.reason == AbortReason.ECT_LOST }
        val expected = OffsetDateTime.parse("2026-12-05T22:42:15.565-05:00").toInstant().toEpochMilli()
        assertEquals(lost.describe(), listOf(expected), lost.map { it.atMs })
    }
}
