package com.thermoguard.obd.core.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DtcReaderTest {

    private fun read(mode: Int, raw: String) = DtcReader.read(mode, Elm327Parser.parse(raw, DtcReader.command(mode)))

    @Test fun singleFrame() {
        val r = read(0x03, "43 01 01 33\r\r>")
        assertEquals(DtcReadStatus.OK, r.status)
        assertEquals(listOf("P0133"), r.codes)
        assertEquals("43 01 01 33", r.raw)
        assertNull(r.error)
        assertEquals(listOf("P0133"), read(0x03, "43010133\r\r").codes)
    }

    @Test fun echoIsIgnored() {
        assertEquals(listOf("P0133"), read(0x03, "03\r43 01 01 33\r\r>").codes)
    }

    @Test fun noCodes() {
        val r = read(0x03, "43 00\r\r")
        assertEquals(DtcReadStatus.OK, r.status)
        assertTrue(r.codes.isEmpty())
        assertEquals(1, r.perEcu.size)
    }

    @Test fun twoEcus() {
        val r = read(0x03, "43 01 01 33\r43 00\r\r")
        assertEquals(DtcReadStatus.OK, r.status)
        assertEquals(listOf("P0133"), r.codes)
        assertEquals(listOf(listOf("P0133"), emptyList<String>()), r.perEcu)
        // Mismo codigo en las dos ECUs: aparece una vez.
        assertEquals(listOf("P0133", "P0700"), read(0x03, "43 01 01 33\r43 02 07 00 01 33\r\r").codes)
    }

    @Test fun paddingDiscarded() {
        assertEquals(listOf("P0133"), read(0x03, "43 02 01 33 00 00\r\r").codes)
    }

    @Test fun multiFrameWithLengthLine() {
        val r = read(0x03, "00A\r0: 43 04 01 18 02 17\r1: C1 23 41 23 00 00 00\r\r>")
        assertEquals(DtcReadStatus.OK, r.status)
        assertEquals(listOf("P0118", "P0217", "U0123", "C0123"), r.codes)
        assertEquals(0, r.invalidMessages)
    }

    @Test fun multiFrameNoSpacesAndBCodes() {
        val r = read(0x07, "00A\r0:470481230133\r1:04200000AAAAAA\r\r")
        assertEquals(listOf("B0123", "P0133", "P0420"), r.codes)
    }

    @Test fun multiFramePlusSecondEcu() {
        val r = read(0x03, "00A\r0: 43 04 01 18 02 17\r1: C1 23 41 23 00 00 00\r43 01 07 40\r\r")
        assertEquals(listOf("P0118", "P0217", "U0123", "C0123", "P0740"), r.codes)
        assertEquals(2, r.perEcu.size)
    }

    @Test fun twoMultiFramesInARow() {
        val r = read(0x03, "008\r0: 43 03 01 33 01 18\r1: 02 17 00 00 00 00 00\r008\r0: 43 03 07 40 07 41\r1: 07 42 00 00 00 00 00\r\r")
        assertEquals(listOf("P0133", "P0118", "P0217", "P0740", "P0741", "P0742"), r.codes)
    }

    @Test fun truncatedMultiFrameIsInvalid() {
        val r = read(0x03, "00A\r0: 43 04 01 18 02 17\r\r")
        assertEquals(DtcReadStatus.INVALID, r.status)
        assertTrue(r.codes.isEmpty())
        assertEquals(1, r.invalidMessages)
        // Trama fuera de orden.
        assertEquals(DtcReadStatus.INVALID, read(0x03, "00A\r0: 43 04 01 18 02 17\r2: C1 23 41 23 00 00 00\r\r").status)
        // Cuenta mayor que los bytes.
        assertEquals(DtcReadStatus.INVALID, read(0x03, "43 02 01 33\r\r").status)
    }

    @Test fun invalidEcuDoesNotHideValidOne() {
        val r = read(0x03, "7F 03 11\r43 01 01 33\r\r")
        assertEquals(DtcReadStatus.OK, r.status)
        assertEquals(listOf("P0133"), r.codes)
        assertEquals(1, r.invalidMessages)
    }

    @Test fun pendingAndPermanentModes() {
        assertEquals(listOf("P0128"), read(0x07, "47 01 01 28\r\r").codes)
        assertEquals(listOf("P0420"), read(0x0A, "4A 01 04 20\r\r").codes)
        assertEquals(DtcReadStatus.INVALID, read(0x03, "47 01 01 28\r\r").status) // otro modo
        assertEquals(DtcReadStatus.INVALID, read(0x0A, "43 01 04 20\r\r").status)
    }

    @Test fun noDataIsNoResponseNotError() {
        val r = read(0x03, "NO DATA\r\r>")
        assertEquals(DtcReadStatus.NO_RESPONSE, r.status)
        assertTrue(r.codes.isEmpty())
        assertNull(r.error)
        assertEquals("NO DATA\r\r>", r.raw)
    }

    @Test fun adapterErrorAndGarbage() {
        val e = read(0x03, "CAN ERROR\r\r")
        assertEquals(DtcReadStatus.ERROR, e.status)
        assertEquals(ElmError.CAN_ERROR, e.error)
        assertEquals(DtcReadStatus.INVALID, read(0x03, "4X 01 01 33\r\r").status)
        assertEquals(DtcReadStatus.INVALID, read(0x03, "43 01 01 3\r\r").status)
        assertEquals(DtcReadStatus.INVALID, read(0x03, "41 05 8C\r\r").status)
    }

    @Test(expected = IllegalArgumentException::class) fun clearModeRejected() {
        DtcReader.read(0x04, ElmResponse.Ok(listOf("44")))
    }
}
