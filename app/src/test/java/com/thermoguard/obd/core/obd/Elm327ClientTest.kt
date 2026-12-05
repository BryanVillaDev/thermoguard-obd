package com.thermoguard.obd.core.obd

import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/**
 * Transporte guionado con reloj propio: leer sin datos avanza [now] el timeout pedido, asi
 * el cliente (que usa este mismo reloj) vence en tiempo virtual sin dormir.
 */
class FakeTransport : ObdTransport {
    override val isSimulated = true
    var now = 0L
    var disconnected = false

    /** Comando -> (retardo ms, trozos). Sin guion = el adaptador nunca contesta. */
    val script = mutableMapOf<String, Pair<Long, List<String>>>()
    val written = mutableListOf<String>()

    private class Pending(val readyAt: Long, val text: String)
    private val pending = ArrayDeque<Pending>()

    fun reply(cmd: String, vararg chunks: String, delayMs: Long = 0) { script[cmd] = delayMs to chunks.toList() }

    override suspend fun open() { if (disconnected) throw IOException("down") }

    override suspend fun write(data: ByteArray) {
        if (disconnected) throw IOException("down")
        val cmd = String(data, Charsets.US_ASCII).trim()
        written += cmd
        // Un CR suelto (resincronizacion) siempre devuelve un prompt.
        val (delay, chunks) = script[cmd] ?: if (cmd.isEmpty()) 0L to listOf("\r>") else return
        chunks.forEach { pending.addLast(Pending(now + delay, it)) }
    }

    override suspend fun read(timeoutMs: Long): ByteArray {
        if (disconnected) throw IOException("down")
        val head = pending.firstOrNull()
        if (head == null || head.readyAt > now + timeoutMs) {
            now += timeoutMs
            return ByteArray(0)
        }
        now = maxOf(now, head.readyAt)
        pending.removeFirst()
        return head.text.toByteArray(Charsets.US_ASCII)
    }

    override fun close() {}
}

class Elm327ClientTest {

    private fun client(t: FakeTransport) = Elm327Client(t) { t.now }

    @Test fun partialChunksAreJoined() = runTest {
        val t = FakeTransport().apply { reply("0105", "41", "05", "8C\r", "\r>") }
        val r = client(t).command("0105")
        assertEquals(100.0, PidDecoder.decodeResponse(Metric.COOLANT, r)!!, 0.0)
    }

    @Test fun nullBytesIgnored() = runTest {
        val t = FakeTransport().apply { reply("0105", "\u000041 05 82\r\r>") }
        assertEquals(90.0, PidDecoder.decodeResponse(Metric.COOLANT, client(t).command("0105"))!!, 0.0)
    }

    @Test fun neverAnsweringGivesTimeoutThenResyncWorks() = runTest {
        val t = FakeTransport().apply { reply("010C", "410C1AF8\r\r>") }
        val c = client(t)
        val r = c.command("0105", 1000)
        assertTrue(r is ElmResponse.Error && r.error == ElmError.TIMEOUT)
        val next = c.command("010C")
        assertEquals(1726.0, PidDecoder.decodeResponse(Metric.RPM, next)!!, 0.0)
        assertTrue("debio mandar un CR de resincronizacion", "" in t.written)
    }

    @Test fun lateReplyIsDiscardedBeforeNextCommand() = runTest {
        val t = FakeTransport().apply {
            reply("0105", "410582\r\r>", delayMs = 1200)
            reply("010D", "410D3C\r\r>")
        }
        val c = client(t)
        assertTrue((c.command("0105", 1000) as ElmResponse.Error).error == ElmError.TIMEOUT)
        val r = c.command("010D")
        assertEquals(60.0, PidDecoder.decodeResponse(Metric.SPEED, r)!!, 0.0)
    }

    @Test fun ioExceptionPropagatesOnDisconnection() = runTest {
        val t = FakeTransport().apply { reply("0105", "410582\r\r>") }
        val c = client(t)
        c.command("0105")
        t.disconnected = true
        try {
            c.command("0105")
            fail("esperaba IOException")
        } catch (_: IOException) {
        }
    }

    /** La cola es el Mutex: dos consultas lanzadas a la vez salen y se contestan en orden, sin mezclarse. */
    @Test fun concurrentCommandsAreSerialized() = runTest {
        val t = FakeTransport().apply {
            reply("ATRV", "12.6V\r", "\r>", delayMs = 300)
            reply("0142", "41 42 37 08\r", "\r>")
        }
        val c = client(t)
        val a = async { c.command("ATRV") }
        val b = async { c.command("0142") }
        assertEquals(listOf("12.6V"), (a.await() as ElmResponse.Ok).lines)
        assertEquals(listOf("41 42 37 08"), (b.await() as ElmResponse.Ok).lines)
        assertEquals(listOf("ATRV", "0142"), t.written)
    }

    @Test fun noCalibrationOrHeaderFormatChanges() {
        assertTrue(Elm327Client.isReadOnly("ATRV"))
        assertTrue(Elm327Client.isReadOnly("0142"))
        assertFalse(Elm327Client.isReadOnly("ATCV1260")) // calibrar el voltaje del adaptador
        assertFalse(Elm327Client.isReadOnly("ATCV0000"))
        // ATH1 se permite solo porque experimental() lo restaura siempre a ATH0 (ver ExperimentalQueryTest).
        assertFalse(Elm327Client.isReadOnly("ATH2"))
    }

    @Test fun clearCodesIsRejected() = runTest {
        assertFalse(Elm327Client.isReadOnly("04"))
        assertFalse(Elm327Client.isReadOnly("0105 00"))
        assertTrue(Elm327Client.isReadOnly("01 05"))
        val t = FakeTransport()
        try {
            client(t).command("04")
            fail("esperaba IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
        }
        assertTrue(t.written.isEmpty())
    }

    @Test fun initializeDetectsEcuAndCan() = runTest {
        val t = FakeTransport().apply {
            reply("ATZ", "ATZ\r\r\rELM327 v1.5\r\r>")
            listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATSP0").forEach { reply(it, "OK\r\r>") }
            reply("0100", "SEARCHING...\r", "4100BE3EB811\r\r>")
            reply("ATDPN", "A6\r\r>")
        }
        val c = client(t)
        val init = c.initialize()
        assertTrue(init.ecuResponded)
        assertTrue(c.isCan)
    }

    @Test fun initializeReportsUnableToConnect() = runTest {
        val t = FakeTransport().apply {
            reply("ATZ", "\r\rELM327 v1.5\r\r>")
            listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATSP0").forEach { reply(it, "OK\r\r>") }
            reply("0100", "SEARCHING...\rUNABLE TO CONNECT\r\r>")
            reply("ATDPN", "A0\r\r>")
        }
        val init = client(t).initialize()
        assertFalse(init.ecuResponded)
        assertEquals(ElmError.UNABLE_TO_CONNECT, init.error)
    }

    @Test fun extraPromptDoesNotShiftResponses() = runTest {
        // Algunos clones mandan un '>' de mas tras ATZ: no debe correr las respuestas siguientes.
        val t = FakeTransport().apply {
            reply("ATZ", "\r\rELM327 v1.5\r\r>", ">")
            reply("ATE0", "OK\r\r>")
            reply("0105", "410582\r\r>")
        }
        val c = client(t)
        c.command("ATZ")
        assertTrue(c.command("ATE0") is ElmResponse.Ok)
        assertEquals(90.0, PidDecoder.decodeResponse(Metric.COOLANT, c.command("0105"))!!, 0.0)
    }
}
