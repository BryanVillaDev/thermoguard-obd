package com.thermoguard.obd.core.obd.lab

import com.thermoguard.obd.core.obd.Elm327Parser
import com.thermoguard.obd.core.obd.RawExchange
import com.thermoguard.obd.core.thermal.ThermalState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class GuidedTestTest {

    private val idle = BaseSample(coolantC = 90.0, rpm = 760.0, speedKmh = 0.0, loadPct = 22.0, ecuV = 11.6, atrvV = 14.1,
        at = mapOf("coolant_temp_c" to 9_900L, "rpm" to 9_500L))
    private val ok = LabResult(ValidationStatus.CANDIDATE_DECODED, "")

    /** El laboratorio ya vio responder FAN_DUTY, AC_STATE, GEN_V y GEN_FC (TFT no). */
    private fun lab() = LabState(candidates = listOf("PCM_03B9", "PCM_099B", "PCM_16E9", "PCM_16E8").associateWith { CandidateState(ok, 0, "") })

    private fun start(s: LabState = lab(), base: BaseSample = idle, park: Boolean = true, brake: Boolean = true, thermal: ThermalState = ThermalState.STABLE) =
        s.startGuided(LabSafety.blockReason(base.speedKmh, true, thermal), park, brake, base, 10_000)

    private fun query(s: LabState, key: String, raw: String, at: Long): LabState {
        val c = MazdaLabCatalog.byKey.getValue(key)
        val x = RawExchange(c.command, Elm327Parser.parse(raw, c.command), raw, at)
        return s.onQuery(key, listOf(x to LabClassifier.classify(c, x.response)), idle.copy(at = mapOf("coolant_temp_c" to at - 100)))
    }

    @Test fun doesNotStartMovingWithoutCheckboxesOrEngine() {
        assertFalse(start(base = idle.copy(speedKmh = 3.0)).active)
        assertEquals("Vehículo en movimiento", start(base = idle.copy(speedKmh = 3.0)).message)
        assertFalse(start(base = idle.copy(speedKmh = null)).active)
        assertFalse(start(park = false).active)
        assertTrue(start(park = false).message!!.contains("P"))
        assertFalse(start(brake = false).active)
        assertTrue(start(brake = false).message!!.contains("freno"))
        assertFalse(start(base = idle.copy(rpm = 350.0)).active)
        assertFalse(start(thermal = ThermalState.WARNING).active)
        // Sin candidatos que hayan respondido no hay nada que registrar.
        assertFalse(start(s = LabState()).active)
        val s = start()
        assertTrue(s.active)
        assertEquals(LabMode.GUIDED, s.mode)
        assertEquals(listOf("PCM_099B", "PCM_03B9", "PCM_16E9", "PCM_16E8"), s.guided!!.keys)
        // Lo que ya respondio en el tablero tambien cuenta.
        assertEquals(listOf("PCM_099B"), start(s = LabState(), base = idle).let {
            LabState().startGuided(null, true, true, idle, 0, dashboardPositives = setOf("PCM_099B")).guided!!.keys
        })
    }

    @Test fun oneExperimentalQueryPerSecondAtMost() {
        var s = start()
        val (s1, t1) = s.take(20_000)
        assertEquals(LabTask.Query("PCM_099B"), t1)
        assertNull(s1.take(20_500).second)
        val (s2, t2) = s1.take(21_000)
        assertEquals(LabTask.Query("PCM_03B9"), t2)
        s = s2
        assertNotNull(s.take(22_000).second)
    }

    @Test fun suspendsOnThermalWarningAndKeepsPhases() {
        var s = start()
        s = s.guidedPhase(AcPhase.AC_OFF, 11_000)
        s = query(s, "PCM_03B9", "7E8056203B90000\r\r", 12_000)
        s = s.gate(LabSafety.blockReason(0.0, true, ThermalState.WARNING), 13_000)
        assertFalse(s.active)
        assertTrue(s.message!!.startsWith("Suspendido"))
        val t = s.guidedTests.single()
        assertEquals(13_000L, t.endedAt)
        assertTrue(t.endReason!!.contains("advertencia"))
        assertEquals(PhaseRecord(AcPhase.AC_OFF, 11_000, 13_000), t.phases.single())
        // Movimiento o perdida de comunicacion tambien.
        assertFalse(start().gate(LabSafety.blockReason(4.0, true, ThermalState.STABLE)).active)
        assertFalse(start().gate(LabSafety.blockReason(0.0, false, ThermalState.STABLE)).active)
    }

    @Test fun phasesHaveTimesSamplesAndJsonKeepsRawFrames() {
        var s = start()
        s = s.guidedPhase(AcPhase.AC_OFF, 11_000)
        s = query(s, "PCM_099B", "7E80562099B0000\r\r", 12_000)
        s = query(s, "PCM_03B9", "7E8056203B90000\r\r", 13_000)
        s = s.guidedPhase(AcPhase.AC_ON, 71_000) // cierra la anterior
        s = query(s, "PCM_099B", "7E80562099B0100\r\r", 72_000)
        s = query(s, "PCM_03B9", "7E8056203B93000\r\r", 73_000)
        s = query(s, "PCM_16E8", "7E8056216E85311\r\r", 74_000)
        s = s.guidedPhase(AcPhase.DEFROST, 100_000)
        s = s.guidedClosePhase(130_000)
        s = s.stop("Terminada por el usuario", 140_000)
        val t = s.guidedTests.single()
        assertEquals(listOf(
            PhaseRecord(AcPhase.AC_OFF, 11_000, 71_000), PhaseRecord(AcPhase.AC_ON, 71_000, 100_000), PhaseRecord(AcPhase.DEFROST, 100_000, 130_000),
        ), t.phases)
        assertEquals(listOf(AcPhase.AC_OFF, AcPhase.AC_OFF, AcPhase.AC_ON, AcPhase.AC_ON, AcPhase.AC_ON), t.samples.map { it.phase })
        assertEquals("7E80562099B0100\r\r", t.samples[2].raw)
        assertEquals(140_000L, t.endedAt)

        val summary = GuidedTests.summary(t)
        assertEquals(0.0, summary[0].stats.getValue("AC_STATE").max, 0.0)
        assertEquals(1.0, summary[1].stats.getValue("AC_STATE").mean, 0.0)
        assertEquals(0x3000 * 40.0 / 13107, summary[1].stats.getValue("FAN_DUTY_%").max, 1e-9)
        assertEquals(64.9, summary[1].stats.getValue("GEN_FC_%").mean, 0.05)
        assertEquals(90.0, summary[1].stats.getValue("ECT_C").mean, 0.0)
        assertTrue(summary[2].stats.isEmpty())

        val json = LabExport.json(s, "Mazda 3", ZoneOffset.UTC, 0)
        assertTrue(json.contains("\"guided_tests\":[{"))
        assertTrue(json.contains("\"raw_response\":\"7E80562099B0100\\r\\r\""))
        assertTrue(json.contains("\"raw_response\":\"7E8056216E85311\\r\\r\""))
        assertTrue(json.contains("\"phase\":\"AC_ON\""))
        assertTrue(json.contains("\"started_at\":\"1970-01-01T00:01:11Z\""))
        assertTrue(json.contains("\"park_confirmed_by_user\":true"))
        assertTrue(json.contains("\"acquired_at\":{\"coolant_temp_c\":\"1970-01-01T00:01:13.9Z\"}"))
        assertTrue(json.contains(GuidedTests.WARNING))
        assertFalse(json.contains("VEHICLE_VALIDATED"))
    }
}
