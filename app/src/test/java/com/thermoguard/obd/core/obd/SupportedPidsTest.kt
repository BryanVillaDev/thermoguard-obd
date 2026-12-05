package com.thermoguard.obd.core.obd

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SupportedPidsTest {

    @Test fun decodesRealBitmap() {
        val s = SupportedPids.fromBitmap(0x00, intArrayOf(0xBE, 0x3E, 0xB8, 0x11))
        assertTrue(0x01 in s && 0x04 in s && 0x05 in s && 0x0C in s && 0x0D in s && 0x0F in s)
        assertTrue(0x1C in s && 0x20 in s)
        assertFalse(0x02 in s || 0x08 in s || 0x09 in s || 0x10 in s || 0x1F in s)
        assertEquals(17, s.size)
    }

    @Test fun baseOffsetAndShortBitmap() {
        assertEquals(setOf(0x41, 0x60), SupportedPids.fromBitmap(0x40, intArrayOf(0x80, 0, 0, 0x01)))
        assertTrue(SupportedPids.fromBitmap(0x00, intArrayOf(0xFF, 0xFF)).isEmpty())
    }

    @Test fun chainStopsWhen0x20Unsupported() = runTest {
        val t = FakeTransport().apply {
            reply("0100", "4100BE3EB810\r\r>")
            reply("0120", "412080000001\r\r>")
        }
        val s = Elm327Client(t) { t.now }.detectSupportedPids()
        assertTrue(0x05 in s)
        assertFalse(0x20 in s)
        assertFalse("no debe pedir 0120", "0120" in t.written)
    }

    @Test fun chainFollowsUntilLastSupportedBitmap() = runTest {
        val t = FakeTransport().apply {
            reply("0100", "4100BE3EB811\r\r>")
            reply("0120", "412080000001\r\r>")
            reply("0140", "414040000000\r\r>")
        }
        val s = Elm327Client(t) { t.now }.detectSupportedPids()
        assertTrue(0x21 in s && 0x40 in s && 0x42 in s)
        assertFalse(0x60 in s)
        assertFalse("0160" in t.written)
    }
}
