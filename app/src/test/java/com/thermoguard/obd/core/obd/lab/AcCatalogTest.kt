package com.thermoguard.obd.core.obd.lab

import com.thermoguard.obd.core.obd.Elm327Client
import com.thermoguard.obd.core.obd.Elm327Parser
import com.thermoguard.obd.core.obd.ElmError
import com.thermoguard.obd.core.obd.ElmResponse
import com.thermoguard.obd.core.obd.RawExchange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Candidatos A/C de OBDb Mazda-3 (commit fijado), lista cerrada y comprobacion de cabecera fisica. */
class AcCatalogTest {

    private val acKeys = listOf("PCM_099B", "PCM_0393", "PCM_0604", "PCM_9800", "PCM_03E5", "PCM_1101", "PCM_1104")
    private fun cand(k: String) = MazdaLabCatalog.byKey.getValue(k)
    private fun classify(k: String, raw: String) = LabClassifier.classify(cand(k), Elm327Parser.parse(raw + "\r\r", cand(k).command))

    @Test fun everyAcCandidateHasObdbLineSourceEvidenceAndFilter() {
        val line = Regex("""^https://github\.com/OBDb/Mazda-3/blob/${MazdaLabCatalog.OBDB_COMMIT}/signalsets/v3/default\.json#L\d+(-L\d+)?$""")
        for (k in acKeys) {
            val c = cand(k)
            assertTrue("$k: ${c.source}", line.matches(c.source))
            assertTrue(k, c.blEvidence.isNotBlank())
            assertTrue(k, c.blEvidence.contains("command_support.yaml#L"))
            assertTrue(k, c.obdbFilter.isNotBlank())
            assertTrue(k, c.acRole != null)
            assertEquals(k, LabEcu.PCM, c.ecu)
            assertEquals("7E0", c.ecu.requestHeader)
            assertEquals("7E8", c.ecu.responseHeader)
        }
    }

    @Test fun definitionsMatchObdb() {
        assertEquals("22099B", cand("PCM_099B").command)
        assertEquals(AcRole.COMPRESSOR, cand("PCM_099B").acRole) // "A/C compressor, state"
        assertTrue(cand("PCM_099B").source.endsWith("#L627-L630"))
        assertFalse(cand("PCM_099B").outsideBlGeneration)
        // Casos de prueba de OBDb: 7E80562099B0000 = 0 (2011) y 7E80562099B0100 = 1 (2013).
        assertEquals(0.0, classify("PCM_099B", "7E80562099B0000").values["AC_STATE"]!!, 0.0)
        assertEquals(1.0, classify("PCM_099B", "7E80562099B0100").values["AC_STATE"]!!, 0.0)
        // 0x022A = 554 -> 554 x 245251 / 845473 = 160,70 psi (ejemplo de Pelican/OBDb).
        assertEquals(160.70, classify("PCM_0393", "7E805620393022A").values["AC_P"]!!, 0.01)
        assertTrue(cand("PCM_0393").outsideBlGeneration) // from 2014
        assertTrue(cand("PCM_9800").outsideBlGeneration)
        assertEquals(-2.0, classify("PCM_0604", "7E805620604FFFE").values["AC_REFRIG_P"]!!, 0.0)
        assertEquals(2.5, classify("PCM_9800", "7E8056298000A00").values["AC_P_SENS_V"]!!, 1e-9)
        assertEquals(12207.0 * 1000 / 2500000, classify("PCM_03E5", "7E8056203E503E8").values["AC_LOAD_SIG_V"]!!, 1e-9)
        // ACCS_SW: bix 7 de OBDb = mascara 0x01, numerando desde el bit mas significativo.
        assertEquals(1.0, classify("PCM_1101", "7E80462110101").values["ACCS_SW"]!!, 0.0)
        assertEquals(0.0, classify("PCM_1101", "7E804621101FE").values["ACCS_SW"]!!, 0.0)
        assertEquals(AcRole.COMPRESSOR, cand("PCM_1101").acRole) // "A/C relay"
        assertTrue(cand("PCM_1101").outsideBlGeneration) // to 2009
        assertEquals(AcRole.REQUEST, cand("PCM_1104").acRole)
    }

    @Test fun pid1104StaysForDiscoveryButNeverPolls() {
        val c = cand("PCM_1104")
        assertFalse(c.pollable)
        assertTrue(MazdaLabCatalog.candidates.filter { !it.pollable }.map { it.key } == listOf("PCM_1104"))
        assertTrue(LabState().requestDiscovery(null).pending.contains(LabTask.Query("PCM_1104")))
        assertFalse("PCM_1104" in GuidedTests.SIGNAL_KEYS)
        // Aunque respondiera, el monitoreo en vivo no lo acepta.
        val ok = LabResult(ValidationStatus.CANDIDATE_DECODED, "")
        val s = LabState(candidates = mapOf("PCM_1104" to CandidateState(ok, 0, ""), "PCM_099B" to CandidateState(ok, 0, "")))
        assertEquals(setOf("PCM_099B"), s.startLive(setOf("PCM_1104", "PCM_099B"), null).live)
        assertEquals("Elija candidatos que hayan respondido positivamente", s.startLive(setOf("PCM_1104"), null).message)
    }

    @Test fun readOnlyAcceptsAcDidsAndRejectsActuatorsAndSessions() {
        listOf("22099B", "220393", "220604", "229800", "2203E5", "221101", "221104", "2203B9", "2216E9", "2216E8")
            .forEach { assertTrue(it, Elm327Client.isReadOnly(it)) }
        listOf("2F", "2F099B0301", "31", "3101FF00", "3B", "3B9800", "1003", "10 03", "14", "14FFFFFF", "04", "2700", "ATCV1260", "220998", "1101")
            .forEach { assertFalse(it, Elm327Client.isReadOnly(it)) }
    }

    private val ctx = IdContext(is11BitCan = true, is29BitCan = false, supportedPids = setOf(0x05), atfHeader = "7E1")
    private fun x(raw: String) = RawExchange("221E1C", Elm327Parser.parse(raw, "221E1C"), raw, 5_000)

    @Test fun physicalHeaderCheckWithRealTcmAnswer() {
        // 5-dic-2026: 221E1C con ATSH7E0 lo contesto 7E9 (TCM) con datos vivos.
        val (honored, detail) = IdDecoder.physicalHeader(x("7E905621E1C030D\r\r").response, ctx)
        assertEquals(false, honored)
        assertTrue(detail.contains("7E9"))
        val s = LabState(identification = Identification(responders = listOf("7E8", "7E9"), is11BitCan = true))
            .onIdentify(IdStep.PHYSICAL_HEADER, x("7E905621E1C030F\r\r"), BaseSample(), ctx)
        assertEquals(false, s.identification!!.physicalAddressingHonored)
        assertEquals("7E0", s.evidence.last().requestHeader)
        val json = LabExport.json(s, "Mazda 3", java.time.ZoneOffset.UTC, 0)
        assertTrue(json.contains("\"physical_addressing_honored\":false"))
        assertTrue(json.contains(LabExport.PHYSICAL_HEADER_NOTE))
        // Contesta solo la PCM: se respeta. NO DATA solo concluye si el TCM ya contesto 1E1C con 7E1.
        assertEquals(true, IdDecoder.physicalHeader(x("7E8037F2231\r\r").response, ctx).first)
        assertEquals(true, IdDecoder.physicalHeader(ElmResponse.Error(ElmError.NO_DATA, ""), ctx).first)
        assertNull(IdDecoder.physicalHeader(ElmResponse.Error(ElmError.NO_DATA, ""), ctx.copy(atfHeader = null)).first)
        assertNull(IdDecoder.physicalHeader(ElmResponse.Error(ElmError.TIMEOUT, ""), ctx).first)
    }

    @Test fun physicalHeaderStepRunsAfterTcmIsVerifiedOrIsSkipped() {
        assertEquals(IdStep.entries.last(), IdStep.PHYSICAL_HEADER)
        assertTrue(IdStep.entries.indexOf(IdStep.PHYSICAL_HEADER) > IdStep.entries.indexOf(IdStep.ADDRESSING))
        assertEquals("7E0", IdStep.PHYSICAL_HEADER.requestHeader)
        assertTrue(Elm327Client.isReadOnly(IdStep.PHYSICAL_HEADER.command))
        // Sin TCM verificado no se envia: queda como "No aplica".
        var s = LabState(identification = Identification(responders = listOf("7E8"), is11BitCan = true), mode = LabMode.IDENTIFYING,
            pending = listOf(LabTask.Identify(IdStep.PHYSICAL_HEADER)), total = 1)
        val (next, task) = s.take(10_000)
        assertNull(task)
        assertTrue(next.identification!!.entries.single().decoded.startsWith("No aplica"))
        assertNull(next.identification!!.physicalAddressingHonored)
        // Con el TCM en los que respondieron, si se envia.
        s = s.copy(identification = Identification(responders = listOf("7E8", "7E9"), is11BitCan = true))
        assertEquals(LabTask.Identify(IdStep.PHYSICAL_HEADER), s.take(10_000).second)
    }
}
