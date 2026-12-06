package com.thermoguard.obd.core.obd.lab

import com.thermoguard.obd.core.obd.ElmError
import com.thermoguard.obd.core.obd.ElmResponse
import com.thermoguard.obd.core.obd.Elm327Parser
import com.thermoguard.obd.core.obd.SupportedPids
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LabClassifierTest {

    private fun cand(key: String) = MazdaLabCatalog.byKey.getValue(key)

    /** Como llega del adaptador: texto crudo hasta el prompt, interpretado por el parser de la app. */
    private fun classify(key: String, raw: String) = LabClassifier.classify(cand(key), Elm327Parser.parse(raw, cand(key).command))

    @Test fun fanDutyBigEndianExample() {
        val r = classify("PCM_03B9", "7E8056203B94CCD\r\r")
        assertEquals(ValidationStatus.CANDIDATE_DECODED, r.status)
        assertEquals("7E8", r.responseHeader)
        assertEquals(listOf(0x4C, 0xCD), r.payload)
        // 0x4CCD = 19661; 19661 x 40 / 13107 = 60,0
        assertEquals(60.0, r.values["FAN_DUTY"]!!, 0.01)
    }

    @Test fun spacesAndLineBreaksAreAccepted() {
        val r = classify("PCM_03B9", "\r\n7E8 05 62 03 B9 4C CD \r\n\r\n")
        assertEquals(60.0, r.values["FAN_DUTY"]!!, 0.01)
        assertEquals(listOf(0x05, 0x62, 0x03, 0xB9, 0x4C, 0xCD), r.frames.single().bytes)
    }

    @Test fun obdbSamplesFromThe2011Bl() {
        // Respuestas de tests/test_cases/2011 en OBDb Mazda-3.
        assertEquals(14.25, classify("PCM_16E9", "7E8056216E90072").values["GEN_V"]!!, 1e-9)
        assertEquals(31.07347, classify("PCM_16E8", "7E8056216E827C6").values["GEN_FC"]!!, 1e-4)
        assertEquals(48.8125, classify("TCM_1E1C", "7E905621E1C030D").values["TFT"]!!, 1e-9)
    }

    @Test fun multiFrameIsReassembled() {
        // Primera trama (10 0A) y consecutiva (21) con relleno: el payload se corta en la longitud ISO-TP.
        val r = classify("PCM_16E9", "7E8100A6216E90072AA\r7E821BBCCDDEE000000\r")
        assertEquals(ValidationStatus.CANDIDATE_DECODED, r.status)
        assertEquals(listOf(0x62, 0x16, 0xE9, 0x00, 0x72, 0xAA, 0xBB, 0xCC, 0xDD, 0xEE), r.message)
        assertEquals(14.25, r.values["GEN_V"]!!, 1e-9)
        assertEquals(2, r.frames.size)
    }

    @Test fun brokenSequenceIsInvalid() {
        val r = classify("PCM_16E9", "7E8100A6216E90072AA\r7E822BBCCDDEE000000\r")
        assertEquals(ValidationStatus.INVALID_PAYLOAD, r.status)
        assertTrue(r.values.isEmpty())
    }

    @Test fun incompleteMultiFrameIsInvalid() {
        assertEquals(ValidationStatus.INVALID_PAYLOAD, classify("PCM_16E9", "7E8100A6216E90072AA\r").status)
    }

    @Test fun responseHeader7E8VersusTe9() {
        // Pregunta a la PCM: solo vale 7E8. Si contesta solo 7E9, no es la respuesta pedida.
        val wrong = classify("PCM_1E1C", "7E905621E1C0550")
        assertEquals(ValidationStatus.INVALID_PAYLOAD, wrong.status)
        assertTrue(wrong.detail.contains("7E9"))
        val tcm = classify("TCM_1E1C", "7E905621E1C0550")
        assertEquals(85.0, tcm.values["TFT"]!!, 1e-9)
        // Varias ECU a la vez: se toma la del modulo consultado.
        val both = classify("TCM_1E1C", "7E8037F2231\r7E905621E1C0550")
        assertEquals("7E9", both.responseHeader)
        assertEquals(ValidationStatus.CANDIDATE_DECODED, both.status)
    }

    @Test fun relayAndSwitchBits() {
        // bix de OBDb: 0 es el bit mas significativo. 0x20 = MIL encendido, ventiladores apagados (prueba OBDb 2007).
        val off = classify("PCM_1103", "7E80462110320")
        assertEquals(0.0, off.values["FAN1_SW"]!!, 0.0)
        assertEquals(0.0, off.values["FAN2_SW"]!!, 0.0)
        val fan1 = classify("PCM_1103", "7E80462110304")
        assertEquals(1.0, fan1.values["FAN1_SW"]!!, 0.0)
        assertEquals(0.0, fan1.values["FAN2_SW"]!!, 0.0)
        val fan2 = classify("PCM_1103", "7E80462110308")
        assertEquals(0.0, fan2.values["FAN1_SW"]!!, 0.0)
        assertEquals(1.0, fan2.values["FAN2_SW"]!!, 0.0)
        assertEquals(1.0, classify("PCM_0967", "7E80462096704").values["FAN3_SW"]!!, 0.0)
        assertEquals(0.0, classify("PCM_0967", "7E804620967FB").values["FAN3_SW"]!!, 0.0)
        assertEquals(1.0, classify("PCM_1104", "7E80462110401").values["AC_REQ_SW"]!!, 0.0)
        assertEquals(0.0, classify("PCM_1104", "7E80462110480").values["AC_REQ_SW"]!!, 0.0)
        assertEquals(1.0, classify("PCM_0968", "7E8056209680100").values["GEN_CHRGLP"]!!, 0.0)
        assertEquals(0.0, classify("PCM_0968", "7E8056209680000").values["GEN_CHRGLP"]!!, 0.0)
    }

    @Test fun signedTransmissionTemperature() {
        assertEquals(-10.0, classify("TCM_1E1C", "7E905621E1CFF60").values["TFT"]!!, 1e-9)
        assertEquals(-0.0625, classify("TCM_1E1C", "7E905621E1CFFFF").values["TFT"]!!, 1e-9)
        assertEquals(85.0, classify("TCM_1E1C", "7E905621E1C0550").values["TFT"]!!, 1e-9)
        // Variante 17B3 en °F: A x 42 / 25 - 57.
        assertEquals(111.0, classify("TCM_17B3", "7E904621 7B364".replace(" ", "")).values["TFT_ALT"]!!, 1e-9)
    }

    @Test fun negativeResponseKeepsNrc() {
        val r = classify("PCM_03B9", "7E8037F2231")
        assertEquals(ValidationStatus.NEGATIVE_RESPONSE, r.status)
        assertEquals(0x31, r.nrc)
        assertTrue(r.detail.contains("requestOutOfRange"))
        assertTrue(r.values.isEmpty())
        assertEquals(0x12, classify("PCM_03B9", "7E8037F2212").nrc)
    }

    @Test fun responsePendingIsSkipped() {
        val r = classify("PCM_03B9", "7E8037F2278\r7E8056203B94CCD")
        assertEquals(ValidationStatus.CANDIDATE_DECODED, r.status)
    }

    @Test fun errorsNeverDecode() {
        val c = cand("PCM_03B9")
        for ((resp, expected) in listOf(
            Elm327Parser.parse("NO DATA\r\r", c.command) to ValidationStatus.NO_DATA,
            ElmResponse.Error(ElmError.TIMEOUT, "") to ValidationStatus.TIMEOUT,
            Elm327Parser.parse("?\r\r", c.command) to ValidationStatus.ADAPTER_ERROR,
            Elm327Parser.parse("CAN ERROR\r\r", c.command) to ValidationStatus.ADAPTER_ERROR,
            Elm327Parser.parse("BUFFER FULL\r\r", c.command) to ValidationStatus.ADAPTER_ERROR,
            Elm327Parser.parse("STOPPED\r\r", c.command) to ValidationStatus.ADAPTER_ERROR,
            Elm327Parser.parse("HOLA MUNDO\r\r", c.command) to ValidationStatus.INVALID_PAYLOAD,
            Elm327Parser.parse("7E80\r\r", c.command) to ValidationStatus.INVALID_PAYLOAD,
        )) {
            val r = LabClassifier.classify(c, resp)
            assertEquals(resp.toString(), expected, r.status)
            assertTrue(r.values.isEmpty())
            assertNull(r.payload)
        }
    }

    @Test fun differentDidIsInvalid() {
        val r = classify("PCM_16E9", "7E8056216E80072")
        assertEquals(ValidationStatus.INVALID_PAYLOAD, r.status)
        assertTrue(r.values.isEmpty())
    }

    @Test fun shortPayloadIsInvalid() {
        assertEquals(ValidationStatus.INVALID_PAYLOAD, classify("PCM_03B9", "7E8046203B94C").status)
    }

    @Test fun outOfDocumentedRangeIsOnlyPositive() {
        // 0x7FFF / 16 = 2047,9 °C, fuera del rango -500..500 de OBDb: respondio, pero no se da como decodificado.
        val r = classify("TCM_1E1C", "7E905621E1C7FFF")
        assertEquals(ValidationStatus.POSITIVE_RESPONSE, r.status)
        // El limite exacto de OBDb (255 -> 371,4 °F) si entra.
        assertEquals(ValidationStatus.CANDIDATE_DECODED, classify("PCM_17B3", "7E8046217B3FF").status)
    }

    @Test fun classifierNeverValidates() {
        val raws = listOf("7E8056203B94CCD", "7E8037F2231", "NO DATA", "?", "basura", "7E8100A6216E90072AA\r7E821BBCCDDEE000000")
        for (c in MazdaLabCatalog.candidates) for (raw in raws) {
            assertNotEquals(ValidationStatus.VEHICLE_VALIDATED, LabClassifier.classify(c, Elm327Parser.parse(raw, c.command)).status)
        }
        assertNotEquals(ValidationStatus.VEHICLE_VALIDATED, LabClassifier.classify(cand("PCM_03B9"), ElmResponse.Error(ElmError.TIMEOUT, "")).status)
    }

    @Test fun pid0167BitmapAndAvailabilityBits() {
        // Bitmap 0160: 0x67 es el septimo bit (0x61 es el mas significativo del byte A) -> mascara 0x02.
        assertTrue(0x67 in SupportedPids.fromBitmap(0x60, intArrayOf(0x02, 0, 0, 0)))
        assertFalse(0x67 in SupportedPids.fromBitmap(0x60, intArrayOf(0x04, 0, 0, 0)))
        val only1 = classify("PCM_0167", "7E80541670182FF")
        assertEquals(90.0, only1.values["ECT1"]!!, 0.0)
        assertNull(only1.values["ECT2"]) // bit 1 apagado: el byte C no se lee
        val only2 = classify("PCM_0167", "7E805416702FF80")
        assertNull(only2.values["ECT1"])
        assertEquals(88.0, only2.values["ECT2"]!!, 0.0)
        val both = classify("PCM_0167", "7E8054167038280")
        assertEquals(90.0, both.values["ECT1"]!!, 0.0)
        assertEquals(88.0, both.values["ECT2"]!!, 0.0)
        assertEquals(ValidationStatus.POSITIVE_RESPONSE, classify("PCM_0167", "7E80541670000FF").status)
    }

    @Test fun catalogMatchesObdbDefinitions() {
        val c = cand("PCM_03B9")
        assertEquals("2203B9", c.command)
        assertEquals("7E0", c.ecu.requestHeader)
        assertEquals("7E8", c.ecu.responseHeader)
        assertTrue(c.source.contains("default.json#L366-L369"))
        assertTrue(c.outsideBlGeneration)
        assertFalse(cand("PCM_16E9").outsideBlGeneration)
        assertEquals("7E1", cand("TCM_1E1C").ecu.requestHeader)
        assertEquals(18, MazdaLabCatalog.candidates.size)
    }

    @Test fun retryOnlyOnceAndOnlyOnTimeout() = kotlinx.coroutines.test.runTest {
        val c = cand("PCM_03B9")
        var sent = 0
        val timeout = queryWithRetry(c, false, { true }) { sent++; com.thermoguard.obd.core.obd.RawExchange(c.command, ElmResponse.Error(ElmError.TIMEOUT, ""), "", 0) }
        assertEquals(2, timeout.size)
        assertEquals(2, sent)
        sent = 0
        queryWithRetry(c, false, { true }) { sent++; com.thermoguard.obd.core.obd.RawExchange(c.command, ElmResponse.Error(ElmError.NO_DATA, ""), "NO DATA", 0) }
        assertEquals(1, sent)
        sent = 0
        queryWithRetry(c, false, { false }) { sent++; com.thermoguard.obd.core.obd.RawExchange(c.command, ElmResponse.Error(ElmError.TIMEOUT, ""), "", 0) }
        assertEquals(1, sent) // la seguridad bloquea el reintento
    }
}
