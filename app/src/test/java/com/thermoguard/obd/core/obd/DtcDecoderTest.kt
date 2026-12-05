package com.thermoguard.obd.core.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DtcDecoderTest {

    @Test fun decodesLetters() {
        assertEquals("P0217", DtcDecoder.decode(0x02, 0x17))
        assertEquals("P0118", DtcDecoder.decode(0x01, 0x18))
        assertEquals("P1123", DtcDecoder.decode(0x11, 0x23))
        assertEquals("C0123", DtcDecoder.decode(0x41, 0x23))
        assertEquals("B0123", DtcDecoder.decode(0x81, 0x23))
        assertEquals("U0123", DtcDecoder.decode(0xC1, 0x23))
        assertEquals("U3FFF", DtcDecoder.decode(0xFF, 0xFF))
    }

    @Test fun canWithCount() {
        assertEquals(listOf("P0217"), DtcDecoder.parse(listOf("43010217"), 3, isCan = true))
        assertEquals(listOf("P0118", "P0217"), DtcDecoder.parse(listOf("43 02 01 18 02 17"), 3, isCan = true))
        assertTrue(DtcDecoder.parse(listOf("4300"), 3, isCan = true).isEmpty())
        assertEquals(listOf("P0217"), DtcDecoder.parse(listOf("47010217"), 7, isCan = true))
    }

    @Test fun canMultiFrame() {
        val lines = listOf("00A", "0: 43 04 01 18 02 17", "1: C1 23 41 23 00 00 00")
        assertEquals(listOf("P0118", "P0217", "U0123", "C0123"), DtcDecoder.parse(lines, 3, isCan = true))
    }

    @Test fun legacyPadded() {
        assertEquals(listOf("P0118"), DtcDecoder.parse(listOf("43 01 18 00 00 00 00"), 3, isCan = false))
        assertTrue(DtcDecoder.parse(listOf("43 00 00 00 00 00 00"), 3, isCan = false).isEmpty())
        assertEquals(
            listOf("P0118", "P0217", "P0300"),
            DtcDecoder.parse(listOf("43 01 18 02 17 03 00"), 3, isCan = false),
        )
    }
}
