package com.thermoguard.obd.core.burst

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BurstStatsTest {

    private fun s(at: Long, cmd: String, v: Double?) = BurstSample(at, cmd, v, null, null)

    @Test fun knownValues() {
        val ev = 100_000L
        val samples = listOf(
            s(ev - 4_000, BurstPlan.GEN_FC, 30.0), s(ev - 1_000, BurstPlan.GEN_FC, 40.0),
            s(ev + 2_000, BurstPlan.GEN_FC, 60.0), s(ev + 8_000, BurstPlan.GEN_FC, 70.0),
            s(ev - 2_000, BurstPlan.LOAD, 25.0), s(ev + 3_000, BurstPlan.LOAD, 30.0),
            s(ev - 3_000, BurstPlan.ECU_V, 14.0), s(ev - 1_000, BurstPlan.ECU_V, 14.2),
            s(ev + 1_000, BurstPlan.ECU_V, 13.5), s(ev + 5_000, BurstPlan.ECU_V, 13.9),
            s(ev - 1_000, BurstPlan.GEN_V, 14.4), s(ev + 1_000, BurstPlan.GEN_V, 14.1),
            s(ev - 1_000, BurstPlan.RPM, 700.0), s(ev + 4_000, BurstPlan.RPM, 760.0),
            // Fuera de la ventana o sin valor: no cuentan.
            s(ev - 6_000, BurstPlan.GEN_FC, 999.0), s(ev + 11_000, BurstPlan.GEN_FC, 999.0), s(ev + 1_000, BurstPlan.GEN_FC, null),
        )
        val r = BurstStatsCalc.compute(ev, samples)
        assertEquals(30.0, r.genFcDeltaPct!!, 1e-9)
        assertEquals(5.0, r.loadDeltaPct!!, 1e-9)
        assertEquals(0.6, r.ecuVoltDropV!!, 1e-9)
        assertEquals(0.3, r.genVoltDropV!!, 1e-9)
        assertEquals(60.0, r.rpmDelta!!, 1e-9)
    }

    @Test fun nullWhenOneSideIsEmpty() {
        val ev = 100_000L
        val r = BurstStatsCalc.compute(ev, listOf(
            s(ev - 1_000, BurstPlan.GEN_FC, 30.0),
            s(ev + 1_000, BurstPlan.ECU_V, 13.5),
            s(ev - 1_000, BurstPlan.RPM, 700.0), s(ev + 1_000, BurstPlan.RPM, null),
        ))
        assertNull(r.genFcDeltaPct)
        assertNull(r.ecuVoltDropV)
        assertNull(r.rpmDelta)
        assertNull(r.loadDeltaPct)
        assertNull(r.genVoltDropV)
    }
}
