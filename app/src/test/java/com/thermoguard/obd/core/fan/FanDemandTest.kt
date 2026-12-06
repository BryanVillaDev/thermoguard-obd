package com.thermoguard.obd.core.fan

import com.thermoguard.obd.core.obd.ExperimentalGate.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FanDemandTest {

    private fun snap(pct: Double?, at: Long?, status: Status = Status.ACTIVE) = ExperimentalSnapshot(fanStatus = status, fanPct = pct, fanAt = at)

    @Test fun validZeroIsIdleAndStill() {
        val v = FanDemand.view(snap(0.0, 1_000), now = 2_000, ecuOnline = true)
        assertEquals(FanLook.IDLE, v.look)
        assertEquals(0f, v.spin)
        assertEquals("0 %", v.valueText)
    }

    @Test fun olderThanTenSecondsIsStale() {
        val v = FanDemand.view(snap(42.0, 0), now = 10_001, ecuOnline = true)
        assertEquals(FanLook.STALE, v.look)
        assertEquals("42 %", v.valueText)
        assertEquals(0f, v.spin)
        assertEquals(FanLook.ACTIVE, FanDemand.view(snap(42.0, 0), now = 10_000, ecuOnline = true).look)
    }

    @Test fun lostCommunicationIsUnknownNeverOff() {
        for (v in listOf(
            FanDemand.view(snap(0.0, 1_000), now = 2_000, ecuOnline = false),
            FanDemand.view(snap(0.0, 0), now = 30_001, ecuOnline = true),
            FanDemand.view(snap(55.0, 0), now = 31_000, ecuOnline = true),
            FanDemand.view(ExperimentalSnapshot(), now = 0, ecuOnline = true),
        )) {
            assertEquals(FanLook.UNKNOWN, v.look)
            assertEquals("Desconocido", v.look.label)
            assertEquals("--", v.valueText)
            assertEquals(0f, v.spin)
        }
        FanLook.entries.forEach { assertFalse(it.label, it.label.lowercase().contains("apagado")) }
        AcLook.entries.forEach { assertFalse(it.label, it.label.lowercase().contains("apagado")) }
        assertEquals(FanLook.NO_READING, FanDemand.view(snap(10.0, 1_000, Status.NO_READING), 2_000, true).look)
        assertEquals("Sin lectura de la PCM", FanLook.NO_READING.label)
    }

    @Test fun activeTimeAndSessionMaxAccumulate() {
        val s = FanSession()
        s.onReading(0, 0.0)
        s.onReading(2_500, 30.0) // el tramo previo era 0: no suma
        s.onReading(5_000, 64.0) // suma 2,5 s
        s.onReading(7_500, 10.0) // suma 2,5 s
        s.onReading(10_000, 0.0) // suma 2,5 s
        s.onReading(12_500, 0.0) // no suma
        assertEquals(7_500L, s.activeMs)
        assertEquals(64.0, s.maxPct!!, 0.0)
        s.onReading(15_000, 20.0)
        s.onGap() // sin comunicacion: el hueco no cuenta
        s.onReading(60_000, 20.0)
        s.onReading(70_000 + 50_000, 0.0) // un hueco enorme cuenta como mucho 10 s
        assertEquals(7_500L + 10_000L, s.activeMs)
    }

    @Test fun spinIsCappedAtHundredButNumberIsNot() {
        val v = FanDemand.view(snap(123.0, 1_000), now = 2_000, ecuOnline = true)
        assertEquals(FanLook.ACTIVE, v.look)
        assertEquals(1f, v.spin)
        assertEquals("123 %", v.valueText)
        assertTrue(v.outOfRange)
        assertEquals(0.42f, FanDemand.view(snap(42.0, 1_000), 2_000, true).spin, 1e-4f)
        assertFalse(FanDemand.view(snap(100.0, 1_000), 2_000, true).outOfRange)
    }

    @Test fun acStateNeedsFreshPositiveReading() {
        val base = ExperimentalSnapshot(acStatus = Status.ACTIVE, acValue = 1.0, acAt = 1_000)
        assertEquals(AcLook.ON, FanDemand.ac(base, 2_000, true))
        assertEquals(AcLook.OFF, FanDemand.ac(base.copy(acValue = 0.0), 2_000, true))
        assertEquals(AcLook.UNKNOWN, FanDemand.ac(base, 2_000, false))
        assertEquals(AcLook.UNKNOWN, FanDemand.ac(base, 20_000, true))
        assertEquals(AcLook.UNKNOWN, FanDemand.ac(base.copy(acValue = 2.0), 2_000, true))
        assertEquals(AcLook.UNKNOWN, FanDemand.ac(base.copy(acStatus = Status.NO_READING), 2_000, true))
        assertNotEquals(AcLook.ON.label, AcLook.OFF.label)
    }
}
