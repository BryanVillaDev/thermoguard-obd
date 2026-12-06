package com.thermoguard.obd.core.telemetry

import com.thermoguard.obd.core.obd.Metric
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PollingSchedulerTest {

    private val all = Metric.entries.toList()

    @Test fun coolantWinsOverOverdueSecondaries() {
        val s = PollingScheduler(all)
        assertEquals(Metric.COOLANT, s.next(0, 150.0))
        s.markPolled(Metric.COOLANT, 0)
        // Ninguna secundaria se ha leido nunca (muy atrasadas), pero el refrigerante ya vencio.
        assertEquals(Metric.COOLANT, s.next(1_000, 150.0))
    }

    @Test fun secondariesAreSpread() {
        val s = PollingScheduler(all)
        val counts = mutableMapOf<Metric, Int>()
        var maxCoolantGap = 0L
        var lastCoolant = 0L
        for (now in 0L..60_000L step 100) {
            val m = s.next(now, 150.0) ?: continue
            s.markPolled(m, now)
            counts[m] = (counts[m] ?: 0) + 1
            if (m == Metric.COOLANT) {
                if (now > 0) maxCoolantGap = maxOf(maxCoolantGap, now - lastCoolant)
                lastCoolant = now
            }
        }
        all.forEach { assertTrue("$it nunca se leyo", (counts[it] ?: 0) > 0) }
        assertTrue(maxCoolantGap <= 1_000)
        // Cada secundaria aproximadamente a su ritmo, no todas de golpe.
        assertTrue(counts.getValue(Metric.RPM) in 30..41)
        assertTrue(counts.getValue(Metric.ECU_VOLTAGE) in 10..13)
        assertTrue(counts.getValue(Metric.OIL_TEMP) in 6..8)
        assertTrue(counts.getValue(Metric.COOLANT) > counts.getValue(Metric.RPM))
    }

    @Test fun slowAdapterStretchesSecondariesOnly() {
        val s = PollingScheduler(all)
        assertEquals(1500L, s.intervalFor(Metric.RPM, 150.0))
        assertEquals(6000L, s.intervalFor(Metric.RPM, 600.0))
        assertEquals(6000L, s.intervalFor(Metric.RPM, 5_000.0))
        assertTrue(s.intervalFor(Metric.COOLANT, 150.0) >= 500)
        assertTrue(s.intervalFor(Metric.COOLANT, 600.0) <= 1000)
        assertEquals(1000L, s.intervalFor(Metric.COOLANT, 5_000.0))
    }

    /** Simula el sondeo con su costo real: un comando = una latencia; las lecturas con cabecera fisica, tres. */
    private fun maxCoolantGap(metrics: List<Metric>, latency: Double, durationMs: Long = 120_000): Long {
        val s = PollingScheduler(metrics)
        var now = 0L
        var last = -1L
        var maxGap = 0L
        while (now < durationMs) {
            val m = s.next(now, latency)
            if (m == null) { now += 20; continue }
            s.markPolled(m, now)
            if (m == Metric.COOLANT) { if (last >= 0) maxGap = maxOf(maxGap, now - last); last = now }
            now += (latency * if (m.multiCommand) 3 else 1).toLong()
        }
        return maxGap
    }

    @Test fun experimentalMetricsNeverDelayCoolantMoreThanBefore() {
        val before = Metric.entries.filter { it != Metric.FAN_DUTY && it != Metric.AC_STATE }
        for (latency in listOf(60.0, 150.0, 300.0, 600.0, 1_000.0)) {
            val interval = PollingScheduler(before).intervalFor(Metric.COOLANT, latency)
            val with = maxCoolantGap(Metric.entries.toList(), latency)
            // Antes, la lectura del ATF (tres comandos) podia empezar justo antes de que venciera el refrigerante.
            val worstBefore = interval + 3 * latency.toLong()
            assertTrue("latencia $latency: el refrigerante espero $with ms (antes hasta $worstBefore)", with <= worstBefore)
            assertTrue("latencia $latency: $with", with <= maxCoolantGap(before, latency) + latency.toLong())
        }
    }

    @Test fun experimentalMetricsArePolledAndCanLeave() {
        val s = PollingScheduler(Metric.entries.filter { it != Metric.FAN_DUTY && it != Metric.AC_STATE })
        s.setActive(Metric.FAN_DUTY, true)
        s.setActive(Metric.AC_STATE, true)
        val counts = mutableMapOf<Metric, Int>()
        var now = 0L
        while (now < 60_000) {
            val m = s.next(now, 150.0)
            if (m == null) { now += 20; continue }
            s.markPolled(m, now)
            counts[m] = (counts[m] ?: 0) + 1
            now += if (m.multiCommand) 450 else 150
        }
        // ~2,5 s y ~3 s; pueden atrasarse (ceden ante el refrigerante), nunca adelantarse.
        assertTrue("FAN_DUTY ${counts[Metric.FAN_DUTY]}", counts.getValue(Metric.FAN_DUTY) in 12..24)
        assertTrue("AC_STATE ${counts[Metric.AC_STATE]}", counts.getValue(Metric.AC_STATE) in 10..20)
        s.setActive(Metric.FAN_DUTY, false)
        assertFalse(s.isActive(Metric.FAN_DUTY))
        repeat(200) { i -> s.next(60_000L + i * 100, 150.0)?.let { assertTrue(it != Metric.FAN_DUTY); s.markPolled(it, 60_000L + i * 100) } }
    }
}
