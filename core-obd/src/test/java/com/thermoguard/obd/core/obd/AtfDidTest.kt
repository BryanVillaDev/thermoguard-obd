package com.thermoguard.obd.core.obd

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AtfDidTest {

    private fun client(t: FakeTransport) = Elm327Client(t) { t.now }

    /** Deja el cliente en CAN de 11 bits como tras initialize() con ATDPN = A6. */
    private suspend fun FakeTransport.initCan11(c: Elm327Client) {
        listOf("ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATSP0").forEach { reply(it, "OK\r\r>") }
        reply("0100", "4100BE3FA813\r\r>")
        reply("ATDPN", "A6\r\r>")
        c.initialize()
        written.clear()
    }

    @Test fun decodesSignedWordOver16() {
        assertEquals(85.0, PidDecoder.decodeResponse(Metric.ATF_TEMP, ElmResponse.Ok(listOf("621E1C0550")))!!, 0.001)
        assertEquals(-10.0, PidDecoder.decodeResponse(Metric.ATF_TEMP, ElmResponse.Ok(listOf("62 1E 1C FF 60")))!!, 0.001)
        assertNull(PidDecoder.decodeResponse(Metric.ATF_TEMP, ElmResponse.Ok(listOf("7F2231")))) // DID no soportado
        assertNull(PidDecoder.decodeResponse(Metric.ATF_TEMP, ElmResponse.Ok(listOf("621E1C7FFF")))) // fuera de rango
    }

    @Test fun whitelistAllowsOnlyTheAtfDidAndKnownHeaders() {
        assertTrue(Elm327Client.isReadOnly("221E1C"))
        assertTrue(Elm327Client.isReadOnly("ATSH7E1"))
        assertFalse(Elm327Client.isReadOnly("221E1D"))
        assertFalse(Elm327Client.isReadOnly("2E1E1C00"))
        assertFalse(Elm327Client.isReadOnly("ATSH726"))
        assertFalse(Elm327Client.isReadOnly("04"))
    }

    @Test fun probeFallsBackToPcmAndRestoresFunctionalHeader() = runTest {
        val t = FakeTransport()
        val c = client(t)
        t.initCan11(c)
        listOf("ATSH7E1", "ATSH7E0", "ATSH7DF").forEach { t.reply(it, "OK\r\r>") }
        t.reply("221E1C", "NO DATA\r\r>")
        assertNull(c.probeAtf())
        assertEquals(listOf("ATSH7E1", "221E1C", "ATSH7DF", "ATSH7E0", "221E1C", "ATSH7DF"), t.written)
    }

    @Test fun headerIsRestoredBeforeNextCommandIfRestoreFailed() = runTest {
        val t = FakeTransport()
        val c = client(t)
        t.initCan11(c)
        t.reply("ATSH7E1", "OK\r\r>")
        t.reply("221E1C", "621E1C0550\r\r>")
        // ATSH7DF sin guion: vence. El proximo comando debe reintentarlo antes de salir.
        assertEquals(85.0, PidDecoder.decodeResponse(Metric.ATF_TEMP, c.readDid("7E1", "221E1C"))!!, 0.001)
        t.reply("ATSH7DF", "OK\r\r>")
        t.reply("0105", "41058C\r\r>")
        c.command("0105")
        val i = t.written.lastIndexOf("0105")
        assertEquals("ATSH7DF", t.written.subList(0, i).last { it.isNotEmpty() })
    }

    @Test fun noProbeOutsideCan11() = runTest {
        val t = FakeTransport()
        assertNull(client(t).probeAtf())
        assertTrue(t.written.isEmpty())
    }
}
