package com.thermoguard.obd.core.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StandardPidsTest {

    private fun decode(p: StandardPid, raw: String): Double? = StandardPids.decode(p, Elm327Parser.parse(raw, p.command))
    private fun ok(raw: String) = Elm327Parser.parse(raw, "")

    @Test fun formulasJ1979() {
        assertEquals(40.0, decode(StandardPid.INTAKE_TEMP, "41 0F 50\r\r")!!, 0.0)
        assertEquals(-40.0, decode(StandardPid.INTAKE_TEMP, "41 0F 00\r\r")!!, 0.0)
        assertEquals(5.0, decode(StandardPid.MAF, "41 10 01 F4\r\r")!!, 1e-9)
        assertEquals(655.35, decode(StandardPid.MAF, "41 10 FF FF\r\r")!!, 1e-9)
        assertEquals(33.0, decode(StandardPid.MAP, "41 0B 21\r\r")!!, 0.0)
        assertEquals(0.0, decode(StandardPid.TIMING_ADVANCE, "41 0E 80\r\r")!!, 0.0)
        assertEquals(10.0, decode(StandardPid.TIMING_ADVANCE, "41 0E 94\r\r")!!, 0.0)
        assertEquals(-64.0, decode(StandardPid.TIMING_ADVANCE, "41 0E 00\r\r")!!, 0.0)
        assertEquals(0.0, decode(StandardPid.STFT_B1, "41 06 80\r\r")!!, 0.0)
        assertEquals(-100.0, decode(StandardPid.STFT_B1, "41 06 00\r\r")!!, 0.0)
        assertEquals(99.21875, decode(StandardPid.LTFT_B1, "41 07 FF\r\r")!!, 1e-9)
        assertEquals(3.125, decode(StandardPid.LTFT_B1, "41 07 84\r\r")!!, 1e-9)
        assertEquals(300.0, decode(StandardPid.RUN_TIME, "41 1F 01 2C\r\r")!!, 0.0)
        assertEquals(20.0, decode(StandardPid.AMBIENT_TEMP, "41 46 3C\r\r")!!, 0.0)
        assertEquals(101.0, decode(StandardPid.BAROMETRIC, "41 33 65\r\r")!!, 0.0)
        assertEquals(90.0, decode(StandardPid.OIL_TEMP, "41 5C 82\r\r")!!, 0.0)
        assertEquals(1726.0, decode(StandardPid.RPM, "410C1AF8\r\r")!!, 0.0)
    }

    @Test fun echoAndTwoEcus() {
        assertEquals(40.0, decode(StandardPid.INTAKE_TEMP, "010F\r41 0F 50\r\r>")!!, 0.0)
        // La primera ECU con longitud exacta gana.
        assertEquals(50.0, decode(StandardPid.INTAKE_TEMP, "41 0F 5A\r41 0F 50\r\r")!!, 0.0)
    }

    @Test fun invalidIsNull() {
        assertNull(decode(StandardPid.INTAKE_TEMP, "NO DATA\r\r"))
        assertNull(decode(StandardPid.INTAKE_TEMP, "CAN ERROR\r\r"))
        assertNull(decode(StandardPid.INTAKE_TEMP, "41 05 50\r\r")) // otro PID
        assertNull(decode(StandardPid.INTAKE_TEMP, "42 0F 50\r\r")) // otro modo
        assertNull(decode(StandardPid.INTAKE_TEMP, "7F 01 12\r\r")) // respuesta negativa
        assertNull(decode(StandardPid.MAF, "41 10 01\r\r")) // corta
        assertNull(decode(StandardPid.INTAKE_TEMP, "41 0F 50 00\r\r")) // larga
        assertNull(decode(StandardPid.INTAKE_TEMP, "41 0F 5\r\r")) // basura
        assertNull(decode(StandardPid.INTAKE_TEMP, "41 0F ZZ\r\r"))
    }

    /** Lista que declara este carro en 0100. */
    private val declared = setOf(0x01, 0x03, 0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10, 0x11,
        0x13, 0x15, 0x1C, 0x1F, 0x20)

    @Test fun bitmapMatchesDeclaredList() {
        assertEquals(declared, StandardPids.supported(0x00, ok("41 00 BE 3F A8 13\r\r")))
        assertEquals(declared, StandardPids.supported(0x00, ok("4100BE3FA813\r\r")))
    }

    @Test fun bitmapUnionOfEcusAndChain() {
        val pcmTcm = ok("41 00 BE 3F A8 13\r41 00 98 58 80 01\r\r") // TCM agrega 0x0A
        val s = StandardPids.supported(mapOf(
            0x00 to pcmTcm,
            0x20 to ok("41 20 00 00 00 01\r\r"),
            0x40 to ok("41 40 40 00 00 00\r\r"),
            0x60 to Elm327Parser.parse("NO DATA\r\r", "0160"),
        ))
        assertEquals(declared + setOf(0x0A, 0x40, 0x42), s)
        assertEquals(StandardPids.OptionalSupport(false, false, false), StandardPids.optionalSupport(s))
    }

    @Test fun bitmapInvalidIgnored() {
        assertTrue(StandardPids.supported(0x00, ok("41 00 BE 3F\r\r")).isEmpty())
        assertTrue(StandardPids.supported(0x20, ok("41 00 BE 3F A8 13\r\r")).isEmpty()) // otro bitmap
        assertTrue(StandardPids.supported(0x00, Elm327Parser.parse("NO DATA\r\r", "0100")).isEmpty())
    }

    @Test fun optionalSupportDetected() {
        // 0x46 es el bit 6 de 0140: byte A = 0000 0100.
        assertEquals(StandardPids.OptionalSupport(true, false, false),
            StandardPids.optionalSupport(StandardPids.supported(0x40, ok("41 40 04 00 00 00\r\r"))))
        assertEquals(StandardPids.OptionalSupport(true, false, false), StandardPids.optionalSupport(setOf(0x46)))
        assertEquals(StandardPids.OptionalSupport(true, true, true), StandardPids.optionalSupport(setOf(0x33, 0x46, 0x5C)))
        // 0x5C es el bit 28 de 0140: byte D = 0001 0000.
        assertTrue(0x5C in StandardPids.supported(0x40, ok("41 40 00 00 00 10\r\r")))
        // 0x33 es el bit 19 de 0120: byte C = 0010 0000.
        assertTrue(0x33 in StandardPids.supported(0x20, ok("41 20 00 00 20 00\r\r")))
    }

    @Test fun milStatusDecoded() {
        val st = MilStatus.fromResponse(ok("41 01 81 07 65 00\r41 01 00 04 00 00\r\r"))
        assertEquals(2, st.size)
        val pcm = st[0]
        assertTrue(pcm.milOn)
        assertEquals(1, pcm.dtcCount)
        assertFalse(pcm.compressionIgnition)
        assertEquals(listOf(0x81, 0x07, 0x65, 0x00), pcm.raw)
        val avail = pcm.monitors.filter { it.available }.map { it.name }
        assertEquals(listOf("Fallo de encendido", "Sistema de combustible", "Componentes", "Catalizador",
            "Sistema evaporativo", "Sensor de oxigeno", "Calefactor sensor de oxigeno"), avail)
        assertTrue(pcm.monitors.filter { it.available }.all { it.complete })
        assertFalse(st[1].milOn)
        assertEquals(0, st[1].dtcCount)

        val incomplete = MilStatus.fromResponse(ok("41 01 00 17 65 21\r\r")).single()
        val byName = incomplete.monitors.associateBy { it.name }
        assertFalse(byName.getValue("Fallo de encendido").complete)
        assertTrue(byName.getValue("Sistema de combustible").complete)
        assertFalse(byName.getValue("Catalizador").complete)
        assertFalse(byName.getValue("Sensor de oxigeno").complete)
        assertTrue(byName.getValue("Sistema evaporativo").complete)
        assertFalse(byName.getValue("EGR/VVT").available)
        assertFalse(byName.getValue("EGR/VVT").complete)
    }

    @Test fun milStatusInvalid() {
        assertTrue(MilStatus.fromResponse(ok("41 01 81 07 65\r\r")).isEmpty())
        assertTrue(MilStatus.fromResponse(Elm327Parser.parse("NO DATA\r\r", "0101")).isEmpty())
        assertNull(MilStatus.decode(intArrayOf(1, 2, 3)))
        assertTrue(MilStatus.decode(intArrayOf(0, 0x08, 0, 0))!!.compressionIgnition)
    }

    @Test fun freezeFrameRequests() {
        assertEquals(listOf("020200", "020400", "020500", "020600", "020700", "020C00", "020D00", "021100"), FreezeFrame.REQUESTS)
    }

    @Test fun freezeFrameDecoded() {
        fun r(raw: String) = Elm327Parser.parse(raw, "")
        assertEquals("P0133", FreezeFrame.decodeDtc(r("020200\r42 02 00 01 33\r\r>")))
        assertEquals("P0133", FreezeFrame.decodeDtc(r("42 02 00 00 00\r42 02 00 01 33\r\r"))) // TCM sin cuadro
        assertNull(FreezeFrame.decodeDtc(r("42 02 00 00 00\r\r")))
        assertNull(FreezeFrame.decodeDtc(r("NO DATA\r\r")))
        assertEquals(100.0, FreezeFrame.decode(StandardPid.COOLANT, r("42 05 00 8C\r\r"))!!, 0.0)
        assertEquals(1726.0, FreezeFrame.decode(StandardPid.RPM, r("42 0C 00 1A F8\r\r"))!!, 0.0)
        assertEquals(50.0, FreezeFrame.decode(StandardPid.SPEED, r("42 0D 00 32\r\r"))!!, 0.0)
        assertEquals(100.0, FreezeFrame.decode(StandardPid.THROTTLE, r("42 11 00 FF\r\r"))!!, 1e-9)
        assertEquals(-3.125, FreezeFrame.decode(StandardPid.STFT_B1, r("42 06 00 7C\r\r"))!!, 1e-9)
        assertEquals(40.0, FreezeFrame.decode(StandardPid.ENGINE_LOAD, r("42 04 00 66\r\r"))!!, 1e-9)
        assertNull(FreezeFrame.decode(StandardPid.COOLANT, r("42 05 01 8C\r\r"))) // otro cuadro
        assertNull(FreezeFrame.decode(StandardPid.COOLANT, r("41 05 8C\r\r"))) // modo 01
        assertNull(FreezeFrame.decode(StandardPid.COOLANT, r("42 05 00\r\r"))) // sin datos
        assertNull(FreezeFrame.decode(StandardPid.RPM, r("42 0C 00 1A\r\r")))
    }

    @Test fun authorizedCommandsAreClosedAndReadOnly() {
        val derived = StandardPids.BITMAP_BASES.map { "01%02X".format(it) } + "0101" +
            listOf(StandardPid.INTAKE_TEMP, StandardPid.MAF, StandardPid.MAP, StandardPid.TIMING_ADVANCE, StandardPid.STFT_B1,
                StandardPid.LTFT_B1, StandardPid.RUN_TIME, StandardPid.AMBIENT_TEMP, StandardPid.BAROMETRIC,
                StandardPid.OIL_TEMP).map { it.command } +
            DtcReader.MODES.map { DtcReader.command(it) } + FreezeFrame.REQUESTS
        assertEquals(derived.toSet(), StandardPids.AUTHORIZED_COMMANDS)
        assertEquals(26, StandardPids.AUTHORIZED_COMMANDS.size)
        val forbidden = listOf("04", "14", "2E", "2F", "31", "10", "27", "3B")
        for (c in StandardPids.AUTHORIZED_COMMANDS) {
            assertFalse(c, forbidden.any { c.startsWith(it) })
            assertTrue(c, c == c.uppercase() && c.all { it.isDigit() || it in 'A'..'F' })
        }
    }
}
