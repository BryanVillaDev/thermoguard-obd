package com.thermoguard.obd.core.obd

import com.thermoguard.obd.core.obd.ExperimentalDid.Outcome
import com.thermoguard.obd.core.obd.lab.LabClassifier
import com.thermoguard.obd.core.obd.lab.MazdaLabCatalog
import com.thermoguard.obd.core.obd.lab.ValidationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tramas reales del Mazda 3 BL 2013 (5-dic-2026, estacionado) y casos que nunca deben dar un valor. */
class ExperimentalDidTest {

    private fun parse(cmd: String, raw: String) = Elm327Parser.parse(raw, cmd)
    private fun fan(raw: String) = ExperimentalDid.read(Metric.FAN_DUTY, parse("2203B9", raw))

    @Test fun realFanFrameZeroIsZeroPercent() {
        // Con ATH0 (sondeo del tablero) el ELM327 entrega 62 03 B9 00 00.
        val r = fan("6203B90000\r\r")
        assertEquals(Outcome.POSITIVE, r.outcome)
        assertEquals("0000", r.rawHex)
        assertEquals(0.0, PidDecoder.decodeResponse(Metric.FAN_DUTY, parse("2203B9", "6203B90000\r\r"))!!, 0.0)
        // La misma trama con ATH1 en el laboratorio: 7E8 05 62 03 B9 00 00.
        val lab = LabClassifier.classify(MazdaLabCatalog.byKey.getValue("PCM_03B9"), parse("2203B9", "7E8056203B90000\r\r"))
        assertEquals(ValidationStatus.CANDIDATE_DECODED, lab.status)
        assertEquals(0.0, lab.values["FAN_DUTY"]!!, 0.0)
    }

    @Test fun pciShownByCloneIsAcceptedOnlyIfItMatches() {
        assertEquals(Outcome.POSITIVE, fan("056203B90000\r\r").outcome)
        assertEquals(Outcome.INVALID, fan("066203B90000\r\r").outcome)
    }

    @Test fun overHundredIsKeptNotClamped() {
        // 0x2666 = 9830 -> 9830 x 40 / 13107 = 30 %; 0xA000 = 40960 -> 125 %.
        assertEquals(30.0, PidDecoder.decodeResponse(Metric.FAN_DUTY, parse("2203B9", "6203B92666\r\r"))!!, 0.01)
        val high = PidDecoder.decodeResponse(Metric.FAN_DUTY, parse("2203B9", "6203B9A000\r\r"))!!
        assertEquals(125.0, high, 0.01)
        assertTrue(com.thermoguard.obd.core.fan.FanDemand.outOfRange(high))
    }

    @Test fun otherDidMultipleFramesOrWrongLengthAreNeverZero() {
        val bad = listOf(
            "6203BA0000\r\r", // otro DID
            "62099B00\r\r", // otro DID (AC_STATE) en la consulta del ventilador
            "6203B90000\r6203B90000\r\r", // dos tramas (dos modulos)
            "6203B900\r\r", // corta
            "6203B9000000\r\r", // larga
            "7E8056203B90000\r\r", // con cabecera: no es lo que entrega ATH0
            "4105AA\r\r",
        )
        for (raw in bad) {
            assertEquals(raw, Outcome.INVALID, fan(raw).outcome)
            assertNull(raw, PidDecoder.decodeResponse(Metric.FAN_DUTY, parse("2203B9", raw)))
        }
        assertEquals(Outcome.NO_DATA, fan("NO DATA\r\r").outcome)
        assertEquals(Outcome.NEGATIVE, fan("7F2231\r\r").outcome)
        assertNull(PidDecoder.decodeResponse(Metric.FAN_DUTY, parse("2203B9", "NO DATA\r\r")))
        assertNull(PidDecoder.decodeResponse(Metric.FAN_DUTY, parse("2203B9", "7F2231\r\r")))
    }

    @Test fun acStateDecodesByteA() {
        // Casos OBDb (2 bytes, se usa el A) y la trama real de este carro con el motor apagado (A = 4, no se interpreta).
        assertEquals(1.0, PidDecoder.decodeResponse(Metric.AC_STATE, parse("22099B", "62099B0100\r\r"))!!, 0.0)
        assertEquals(0.0, PidDecoder.decodeResponse(Metric.AC_STATE, parse("22099B", "62099B0000\r\r"))!!, 0.0)
        assertEquals(4.0, PidDecoder.decodeResponse(Metric.AC_STATE, parse("22099B", "62099B0400\r\r"))!!, 0.0)
        assertNull(PidDecoder.decodeResponse(Metric.AC_STATE, parse("22099B", "62099B01\r\r")))
        assertEquals("2203B9", Metric.FAN_DUTY.command)
        assertEquals("22099B", Metric.AC_STATE.command)
        assertTrue(Elm327Client.isReadOnly(Metric.FAN_DUTY.command))
        assertTrue(Elm327Client.isReadOnly(Metric.AC_STATE.command))
        assertFalse(Metric.FAN_DUTY.isStandardPid)
    }

    @Test fun threeConsecutiveFailuresLeaveThePolling() {
        val g = ExperimentalGate()
        assertEquals(ExperimentalGate.Status.NOT_PROBED, g.status(Metric.FAN_DUTY))
        g.onProbe(Metric.FAN_DUTY, positive = true)
        assertTrue(g.onPoll(Metric.FAN_DUTY, false))
        assertTrue(g.onPoll(Metric.FAN_DUTY, false))
        assertTrue(g.onPoll(Metric.FAN_DUTY, true)) // una buena reinicia la cuenta
        assertTrue(g.onPoll(Metric.FAN_DUTY, false))
        assertTrue(g.onPoll(Metric.FAN_DUTY, false))
        assertFalse(g.onPoll(Metric.FAN_DUTY, false))
        assertEquals(ExperimentalGate.Status.NO_READING, g.status(Metric.FAN_DUTY))
        // Fuera del sondeo ya no cuenta nada hasta un reintento explicito (laboratorio).
        assertFalse(g.onPoll(Metric.FAN_DUTY, true))
        g.onProbe(Metric.FAN_DUTY, positive = true)
        assertTrue(g.active(Metric.FAN_DUTY))
        // Con la ECU entera callada (llave en ACC, arranque) los fallos no cuentan.
        g.onProbe(Metric.FAN_DUTY, positive = true)
        repeat(10) { assertTrue(g.onPoll(Metric.FAN_DUTY, false, ecuAlive = false)) }
        assertEquals(0, g.failures(Metric.FAN_DUTY))
        // Un sondeo al conectar negativo no entra.
        g.onProbe(Metric.AC_STATE, positive = false)
        assertFalse(g.active(Metric.AC_STATE))
    }

    @Test fun memoryIsPerCalibrationAndNotInherited() {
        val ours = "LFKGE0000LFXA050"
        var text: String? = null
        text = ExperimentalMemory.remember(text, ours, Metric.AC_STATE)
        text = ExperimentalMemory.remember(text, ours, Metric.FAN_DUTY)
        assertEquals(setOf(Metric.AC_STATE, Metric.FAN_DUTY), ExperimentalMemory.remembered(text, ours))
        assertTrue(ExperimentalMemory.remembered(text, "OTRACALID0000000").isEmpty())
        assertTrue(ExperimentalMemory.remembered(text, null).isEmpty())
        text = ExperimentalMemory.remember(text, "OTRACALID0000000", Metric.FAN_DUTY)
        assertEquals(setOf(Metric.FAN_DUTY), ExperimentalMemory.remembered(text, "OTRACALID0000000"))
        assertEquals(setOf(Metric.AC_STATE, Metric.FAN_DUTY), ExperimentalMemory.remembered(text, ours))
        // Nombres desconocidos o metricas no experimentales se ignoran.
        assertEquals(setOf(Metric.AC_STATE), ExperimentalMemory.remembered("X=AC_STATE,COOLANT,BOGUS", "X"))
    }

    /** Tramas reales del alternador (PCM 7E8), con ATH1 en el laboratorio y con ATH0 en el sondeo. */
    @Test fun realAlternatorFramesDecode() {
        val genV = LabClassifier.classify(MazdaLabCatalog.byKey.getValue("PCM_16E9"), parse("2216E9", "7E8056216E90065\r\r"))
        assertEquals(ValidationStatus.CANDIDATE_DECODED, genV.status)
        assertEquals(12.625, genV.values["GEN_V"]!!, 1e-9)
        val genFc = LabClassifier.classify(MazdaLabCatalog.byKey.getValue("PCM_16E8"), parse("2216E8", "7E8056216E85311\r\r"))
        assertEquals(ValidationStatus.CANDIDATE_DECODED, genFc.status)
        assertEquals(64.8966, genFc.values["GEN_FC"]!!, 1e-4)
        // Lo mismo por el sondeo del tablero (ATH0), con y sin el PCI que muestran algunos clones.
        assertEquals(12.625, PidDecoder.decodeResponse(Metric.GEN_V, parse("2216E9", "6216E90065\r\r"))!!, 1e-9)
        assertEquals(12.625, PidDecoder.decodeResponse(Metric.GEN_V, parse("2216E9", "056216E90065\r\r"))!!, 1e-9)
        assertEquals(64.8966, PidDecoder.decodeResponse(Metric.GEN_FC, parse("2216E8", "6216E85311\r\r"))!!, 1e-4)
        assertEquals("2216E9", Metric.GEN_V.command)
        assertEquals("2216E8", Metric.GEN_FC.command)
        assertTrue(Elm327Client.isReadOnly(Metric.GEN_V.command))
        assertTrue(Elm327Client.isReadOnly(Metric.GEN_FC.command))
    }

    /** Cabeceras inesperadas o respuestas cruzadas nunca se convierten en un valor. */
    @Test fun unexpectedHeadersOrOtherModulesAreRejected() {
        val bad = listOf(
            "7E8056216E90065\r\r", // con cabecera: el sondeo usa ATH0, asi que algo cambio en el adaptador
            "7E9056216E90065\r\r", // otro modulo (TCM)
            "6216E90065\r6216E90066\r\r", // dos modulos contestan (el clon no respeta la cabecera fisica)
            "6216E80065\r\r", // otro DID (GEN_FC en la consulta de GEN_V)
            "7F2231\r\r",
        )
        for (raw in bad) assertNull(raw, PidDecoder.decodeResponse(Metric.GEN_V, parse("2216E9", raw)))
        // En el laboratorio (ATH1) se exige el 7E8: contesto 7E9 a una consulta de la PCM.
        val lab = LabClassifier.classify(MazdaLabCatalog.byKey.getValue("PCM_16E9"), parse("2216E9", "7E9056216E90065\r\r"))
        assertFalse(lab.status.responded)
    }

    /** El perfil de la ECU se reconoce por la CALID o por el CVN: si el 0904 no contesta, el CVN basta. */
    @Test fun capabilitiesPersistPerEcuProfile() {
        val calid = "LFKGE0000LFXA050"
        val cvn = ExperimentalMemory.cvnKey("9EBD2E6C")
        var text: String? = null
        for (m in listOf(Metric.FAN_DUTY, Metric.GEN_V, Metric.GEN_FC, Metric.AC_STATE)) text = ExperimentalMemory.remember(text, listOf(calid, cvn), m)
        val all = setOf(Metric.FAN_DUTY, Metric.GEN_V, Metric.GEN_FC, Metric.AC_STATE)
        assertEquals(all, ExperimentalMemory.remembered(text, listOf(calid)))
        assertEquals(all, ExperimentalMemory.remembered(text, listOf(cvn))) // 0904 con NO DATA
        assertTrue(ExperimentalMemory.remembered(text, listOf("CVN:00000000")).isEmpty()) // otra PCM
        assertTrue(ExperimentalMemory.remembered(text, emptyList()).isEmpty())
        // Lo guardado sobrevive al texto de las preferencias (formato y lectura).
        assertEquals(text, ExperimentalMemory.format(ExperimentalMemory.parse(text)))
        // Al conectar: ventilador y alternador siempre; el compresor solo si ya respondio para este perfil.
        assertEquals(listOf(Metric.FAN_DUTY, Metric.GEN_V, Metric.GEN_FC), ExperimentalGate.connectProbes(emptySet()))
        assertEquals(listOf(Metric.FAN_DUTY, Metric.GEN_V, Metric.GEN_FC, Metric.AC_STATE), ExperimentalGate.connectProbes(all))
    }

    /** Apagar y encender con el adaptador conectado: la ECU calla, nada cuenta como fallo y todo vuelve. */
    @Test fun ignitionCycleRestoresPolling() {
        val g = ExperimentalGate()
        ExperimentalGate.POLLED.forEach { g.onProbe(it, positive = true) }
        // Llave en ACC o apagado: 30 lecturas sin respuesta con la ECU callada.
        repeat(30) { ExperimentalGate.POLLED.forEach { m -> assertTrue(g.onPoll(m, false, ecuAlive = false)) } }
        ExperimentalGate.POLLED.forEach { assertTrue(g.active(it)); assertEquals(0, g.failures(it)) }
        // Si aun asi alguna salio (sondeo al conectar justo en el arranque), vuelve cuando la ECU contesta otra vez.
        repeat(3) { g.onPoll(Metric.GEN_FC, false, ecuAlive = true) }
        assertFalse(g.active(Metric.GEN_FC))
        assertEquals(setOf(Metric.GEN_FC), g.onEcuRecovered(emptySet()))
        assertTrue(g.active(Metric.GEN_FC))
        assertEquals(0, g.failures(Metric.GEN_FC))
    }

    /** Bluetooth caido: la conexion nueva empieza con otro gate y recupera lo recordado sin pasar por el laboratorio. */
    @Test fun bluetoothReconnectRestoresRememberedPolling() {
        val text = ExperimentalMemory.remember(null, listOf("CVN:9EBD2E6C"), Metric.AC_STATE)
        val remembered = ExperimentalMemory.remembered(text, listOf("CVN:9EBD2E6C"))
        val g = ExperimentalGate() // conexion nueva
        val probes = ExperimentalGate.connectProbes(remembered)
        assertTrue(Metric.AC_STATE in probes)
        // El sondeo al conectar cayo en el arranque (NO DATA): queda sin lectura, pero vuelve al recuperarse la ECU.
        probes.forEach { g.onProbe(it, positive = it != Metric.AC_STATE) }
        assertFalse(g.active(Metric.AC_STATE))
        assertEquals(setOf(Metric.AC_STATE), g.onEcuRecovered(remembered))
        assertTrue(g.active(Metric.AC_STATE))
    }

    /** Un fallo real y persistente (ECU viva) no se oculta: sale del sondeo y no vuelve sin un nuevo ciclo. */
    @Test fun realPersistentFailureIsNotHidden() {
        val g = ExperimentalGate()
        g.onProbe(Metric.GEN_V, positive = true)
        repeat(3) { g.onPoll(Metric.GEN_V, false, ecuAlive = true) }
        assertEquals(ExperimentalGate.Status.NO_READING, g.status(Metric.GEN_V))
        assertFalse(g.onPoll(Metric.GEN_V, true, ecuAlive = true)) // fuera del sondeo, nada cuenta
        // Uno que nunca respondio ni esta recordado no vuelve con la ECU.
        g.onProbe(Metric.AC_STATE, positive = false)
        assertEquals(setOf(Metric.GEN_V), g.onEcuRecovered(emptySet()))
        assertFalse(g.active(Metric.AC_STATE))
    }
}
