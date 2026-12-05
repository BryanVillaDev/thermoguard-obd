package com.thermoguard.obd.core.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PidDecoderTest {

    private fun decode(m: Metric, raw: String): Double? = PidDecoder.decodeResponse(m, Elm327Parser.parse(raw, m.command))

    @Test fun coolantRequiredCases() {
        assertEquals(90.0, decode(Metric.COOLANT, "41 05 82\r\r")!!, 0.0)
        assertEquals(100.0, decode(Metric.COOLANT, "41 05 8C\r\r")!!, 0.0)
        assertEquals(110.0, decode(Metric.COOLANT, "41 05 96\r\r")!!, 0.0)
        assertEquals(110.0, decode(Metric.COOLANT, "410596\r\r")!!, 0.0)
    }

    @Test fun noDataIsNullNeverZero() {
        assertNull(decode(Metric.COOLANT, "NO DATA\r\r"))
        assertNull(decode(Metric.COOLANT, "SEARCHING...\rUNABLE TO CONNECT\r\r"))
        assertNull(decode(Metric.COOLANT, ""))
        assertNull(PidDecoder.decodeResponse(Metric.COOLANT, ElmResponse.Error(ElmError.TIMEOUT, "")))
    }

    @Test fun otherMetrics() {
        assertEquals(1726.0, decode(Metric.RPM, "41 0C 1A F8\r")!!, 0.0)
        assertEquals(60.0, decode(Metric.SPEED, "41 0D 3C\r")!!, 0.0)
        assertEquals(50.196, decode(Metric.ENGINE_LOAD, "41 04 80\r")!!, 0.001)
        assertEquals(14.088, decode(Metric.ECU_VOLTAGE, "41 42 37 08\r")!!, 0.0001)
        assertEquals(30.0, decode(Metric.INTAKE_TEMP, "41 0F 46\r")!!, 0.0)
        assertEquals(95.0, decode(Metric.OIL_TEMP, "41 5C 87\r")!!, 0.0)
        assertEquals(-40.0, decode(Metric.COOLANT, "41 05 00\r")!!, 0.0)
    }

    @Test fun twoByteMetricWithOneByteIsNull() {
        assertNull(decode(Metric.RPM, "41 0C 1A\r"))
        assertNull(decode(Metric.ECU_VOLTAGE, "41 42 37\r"))
    }

    @Test fun adapterVoltage() {
        assertEquals(12.6, PidDecoder.parseAtrv(listOf("12.6V"))!!, 0.0)
        assertEquals(14.1, decode(Metric.ADAPTER_VOLTAGE, "14.1V\r\r")!!, 0.0)
        assertNull(decode(Metric.ADAPTER_VOLTAGE, "?\r\r"))
    }
}
