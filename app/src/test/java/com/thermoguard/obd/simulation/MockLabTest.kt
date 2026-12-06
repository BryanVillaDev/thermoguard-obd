package com.thermoguard.obd.simulation

import com.thermoguard.obd.core.obd.Elm327Client
import com.thermoguard.obd.core.obd.ElmResponse
import com.thermoguard.obd.core.obd.Metric
import com.thermoguard.obd.core.obd.PidDecoder
import com.thermoguard.obd.core.obd.lab.BaseSample
import com.thermoguard.obd.core.obd.lab.IdContext
import com.thermoguard.obd.core.obd.lab.IdStep
import com.thermoguard.obd.core.obd.lab.LabClassifier
import com.thermoguard.obd.core.obd.lab.LabState
import com.thermoguard.obd.core.obd.lab.MazdaLabCatalog
import com.thermoguard.obd.core.obd.lab.ValidationStatus
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** El simulador habla ISO-TP con ATH1 como un ELM327: identificacion y candidatos de punta a punta. */
class MockLabTest {

    @Test fun identificationAndCandidatesThroughTheSimulator() = runTest {
        val clock = { testScheduler.currentTime }
        val t = MockObdTransport(SimulatedVehicle(SimScenario.STABLE_94, 1.0, clock)).apply { open() }
        val c = Elm327Client(t, clock)
        val init = c.initialize()
        val ctx = IdContext(c.is11BitCan, false, c.detectSupportedPids(init.firstBitmap), c.probeAtf())
        var s = LabState()
        for (step in IdStep.entries) {
            val x = if (step.withHeaders) c.experimental(step.requestHeader, listOf(step.command)).single()
            else c.command(step.command).let { com.thermoguard.obd.core.obd.RawExchange(step.command, it, c.lastRaw, 0) }
            s = s.onIdentify(step, x, BaseSample(), ctx)
        }
        val id = s.identification!!
        assertEquals(listOf("7E8"), id.responders)
        assertEquals("SIMCAL-LF-0000", id.calibration["7E8"]) // multitrama reensamblada
        assertEquals("ECM-EngineControl", id.ecuName["7E8"])
        assertEquals("1234ABCD", id.cvn["7E8"])
        // El simulador respeta ATSH: 221E1C con 7E0 no lo contesta el TCM (que si contesta con 7E1).
        assertEquals(true, id.physicalAddressingHonored)

        val gen = MazdaLabCatalog.byKey.getValue("PCM_16E9")
        val r = LabClassifier.classify(gen, c.experimental("7E0", listOf(gen.command)).single().response)
        assertEquals(ValidationStatus.CANDIDATE_DECODED, r.status)
        assertTrue(r.values["GEN_V"]!! in 13.0..15.0)
        val fan = MazdaLabCatalog.byKey.getValue("PCM_03B9")
        val neg = LabClassifier.classify(fan, c.experimental("7E0", listOf(fan.command)).single().response)
        assertEquals(ValidationStatus.NEGATIVE_RESPONSE, neg.status)
        // El sondeo normal sigue sin cabeceras.
        assertTrue(PidDecoder.decodeResponse(Metric.COOLANT, c.command("0105")) != null)
        assertTrue((c.command("010C") as ElmResponse.Ok).lines.single().startsWith("410C"))
    }
}
