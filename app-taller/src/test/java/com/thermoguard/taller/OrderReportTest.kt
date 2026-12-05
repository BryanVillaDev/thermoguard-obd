package com.thermoguard.taller

import com.thermoguard.obd.core.obd.Monitor
import com.thermoguard.obd.core.obd.MonitorTest
import com.thermoguard.obd.core.obd.Readiness
import com.thermoguard.obd.core.obd.ScanResult
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class OrderReportTest {

    private fun scan(stored: List<String>, catDone: Boolean, permanent: List<String>? = emptyList()) = ScanResult(
        at = 0, protocol = "A6", adapter = "ELM327 v1.5", vin = "JM1BL1H58D1712345", ecuName = null,
        readiness = Readiness(true, stored.size, false, listOf(Monitor("Catalizador", catDone))),
        stored = stored, pending = emptyList(), permanent = permanent, freezeFrame = null,
        mode06 = listOf(MonitorTest(0x21, 0x82, 0x01, 100, 0, if (catDone) 300 else 50)), notes = emptyList(),
    )

    @Test fun reportHasBothScansAndTheDiff() {
        val o = WorkOrder("id", 0, "OT-17", "JP", "Tira al acelerar", "123456", "ABC123",
            before = scan(listOf("P0128", "P0171"), catDone = false), after = scan(listOf("P0128"), catDone = true, permanent = null))
        val t = OrderReport.text(o, ZoneOffset.UTC)
        assertTrue(t, t.contains("ORDEN OT-17"))
        assertTrue(t, t.contains("VIN: JM1BL1H58D1712345 (modelo 2013)"))
        assertTrue(t, t.contains("P0171: Mezcla demasiado pobre (banco 1)"))
        assertTrue(t, t.contains("INCOMPLETO  Catalizador"))
        assertTrue(t, t.contains("FUERA  Catalizador banco 1"))
        assertTrue(t, t.contains("Códigos permanentes: no soportado"))
        assertTrue(t, t.contains("Ya no aparece: P0171"))
        assertTrue(t, t.contains("Monitor completado: Catalizador"))
        assertTrue(t, t.contains("Prueba que ahora pasa: Catalizador banco 1"))
    }

    @Test fun unknownCodeIsNotInvented() {
        assertTrue(OrderReport.dtcLine("P1A2B").endsWith("descripción del fabricante (no incluida)"))
    }
}
