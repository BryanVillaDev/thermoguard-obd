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
        assertTrue("RPM ${counts[Metric.RPM]}", counts.getValue(Metric.RPM) in 30..41)
        // Con todo activo a 150 ms el adaptador va justo: las secundarias se estiran (hasta 4 veces), sin desaparecer.
        assertTrue("VPWR ${counts[Metric.ECU_VOLTAGE]}", counts.getValue(Metric.ECU_VOLTAGE) in 5..25)
        assertTrue("OIL ${counts[Metric.OIL_TEMP]}", counts.getValue(Metric.OIL_TEMP) in 1..8)
        assertTrue(counts.getValue(Metric.COOLANT) > counts.getValue(Metric.RPM))
    }

    @Test fun slowAdapterStretchesSecondariesOnly() {
        val s = PollingScheduler(all)
        assertEquals(1500L, s.intervalFor(Metric.RPM, 150.0))
        // RPM, velocidad y ventilador ceden poco; el resto se estira primero.
        assertEquals(1995L, s.intervalFor(Metric.RPM, 600.0))
        assertEquals(1995L, s.intervalFor(Metric.FAN_DUTY, 5_000.0))
        assertEquals(16000L, s.intervalFor(Metric.GEN_V, 600.0))
        assertEquals(8000L, s.intervalFor(Metric.ENGINE_LOAD, 5_000.0))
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
        val before = Metric.entries.filter { it.experimentalDid == null }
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
        val s = PollingScheduler(Metric.entries.filter { it.experimentalDid == null })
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
        // ~1,5 s y ~2,5 s; pueden atrasarse (ceden ante el refrigerante), nunca adelantarse.
        assertTrue("FAN_DUTY ${counts[Metric.FAN_DUTY]}", counts.getValue(Metric.FAN_DUTY) in 20..40)
        assertTrue("AC_STATE ${counts[Metric.AC_STATE]}", counts.getValue(Metric.AC_STATE) in 5..24)
        s.setActive(Metric.FAN_DUTY, false)
        assertFalse(s.isActive(Metric.FAN_DUTY))
        repeat(200) { i -> s.next(60_000L + i * 100, 150.0)?.let { assertTrue(it != Metric.FAN_DUTY); s.markPolled(it, 60_000L + i * 100) } }
    }

    /**
     * Con todo activo (ATF, ventilador, alternador, compresor) y el costo real de cada lectura, ninguna metrica se
     * queda sin turno, el refrigerante sigue dentro de 1 s y las prioritarias van mas seguido que las secundarias.
     */
    @Test fun noSecondaryStarvesWithEverythingActive() {
        for (latency in listOf(80.0, 150.0, 300.0)) {
            val s = PollingScheduler(Metric.entries.toList())
            val last = mutableMapOf<Metric, Long>()
            val maxGap = mutableMapOf<Metric, Long>()
            val counts = mutableMapOf<Metric, Int>()
            var now = 0L
            while (now < 300_000) {
                val m = s.next(now, latency)
                if (m == null) { now += 20; continue }
                s.markPolled(m, now)
                // La primera ronda (nada leido aun) es una rafaga: se mide despues de 15 s.
                if (now > 15_000) last[m]?.let { maxGap[m] = maxOf(maxGap[m] ?: 0, now - it) }
                last[m] = now
                counts[m] = (counts[m] ?: 0) + 1
                now += (latency * if (m.multiCommand) 3 else 1).toLong()
            }
            val gaps = Metric.entries.filter { it != Metric.DISTANCE_SINCE_CLEAR }.map { m ->
                "$m ${maxGap[m]}/${s.intervalFor(m, latency)}"
            }
            for (m in Metric.entries) {
                assertTrue("latencia $latency: $m nunca se leyo", (counts[m] ?: 0) > 0)
                if (m != Metric.DISTANCE_SINCE_CLEAR) {
                    // Prioritarias cerca de su ritmo; secundarias atrasadas si hace falta, pero nunca abandonadas.
                    val limit = s.intervalFor(m, latency) * if (m in PollingScheduler.PRIMARY) 3 else 6
                    assertTrue("latencia $latency: $m espero ${maxGap[m]} ms (limite $limit) $gaps", (maxGap[m] ?: 0) <= limit)
                }
            }
            assertTrue("latencia $latency: refrigerante ${maxGap[Metric.COOLANT]}", maxGap.getValue(Metric.COOLANT) <= 1_000 + 3 * latency.toLong())
            assertTrue(counts.getValue(Metric.FAN_DUTY) > counts.getValue(Metric.GEN_V))
            assertTrue(counts.getValue(Metric.RPM) > counts.getValue(Metric.ECU_VOLTAGE))
        }
    }
}
