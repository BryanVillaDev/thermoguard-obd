package com.thermoguard.obd.core.obd

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Elm327ParserTest {

    private fun ok(raw: String, cmd: String): List<String> {
        val r = Elm327Parser.parse(raw, cmd)
        assertTrue("esperaba Ok: $r", r is ElmResponse.Ok)
        return (r as ElmResponse.Ok).lines
    }

    private fun err(raw: String, cmd: String): ElmError {
        val r = Elm327Parser.parse(raw, cmd)
        assertTrue("esperaba Error: $r", r is ElmResponse.Error)
        return (r as ElmResponse.Error).error
    }

    @Test fun removesEcho() {
        assertEquals(listOf("41 05 82"), ok("0105\r41 05 82\r\r>", "0105"))
        assertEquals(listOf("OK"), ok("ATE0\rOK\r\r", "ATE0"))
    }

    @Test fun removesSearchingLine() {
        assertEquals(listOf("41 00 BE 3E B8 11"), ok("SEARCHING...\r41 00 BE 3E B8 11\r\r", "0100"))
    }

    @Test fun errors() {
        assertEquals(ElmError.NO_DATA, err("NO DATA\r\r", "0105"))
        assertEquals(ElmError.STOPPED, err("STOPPED\r\r", "0105"))
        assertEquals(ElmError.UNABLE_TO_CONNECT, err("SEARCHING...\rUNABLE TO CONNECT\r\r", "0100"))
        assertEquals(ElmError.CAN_ERROR, err("CAN ERROR\r\r", "0105"))
        assertEquals(ElmError.UNKNOWN_COMMAND, err("?\r\r", "ATXX"))
        assertEquals(ElmError.NO_DATA, err("\r\r>", "0105"))
    }

    @Test fun multipleEcus() {
        val lines = ok("41 05 82\r41 05 8C\r\r", "0105")
        assertArrayEquals(intArrayOf(0x82), Elm327Parser.payload(lines, 1, 5))
        assertEquals(2, Elm327Parser.allPayloads(lines, 1, 5).size)
    }

    @Test fun spacesAndNoSpaces() {
        assertArrayEquals(intArrayOf(0x1A, 0xF8), Elm327Parser.payload(ok("41 0C 1A F8\r", "010C"), 1, 0x0C))
        assertArrayEquals(intArrayOf(0x1A, 0xF8), Elm327Parser.payload(ok("410C1AF8\r", "010C"), 1, 0x0C))
    }

    @Test fun incompleteLineDecodesNull() {
        val r = Elm327Parser.parse("41 05\r\r", "0105")
        assertNull(PidDecoder.decodeResponse(Metric.COOLANT, r))
    }

    @Test fun wrongPidIsNotPayload() {
        assertNull(Elm327Parser.payload(listOf("41 0C 1A F8"), 1, 0x05))
    }

    @Test fun isoTpFrameLines() {
        assertArrayEquals(intArrayOf(0x43, 0x02, 0x01, 0x18), Elm327Parser.hexBytes("0: 43 02 01 18"))
        assertArrayEquals(intArrayOf(0x02, 0x17), Elm327Parser.hexBytes("1:0217"))
        assertEquals(listOf("0: 43 02 01 18"), Elm327Parser.dataLines(listOf("00A", "0: 43 02 01 18")))
        assertNull(Elm327Parser.hexBytes("ELM327 v1.5"))
    }
}
