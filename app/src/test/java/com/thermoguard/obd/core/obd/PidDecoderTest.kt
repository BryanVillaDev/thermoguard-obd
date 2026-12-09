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

    /** Secundarios estandar a 10 s, con valores de ejemplo de SAE J1979. */
    @Test fun standardSecondaryPids() {
        assertEquals(30.0, decode(Metric.INTAKE_TEMP, "41 0F 46")!!, 1e-9)
        assertEquals(4.6, decode(Metric.MAF, "41 10 01 CC")!!, 1e-9)
        assertEquals(33.0, decode(Metric.MAP, "41 0B 21")!!, 1e-9)
        assertEquals(8.0, decode(Metric.TIMING_ADVANCE, "41 0E 90")!!, 1e-9)
        assertEquals(-3.125, decode(Metric.STFT1, "41 06 7C")!!, 1e-9)
        assertEquals(1.5625, decode(Metric.LTFT1, "41 07 82")!!, 1e-9)
        assertEquals(300.0, decode(Metric.RUN_TIME, "41 1F 01 2C")!!, 1e-9)
        assertEquals(24.0, decode(Metric.AMBIENT_TEMP, "41 46 40")!!, 1e-9)
        assertEquals(75.0, decode(Metric.BARO, "41 33 4B")!!, 1e-9)
        assertNull("otro PID no se acepta", decode(Metric.MAP, "41 0C 21"))
        assertNull(decode(Metric.MAF, "41 10 01"))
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

    @Test fun atrvStrictValid() {
        fun p(vararg lines: String) = PidDecoder.parseAtrv(lines.toList())
        assertEquals(12.6, p("12.6V")!!, 0.0)
        assertEquals(14.1, p("14.10V")!!, 0.0)
        assertEquals(9.0, p("9V")!!, 0.0)
        assertEquals(13.9, p(" 13.9 V ")!!, 0.0)
        // Alto pero posible: se acepta, se conserva como evidencia.
        assertEquals(16.3, p("16.3V")!!, 0.0)
        assertEquals(14.1, decode(Metric.ADAPTER_VOLTAGE, "ATRV\r14.1V\r\r>")!!, 0.0) // eco antes de ATE0
    }

    @Test fun atrvStrictRejectsGarbageUnitsAndTruncation() {
        fun p(vararg lines: String) = PidDecoder.parseAtrv(lines.toList())
        // Basura y respuestas de otro comando
        assertNull(p("ELM327 v1.5"))
        assertNull(p("41 05 7B"))
        assertNull(p("OK"))
        assertNull(p("12.6V", "41 0C 1A F8")) // respuesta corrida: dos lineas
        assertNull(p())
        // Unidades raras o formato ajeno
        assertNull(p("12.6mV"))
        assertNull(p("12.6A"))
        assertNull(p("12,6V"))
        assertNull(p("12.6v"))
        assertNull(p("V12.6"))
        assertNull(p("12.6VV"))
        assertNull(p("1.2.6V"))
        assertNull(p("126V"))
        assertNull(p("12.645V"))
        // Truncadas
        assertNull(p("12.6"))
        assertNull(p("12."))
        assertNull(p("12.V"))
        assertNull(p("V"))
        assertNull(p("1"))
        // Fuera de lo que el adaptador puede medir estando vivo
        assertNull(p("0.0V"))
        assertNull(p("5.9V"))
        assertNull(p("30.1V"))
        assertNull(p("99.9V"))
    }
}
