package com.thermoguard.obd.core.telemetry

import com.thermoguard.obd.core.obd.Metric
import org.junit.Assert.assertEquals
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
}
