package com.thermoguard.obd.core.obd.lab

import com.thermoguard.obd.core.obd.ElmResponse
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

class LabStateTest {

    private val parked = BaseSample(coolantC = 92.0, rpm = 760.0, speedKmh = 0.0, loadPct = 21.0, ecuV = 14.1, atrvV = 13.9)
    private val ctx = IdContext(is11BitCan = true, is29BitCan = false, supportedPids = setOf(0x05, 0x0C, 0x0D), atfHeader = "7E1")

    private fun x(cmd: String, raw: String, at: Long = 1_000) = RawExchange(cmd, Elm327Parser.parse(raw, cmd), raw, at)

    /** Identificacion completa con la PCM respondiendo en 7E8 (y el TCM verificado por el ATF en 7E1). */
    private fun identified(): LabState {
        var s = LabState().requestIdentify(null)
        s = s.onIdentify(IdStep.ATI, x("ATI", "ELM327 v1.5\r\r"), parked, ctx)
        s = s.onIdentify(IdStep.ATDPN, x("ATDPN", "A6\r\r"), parked, ctx)
        s = s.onIdentify(IdStep.ADDRESSING, x("0100", "7E8064100BE3FA813\r\r"), parked, ctx)
        return s.stop()
    }

    private fun decoded(s: LabState, key: String, raw: String, at: Long = 2_000): LabState {
        val c = MazdaLabCatalog.byKey.getValue(key)
        val ex = x(c.command, raw, at)
        return s.onQuery(key, listOf(ex to LabClassifier.classify(c, ex.response)), parked)
    }

    @Test fun discoveryDoesNotStartWhileMoving() {
        val block = LabSafety.blockReason(speedKmh = 30.0, ecuOnline = true, thermal = ThermalState.STABLE)
        assertNotNull(block)
        val s = LabState().requestDiscovery(block)
        assertFalse(s.active)
        assertEquals(block, s.message)
        assertNull(s.take(10_000).second)
        // Sin velocidad reciente tampoco: no se puede confirmar que este detenido.
        assertNotNull(LabSafety.blockReason(null, true, ThermalState.STABLE))
        assertNull(LabSafety.blockReason(0.0, true, ThermalState.STABLE))
        assertNull(LabSafety.blockReason(0.0, true, ThermalState.ELEVATED))
    }

    @Test fun suspendsWhenMovingOrThermalWarningOrCommLost() {
        val running = LabState().requestDiscovery(null)
        assertTrue(running.active)
        for (block in listOf(
            LabSafety.blockReason(4.0, true, ThermalState.STABLE),
            LabSafety.blockReason(0.0, true, ThermalState.WARNING),
            LabSafety.blockReason(0.0, true, ThermalState.CRITICAL),
            LabSafety.blockReason(0.0, false, ThermalState.STABLE),
            LabSafety.blockReason(0.0, true, ThermalState.CONNECTION_LOST),
        )) {
            val s = running.gate(block)
            assertFalse(block, s.active)
            assertTrue(s.pending.isEmpty())
            assertTrue(s.message!!.startsWith("Suspendido"))
            assertNull(s.take(100_000).second)
        }
        assertTrue(running.gate(null).active)
    }

    @Test fun discoveryIdentifiesFirstAndPacesQueries() {
        var s = LabState().requestDiscovery(null)
        assertEquals(IdStep.entries.size + MazdaLabCatalog.candidates.size, s.total)
        val (s1, t1) = s.take(10_000)
        assertEquals(LabTask.Identify(IdStep.ATI), t1)
        assertNull(s1.take(10_500).second) // menos de 1 s despues
        assertNotNull(s1.take(11_000).second)
    }

    @Test fun unverifiedAddressingIsNotQueried() {
        // Solo 7E8 respondio y el ATF no: el TCM no se consulta.
        var s = identified().copy(identification = identified().identification!!.copy(atfHeader = null)).requestDiscovery(null)
        val keys = mutableListOf<String>()
        var now = 10_000L
        while (s.active) {
            val (n, t) = s.take(now)
            s = n
            if (t is LabTask.Query) keys += t.key
            now += 1_000
        }
        assertFalse(keys.any { it.startsWith("TCM_") })
        assertFalse("0167 no esta en los bitmaps", "PCM_0167" in keys)
        assertTrue("PCM_03B9" in keys)
        assertTrue(s.candidates.getValue("TCM_1E1C").result.detail.contains("no respondió"))
        assertEquals(ValidationStatus.NOT_TESTED, s.status("TCM_1E1C"))
    }

    @Test fun can29BitDisablesPhysicalHeaders() {
        val id = identified().identification!!.copy(is11BitCan = false, is29BitCan = true)
        assertNotNull(LabState(identification = id).skipReason(MazdaLabCatalog.byKey.getValue("PCM_16E9")))
    }

    @Test fun nothingBecomesValidatedAutomatically() {
        var s = decoded(identified(), "PCM_03B9", "7E8056203B94CCD")
        assertEquals(ValidationStatus.CANDIDATE_DECODED, s.status("PCM_03B9"))
        s = s.startLive(setOf("PCM_03B9"), null)
        repeat(20) { i -> s = decoded(s, "PCM_03B9", "7E8056203B94CCD", 3_000L + i * 2_000) }
        assertEquals(ValidationStatus.CANDIDATE_DECODED, s.status("PCM_03B9"))
        assertTrue(s.validations.isEmpty())
        // Sin nota no se valida; con nota, si (y solo ese).
        assertEquals(ValidationStatus.CANDIDATE_DECODED, s.markValidated("PCM_03B9", "  ", 9_000).status("PCM_03B9"))
        val v = s.markValidated("PCM_03B9", "Contrastado con FORScan", 9_000)
        assertEquals(ValidationStatus.VEHICLE_VALIDATED, v.status("PCM_03B9"))
        assertEquals(ValidationStatus.CANDIDATE_DECODED, v.clearValidation("PCM_03B9").status("PCM_03B9"))
        // Un candidato que no respondio no se puede validar.
        val neg = decoded(s, "PCM_16E8", "7E8037F2231")
        assertEquals(ValidationStatus.NEGATIVE_RESPONSE, neg.markValidated("PCM_16E8", "nota", 9_000).status("PCM_16E8"))
    }

    @Test fun liveModeIsLimitedToOneQueryEvery2s() {
        var s = decoded(identified(), "PCM_03B9", "7E8056203B94CCD").let { decoded(it, "PCM_16E9", "7E8056216E90072") }
        s = s.startLive(setOf("PCM_03B9", "PCM_16E9", "PCM_16E8"), null)
        assertEquals(setOf("PCM_03B9", "PCM_16E9"), s.live) // 16E8 no respondio
        val (a, t1) = s.take(20_000)
        assertNotNull(t1)
        assertNull(a.take(21_500).second)
        val (_, t2) = a.take(22_000)
        assertNotNull(t2)
        assertTrue(t1 != t2)
    }

    @Test fun liveCorrelatesMarkersWithExperimentalValues() {
        var s = decoded(identified(), "PCM_03B9", "7E8056203B94CCD").startLive(setOf("PCM_03B9"), null)
        s = decoded(s, "PCM_03B9", "7E8056203B94CCD", 30_000)
        assertEquals(60.0, s.points.last().values.getValue("PCM_03B9.FAN_DUTY"), 0.01)
        s = s.addMarker(MarkerType.FAN_ON, null, null, parked, 31_000)
        assertEquals(60.0, s.markers.single().candidates.getValue("PCM_03B9.FAN_DUTY"), 0.01)
        // En movimiento no se guardan marcadores.
        val moving = s.addMarker(MarkerType.FAN_OFF, null, null, parked.copy(speedKmh = 12.0), 32_000)
        assertEquals(1, moving.markers.size)
        assertEquals(1, s.addMarker(MarkerType.MULTIMETER, null, null, parked, 33_000).markers.size) // sin valor
    }

    @Test fun identificationDecodesModeNine() {
        var s = identified()
        // 0904 multitrama: 49 04 01 + 16 bytes ASCII ("EFG1-18-881-A" relleno con ceros) = 19 bytes.
        val calid = "7E81013490401454647\r7E821312D31382D3838\r7E822312D4100000000\r"
        s = s.onIdentify(IdStep.CALID, x("0904", calid), parked, ctx)
        assertEquals("EFG1-18-881-A", s.identification!!.calibration["7E8"])
        s = s.onIdentify(IdStep.CVN, x("0906", "7E8074906011234ABCD\r"), parked, ctx)
        assertEquals("1234ABCD", s.identification!!.cvn["7E8"])
        assertEquals(listOf("7E8"), s.identification!!.responders)
        assertTrue(s.identification!!.verified(LabEcu.PCM))
        assertTrue(s.identification!!.verified(LabEcu.TCM)) // por el ATF en 7E1
    }

    @Test fun exportHasColumnsAndNoFullVin() {
        val vin = "JM1BL1H58A1234567"
        var s = decoded(identified(), "PCM_1103", "7E80462110304")
        s = decoded(s, "PCM_16E8", "7E8037F2231")
        s = s.addMarker(MarkerType.MECHANIC_NOTE, null, "VIN del carro $vin, ventilador gira", parked, 5_000)
        s = s.addMarker(MarkerType.MULTIMETER, 14.02, null, parked, 6_000)
        val csv = LabExport.csv(s, ZoneOffset.UTC)
        val json = LabExport.json(s, "Mazda 3 BL", ZoneOffset.UTC, now = 7_000)
        for (out in listOf(csv, json)) {
            assertFalse(out.contains(vin))
            assertTrue(out.contains("JM1**************"))
        }
        val lines = csv.trimEnd('\n').split('\n')
        assertEquals(LabExport.CSV_HEADER, lines.first())
        assertEquals(19, LabExport.CSV_HEADER.split(',').size)
        // 221103 trae dos senales: una fila por senal, con su formula; la trama original tal cual.
        assertTrue(csv.contains("FAN1_SW = bit (0 apagado, 1 encendido) on/off"))
        assertTrue(csv.contains("1.0000"))
        assertTrue(csv.contains("NEGATIVE_RESPONSE"))
        assertTrue(csv.contains("7E80462110304"))
        assertTrue(csv.contains("Medición de multímetro: 14.020"))
        // Valores ausentes vacios, nunca 0: el marcador no tiene comando ni respuesta.
        val marker = lines.first { it.contains("multímetro") }
        assertTrue(marker.contains(",,,,,,,,,"))
        assertTrue(json.contains("\"source\":\"https://github.com/OBDb/Mazda-3/blob/"))
        assertTrue(json.contains("\"validation_status\":\"CANDIDATE_DECODED\""))
        assertTrue(json.contains("\"raw_response\":\"7E8037F2231\""))
        assertTrue(json.startsWith("{") && json.endsWith("}"))
    }

    @Test fun hexFramesAreNotMistakenForVin() {
        assertEquals("7E8066216E9007200", VinMask.mask("7E8066216E9007200"))
        assertEquals("JM1**************", VinMask.mask("JM1BL1H58A1234567"))
    }

    @Test fun adapterErrorsKeepRawEvidence() {
        val c = MazdaLabCatalog.byKey.getValue("PCM_0967")
        val ex = RawExchange(c.command, ElmResponse.Error(com.thermoguard.obd.core.obd.ElmError.NO_DATA, "NO DATA\r\r"), "NO DATA\r\r", 4_000)
        val s = identified().onQuery(c.key, listOf(ex to LabClassifier.classify(c, ex.response)), parked)
        assertEquals("NO DATA\r\r", s.evidence.last().raw)
        assertEquals(ValidationStatus.NO_DATA, s.status(c.key))
    }
}
