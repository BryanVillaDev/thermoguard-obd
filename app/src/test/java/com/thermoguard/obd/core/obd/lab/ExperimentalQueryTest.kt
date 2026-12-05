package com.thermoguard.obd.core.obd.lab

import com.thermoguard.obd.core.obd.Elm327Client
import com.thermoguard.obd.core.obd.Metric
import com.thermoguard.obd.core.obd.ObdTransport
import com.thermoguard.obd.core.obd.PidDecoder
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * ELM327 que recuerda ATH1/ATH0 y la cabecera: con cabeceras visibles, todas sus respuestas llevan el ID
 * CAN y el PCI, como un adaptador real. Asi se ve si el sondeo normal quedaria leyendo tramas con cabecera.
 */
private class HeaderAwareElm : ObdTransport {
    override val isSimulated = true
    var now = 0L
    var headers = false
    var header = "7DF"
    val written = mutableListOf<String>()
    /** Comandos que no contestan (timeout); [silentOnce] solo la primera vez. */
    val silent = mutableSetOf<String>()
    val silentOnce = mutableSetOf<String>()
    var throwOn: String? = null
    private val pending = ArrayDeque<String>()

    override suspend fun open() {}

    override suspend fun write(data: ByteArray) {
        val cmd = String(data, Charsets.US_ASCII).trim()
        written += cmd
        if (cmd == throwOn) throw IllegalStateException("falla simulada del transporte")
        if (cmd in silent || silentOnce.remove(cmd)) return
        val text = when {
            cmd.isEmpty() -> ""
            cmd == "ATH1" -> { headers = true; "OK" }
            cmd == "ATH0" -> { headers = false; "OK" }
            cmd.startsWith("ATSH") -> { header = cmd.removePrefix("ATSH"); "OK" }
            cmd == "ATDPN" -> "A6"
            cmd.startsWith("AT") -> "OK"
            cmd == "0100" -> if (headers) "7E8064100BE3FA813" else "4100BE3FA813"
            cmd == "0105" -> if (headers) "7E80341058C" else "41058C"
            cmd == "2203B9" -> if (header != "7E0") "NO DATA" else if (headers) "7E8056203B94CCD" else "6203B94CCD"
            else -> "?"
        }
        pending.addLast("$text\r\r>")
    }

    override suspend fun read(timeoutMs: Long): ByteArray {
        val head = pending.removeFirstOrNull()
        if (head == null) { now += timeoutMs; return ByteArray(0) }
        return head.toByteArray(Charsets.US_ASCII)
    }

    override fun close() {}
}

class ExperimentalQueryTest {

    private suspend fun ready(t: HeaderAwareElm): Elm327Client {
        val c = Elm327Client(t) { t.now }
        c.initialize()
        assertTrue(c.is11BitCan)
        t.written.clear()
        return c
    }

    private suspend fun Elm327Client.assertNormalPollingWithoutHeaders(t: HeaderAwareElm) {
        assertEquals(100.0, PidDecoder.decodeResponse(Metric.COOLANT, command("0105"))!!, 0.0)
        assertFalse(t.headers)
        assertEquals("7DF", t.header)
    }

    @Test fun positiveQueryRestoresHeadersAndFunctionalAddress() = runTest {
        val t = HeaderAwareElm()
        val c = ready(t)
        val x = c.experimental("7E0", listOf("2203B9")).single()
        assertEquals(listOf("ATH1", "ATSH7E0", "2203B9", "ATH0", "ATSH7DF"), t.written)
        assertEquals("7E8056203B94CCD\r\r", x.raw) // trama original guardada tal cual
        val r = LabClassifier.classify(MazdaLabCatalog.byKey.getValue("PCM_03B9"), x.response)
        assertEquals(60.0, r.values["FAN_DUTY"]!!, 0.01)
        c.assertNormalPollingWithoutHeaders(t)
    }

    @Test fun timeoutStillRestores() = runTest {
        val t = HeaderAwareElm().apply { silent += "2203B9" }
        val c = ready(t)
        val r = LabClassifier.classify(MazdaLabCatalog.byKey.getValue("PCM_03B9"), c.experimental("7E0", listOf("2203B9")).single().response)
        assertEquals(ValidationStatus.TIMEOUT, r.status)
        val after = t.written.subList(t.written.indexOf("2203B9") + 1, t.written.size)
        assertTrue(after.containsAll(listOf("ATH0", "ATSH7DF")))
        c.assertNormalPollingWithoutHeaders(t)
    }

    @Test fun exceptionStillRestores() = runTest {
        val t = HeaderAwareElm().apply { throwOn = "2203B9" }
        val c = ready(t)
        try {
            c.experimental("7E0", listOf("2203B9"))
            fail("esperaba la excepcion del transporte")
        } catch (_: IllegalStateException) {
        }
        assertEquals(listOf("ATH1", "ATSH7E0", "2203B9", "ATH0", "ATSH7DF"), t.written)
        c.assertNormalPollingWithoutHeaders(t)
    }

    @Test fun failedRestoreIsRetriedBeforeNextCommand() = runTest {
        val t = HeaderAwareElm()
        val c = ready(t)
        t.silentOnce += "ATH0" // despues de initialize(), que tambien manda ATH0
        c.experimental("7E0", listOf("2203B9"))
        assertTrue(t.headers) // ATH0 no contesto: el adaptador sigue con cabeceras
        t.written.clear()
        c.assertNormalPollingWithoutHeaders(t)
        assertEquals("ATH0", t.written.first { it.isNotEmpty() })
    }

    @Test fun functionalIdentificationDoesNotTouchHeader() = runTest {
        val t = HeaderAwareElm()
        val c = ready(t)
        val x = c.experimental(null, listOf("0100")).single()
        assertEquals(listOf("ATH1", "0100", "ATH0"), t.written)
        assertEquals(listOf("7E8"), IdDecoder.responders((x.response as com.thermoguard.obd.core.obd.ElmResponse.Ok).lines, false))
        c.assertNormalPollingWithoutHeaders(t)
    }

    @Test fun rejectedCommandSendsNothing() = runTest {
        val t = HeaderAwareElm()
        val c = ready(t)
        try {
            c.experimental("7E0", listOf("2E03B901"))
            fail("esperaba IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
        }
        assertTrue(t.written.isEmpty())
    }

    @Test fun physicalHeadersOnlyOnCan11() = runTest {
        val t = HeaderAwareElm()
        val c = Elm327Client(t) { t.now } // sin initialize: protocolo desconocido
        try {
            c.experimental("7E0", listOf("2203B9"))
            fail("esperaba IllegalStateException")
        } catch (_: IllegalStateException) {
        }
        assertTrue(t.written.isEmpty())
    }

    @Test fun whitelistIsClosed() {
        // Todo el catalogo y los AT/identificacion necesarios.
        MazdaLabCatalog.candidates.forEach { assertTrue(it.command, Elm327Client.isReadOnly(it.command)) }
        listOf("ATI", "ATDP", "ATDPN", "ATH0", "ATH1", "ATSH7DF", "ATSH7E0", "ATSH7E1", "0904", "0906", "090A", "0100", "0167")
            .forEach { assertTrue(it, Elm327Client.isReadOnly(it)) }
        listOf(
            "1003", "1001", "1101", "14FFFFFF", "14", "2701", "2702", "2E1E1C00", "2F03B90300", "3101FF00", "34", "35", "36", "37", "3D",
            "04", "ATCV1260", "ATCV0000", "0902", // VIN: no se pide
            "22F190", "221E1D", "2203BA", "2216EA", "220000", "22", "2203B9FF", // DID fuera del catalogo o malformado
            "ATSH7E2", "ATSH726", "ATSH18DA10F1", "ATCRA7E8", "ATAR", "ATMA", "ATPP0C", "ATWS",
        ).forEach { assertFalse(it, Elm327Client.isReadOnly(it)) }
    }
}
