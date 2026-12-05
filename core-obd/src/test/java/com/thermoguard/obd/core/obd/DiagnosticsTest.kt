package com.thermoguard.obd.core.obd

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsTest {

    @Test fun vinFromCanMultiFrame() {
        val lines = listOf("014", "0:4902014A4D31", "1:424C3148353844", "2:31373132333435")
        assertEquals("JM1BL1H58D1712345", Diagnostics.vin(lines))
    }

    @Test fun vinFromLegacyLinesPerFrame() {
        val lines = listOf(
            "49020100000031", "490202474E4441", "490203314B3533", "490204344D3132", "490205333435 36",
        )
        assertEquals("1GNDA1K534M123456", Diagnostics.vin(lines))
    }

    @Test fun vinMissingIsNull() = assertNull(Diagnostics.vin(listOf("NO DATA")))

    @Test fun modelYearFromVin() {
        assertEquals(2013, Diagnostics.vinModelYear("JM1BL1H58D1712345", 2026))
        assertEquals(2004, Diagnostics.vinModelYear("1GNDA1K534M123456", 2026))
        assertEquals(2025, Diagnostics.vinModelYear("JM1BL1H58S1712345", 2026))
    }

    @Test fun readinessSparkWithIncompleteMonitors() {
        val r = Diagnostics.readiness(intArrayOf(0x82, 0x07, 0x65, 0x05))!!
        assertTrue(r.milOn)
        assertEquals(2, r.dtcCount)
        assertFalse(r.compressionIgnition)
        assertEquals(listOf("Catalizador", "Sistema EVAP"), r.incomplete.map { it.name })
        assertEquals(7, r.monitors.size) // 3 continuos + catalizador, EVAP, sondas, calentador
    }

    @Test fun readinessCompressionIgnitionUsesDieselNames() {
        val r = Diagnostics.readiness(intArrayOf(0x00, 0x0F, 0x40, 0x40))!!
        assertTrue(r.compressionIgnition)
        assertEquals(listOf("Filtro de partículas"), r.incomplete.map { it.name })
    }

    @Test fun freezeFrameValuesDecodedOrRaw() {
        assertEquals("62 °C", Diagnostics.freezeFrameValue(0x05, intArrayOf(0x66))!!.value)
        assertEquals("850 rpm", Diagnostics.freezeFrameValue(0x0C, intArrayOf(0x0D, 0x48))!!.value)
        assertEquals("Lazo cerrado", Diagnostics.freezeFrameValue(0x03, intArrayOf(0x02, 0x00))!!.value)
        assertEquals("AB CD", Diagnostics.freezeFrameValue(0x99, intArrayOf(0xAB, 0xCD))!!.value)
    }

    @Test fun mode06RecordsWithPaddingAndSignedUasid() {
        val tests = Mode06.parse(listOf("013", "0:4601010A01C2", "1:000003E8011010", "2:00780000006400"))
        assertEquals(2, tests.size)
        assertTrue(tests[0].passed)
        assertFalse(tests[1].passed) // 120 sobre maximo 100
        val signed = Mode06.parse(listOf("4601818FFF6000"))
        assertTrue(signed.isEmpty()) // registro incompleto: no se inventa
        val neg = Mode06.parse(listOf("00A", "0:46018181FF9C", "1:FF380064000000"))
        assertEquals(-100, neg[0].value)
        assertEquals(-200, neg[0].min)
        assertTrue(neg[0].passed)
    }

    @Test fun whitelistAllowsReadModesOnly() {
        listOf("0101", "020000", "020C00", "0600", "0621", "0902", "090A", "0A", "03", "07").forEach {
            assertTrue(it, Elm327Client.isReadOnly(it))
        }
        listOf("04", "0400", "08", "0801", "2F", "31", "0A00", "02000", "06ZZ", "1001").forEach {
            assertFalse(it, Elm327Client.isReadOnly(it))
        }
    }

    @Test fun fullScanAgainstDemoVehicleAndDiff() = runTest {
        val c = Elm327Client(DemoVehicleTransport(latencyMs = 0))
        val init = c.initialize()
        assertTrue(init.ecuResponded)
        val supported = c.detectSupportedPids(init.firstBitmap)
        val scanner = DiagnosticScanner(c) { 0L }

        val before = scanner.scan(supported)
        assertEquals("JM1BL1H58D1712345", before.vin)
        assertEquals("ECM-EngineControl", before.ecuName)
        assertEquals(listOf("P0128", "P0171"), before.stored)
        assertEquals(listOf("P0171"), before.pending)
        assertEquals(listOf("P0128"), before.permanent)
        assertEquals("P0128", before.freezeFrame!!.dtc)
        assertEquals("62 °C", before.freezeFrame!!.values.first { it.pid == 0x05 }.value)
        assertEquals(listOf("Catalizador", "Sistema EVAP"), before.readiness!!.incomplete.map { it.name })
        assertEquals(3, before.mode06!!.size)
        assertEquals(1, before.mode06!!.count { !it.passed })

        val after = scanner.scan(supported)
        val diff = ScanDiff.of(before, after)
        assertEquals(listOf("P0171"), diff.clearedCodes)
        assertTrue(diff.newCodes.isEmpty())
        assertEquals(listOf("Catalizador"), diff.monitorsCompleted)
        assertEquals(1, diff.testsNowPassing.size)
        assertFalse(diff.isEmpty)
    }
}
