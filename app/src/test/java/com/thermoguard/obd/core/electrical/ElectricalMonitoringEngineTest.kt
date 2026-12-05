package com.thermoguard.obd.core.electrical

import com.thermoguard.obd.core.obd.PidDecoder
import com.thermoguard.obd.core.thermal.DrivingContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class ElectricalMonitoringEngineTest {

    private val s = 1000L
    private val running = VehicleSnapshot(rpm = 800.0, speedKmh = 0.0, coolantC = 90.0)

    private fun ElectricalMonitoringEngine.atrv(v: Double?, t: Long, vehicle: VehicleSnapshot = running) =
        onReading(VoltageSource.ATRV, v?.let { String.format(Locale.US, "%.1fV", it) } ?: "NO DATA", v, t, vehicle,
            if (v == null) "sin respuesta" else null)

    private fun ElectricalMonitoringEngine.ecu(v: Double?, t: Long, vehicle: VehicleSnapshot = running) =
        onReading(VoltageSource.ECU, v?.let { String.format(Locale.US, "41 42 %04X", (it * 1000).toInt()) } ?: "NO DATA", v, t, vehicle)

    private fun read(e: ElectricalMonitoringEngine, src: VoltageSource, v: Double, t: Long) =
        if (src == VoltageSource.ECU) e.ecu(v, t) else e.atrv(v, t)

    private fun List<ElectricalUpdate>.events() = flatMap { it.events }

    @Test fun reusedSampleIsNotAnIndependentReading() {
        val e = ElectricalMonitoringEngine()
        val spike = e.atrv(16.3, 0)
        // El CSV graba cada 2 s y el voltaje se lee cada 5 s: tres filas repiten la misma muestra.
        val rows = listOf(0L, 2 * s, 4 * s).map { e.row(it) }
        assertTrue(rows.all { it.atrvV == 16.3 && it.flag == ElectricalFlag.HIGH_ISOLATED })
        assertEquals(1, rows.map { it.atrvAt }.distinct().size)
        val back = e.atrv(13.9, 5 * s)
        assertEquals(listOf(ElectricalEventType.HIGH_VOLTAGE_ISOLATED), spike.events.map { it.type })
        assertTrue(back.events.isEmpty())
        assertEquals(ElectricalFlag.OK, e.row(6 * s).flag)
        assertTrue(e.row(6 * s).sampleId!! > spike.reading.sampleId)

        // Una lectura ATRV comparada contra tres de la ECU es un solo par, no tres.
        val d = ElectricalMonitoringEngine()
        val updates = listOf(d.atrv(13.4, 0), d.ecu(14.2, 500), d.ecu(14.2, 1000), d.ecu(14.2, 1500))
        assertTrue(updates.events().none { it.type == ElectricalEventType.SENSOR_DISCREPANCY })
    }

    @Test fun atrvOvervoltageIsNotSuppressedWhenEcuIsNormal() {
        val e = ElectricalMonitoringEngine()
        val updates = (0 until 3).flatMap { i ->
            listOf(e.ecu(14.0, i * 5 * s), e.atrv(15.8 + i * 0.1, i * 5 * s + 200))
        }
        val types = updates.events().map { it.type }
        assertTrue(types.containsAll(listOf(
            ElectricalEventType.HIGH_VOLTAGE_ISOLATED, ElectricalEventType.OVERVOLTAGE_SUSTAINED, ElectricalEventType.OVERVOLTAGE_CRITICAL,
        )))
        val critical = updates.events().single { it.type == ElectricalEventType.OVERVOLTAGE_CRITICAL }
        assertEquals(VoltageSource.ATRV, critical.source)
        assertEquals(16.0, critical.valueV!!, 1e-9)
        assertEquals(14.0, critical.otherV!!, 1e-9)
        assertEquals(-2.0, critical.deltaV!!, 1e-9) // ECU menos ATRV
        assertEquals(ElectricalSeverity.CRITICAL, e.alert?.severity)
        assertEquals(ElectricalFlag.OVERVOLTAGE_CRITICAL, e.row(10 * s + 300).flag)
    }

    @Test fun bothSourcesHighAtOnceConfirmWithoutWaiting() {
        val e = ElectricalMonitoringEngine()
        e.ecu(15.4, 0)
        val u = e.atrv(15.3, 300)
        assertEquals(ElectricalEventType.OVERVOLTAGE_SUSTAINED, u.events.single().type)
    }

    @Test fun sustainedDiscrepancyAboveHalfVolt() {
        fun run(atrv: Double, cfg: ElectricalConfig = ElectricalConfig()): List<ElectricalEvent> {
            val e = ElectricalMonitoringEngine(cfg)
            return (0 until 3).flatMap { i -> listOf(e.ecu(14.2, i * 5 * s), e.atrv(atrv, i * 5 * s + 300)) }.events()
        }
        val ev = run(13.5)
        val d = ev.single()
        assertEquals(ElectricalEventType.SENSOR_DISCREPANCY, d.type)
        assertEquals(ElectricalCategory.SENSOR_DISCREPANCY, d.category)
        assertEquals(3, d.independentCount)
        assertEquals(0.7, d.deltaV!!, 1e-9)
        assertTrue(run(13.8).isEmpty()) // 0,4 V: dentro de la tolerancia
        assertEquals(1, run(13.8, ElectricalConfig(maxDiscrepancyV = 0.3)).size) // parametro configurable
        // Lecturas lejanas en el tiempo no se comparan.
        val far = ElectricalMonitoringEngine()
        val farEvents = (0 until 3).flatMap { i -> listOf(far.ecu(14.2, i * 10 * s), far.atrv(13.5, i * 10 * s + 5 * s)) }.events()
        assertTrue(farEvents.isEmpty())
    }

    @Test fun communicationErrorIsNotAnAnomaly() {
        val e = ElectricalMonitoringEngine()
        val garbage = PidDecoder.parseAtrv(listOf("ELM327 v1.5"))
        assertNull(garbage)
        val updates = listOf(e.atrv(null, 0), e.atrv(garbage, 5 * s), e.atrv(null, 10 * s))
        val ev = updates.events().single()
        assertEquals(ElectricalEventType.COMMUNICATION_ERROR, ev.type)
        assertEquals(ElectricalCategory.COMMUNICATION_ERROR, ev.category)
        assertEquals(ElectricalSeverity.INFO, ev.severity)
        assertNull(e.alert) // informativo: no es una alerta
        assertEquals(ElectricalFlag.COMM_ERROR, e.row(10 * s).flag)
        assertNull(e.row(10 * s).atrvV) // nunca se inventa un valor
        assertEquals("NO DATA", e.row(10 * s).atrvRaw)

        // Un fallo entre dos lecturas altas no suma ni reinicia: siguen siendo dos lecturas independientes seguidas.
        val f = ElectricalMonitoringEngine()
        val seq = listOf(f.atrv(15.6, 0), f.atrv(null, 5 * s), f.atrv(15.7, 10 * s)).events().map { it.type }
        assertEquals(listOf(ElectricalEventType.HIGH_VOLTAGE_ISOLATED, ElectricalEventType.OVERVOLTAGE_SUSTAINED), seq)
    }

    @Test fun crankingRunningAndEngineOff() {
        val e = ElectricalMonitoringEngine()
        val off = VehicleSnapshot(rpm = 0.0)
        assertTrue(e.atrv(12.2, 0, off).events.isEmpty()) // apagado: 12,2 V es bateria en reposo
        assertEquals(EngineState.OFF, e.engineState)
        // Arranque: el motor de arranque baja el voltaje; no es anomalia.
        assertTrue(e.atrv(9.8, 1 * s, VehicleSnapshot(rpm = 200.0)).events.isEmpty())
        assertEquals(EngineState.CRANKING, e.engineState)
        assertTrue(e.atrv(11.9, 2 * s, running).events.isEmpty())
        assertEquals(EngineState.CRANKING, e.engineState) // el alternador aun estabiliza
        assertTrue(e.atrv(12.0, 13 * s, running).events.isEmpty())
        assertEquals(EngineState.RUNNING, e.engineState)
        assertEquals(ElectricalFlag.LOW_ISOLATED, e.row(13 * s).flag)
        val low = e.atrv(12.0, 18 * s, running).events.single()
        assertEquals(ElectricalEventType.LOW_VOLTAGE_SUSTAINED, low.type)
        assertEquals(ElectricalSeverity.WARNING, low.severity)
        assertEquals(EngineState.RUNNING, low.engineState)
        assertTrue(low.message.contains("No se atribuye al electroventilador"))

        // Motor apagado: el umbral es el de bateria baja y el aviso es preventivo.
        val p = ElectricalMonitoringEngine()
        val parked = listOf(p.atrv(11.2, 0, off), p.atrv(11.2, 5 * s, off)).events().single()
        assertEquals(ElectricalSeverity.ADVISORY, parked.severity)
        assertEquals(EngineState.OFF, parked.engineState)

        // Sobretension con el motor apagado: se conserva y avisa, con la nota sobre la medicion.
        val high = ElectricalMonitoringEngine().atrv(16.0, 0, off).events.single()
        assertEquals(ElectricalEventType.HIGH_VOLTAGE_ISOLATED, high.type)
        assertTrue(high.message.contains("revisar también la medición"))

        // Sin RPM decide el contexto de ThermalIntelligence.
        val c = ElectricalMonitoringEngine()
        assertEquals(EngineState.OFF, c.updateEngine(null, DrivingContext.ENGINE_OFF, 0))
        assertEquals(EngineState.UNKNOWN, ElectricalMonitoringEngine().updateEngine(null, null, 0))
        // Conectado con el motor ya en marcha: no hubo arranque que esperar.
        assertEquals(EngineState.RUNNING, ElectricalMonitoringEngine().updateEngine(800.0, null, 0))
    }

    /** Caso real del 5 de diciembre: picos aislados de 16,3 V cada 4 min entre lecturas de 13,9 V. */
    @Test fun december5IsolatedSpikesFromEitherSource() {
        for (spiking in VoltageSource.entries) {
            val e = ElectricalMonitoringEngine()
            val all = mutableListOf<ElectricalEvent>()
            var t = 0L
            while (t < 30 * 60 * s) {
                val spike = t > 0 && t % (4 * 60 * s) == 0L
                // La otra fuente se lee justo antes, como en el sondeo: el pico tiene con que compararse.
                all += read(e, ElectricalMonitoringEngine.otherOf(spiking), 13.9, t).events
                val u = read(e, spiking, if (spike) 16.3 else 13.9, t + 300)
                all += u.events
                if (spike) {
                    val isolated = u.events.first()
                    assertEquals(ElectricalEventType.HIGH_VOLTAGE_ISOLATED, isolated.type)
                    assertEquals(16.3, isolated.valueV!!, 1e-9) // se conserva como evidencia
                    assertEquals(13.9, isolated.otherV!!, 1e-9)
                    // La fila del CSV dice lo mismo que la alerta: el valor de esa fuente y el id del evento.
                    val row = e.row(t + 1300)
                    assertEquals(u.events.last().id, row.eventId)
                    assertEquals(16.3, if (spiking == VoltageSource.ECU) row.ecuV!! else row.atrvV!!, 1e-9)
                    assertTrue(row.flag == ElectricalFlag.HIGH_ISOLATED || row.flag == ElectricalFlag.HIGH_INTERMITTENT)
                }
                t += 5 * s
            }
            val types = all.map { it.type }.toSet()
            assertTrue(spiking.name, ElectricalEventType.OVERVOLTAGE_SUSTAINED !in types)
            assertTrue(spiking.name, ElectricalEventType.OVERVOLTAGE_CRITICAL !in types)
            assertTrue(spiking.name, ElectricalEventType.SENSOR_DISCREPANCY !in types) // un solo par en desacuerdo
            assertTrue(spiking.name, ElectricalEventType.HIGH_VOLTAGE_INTERMITTENT in types)
            assertEquals(7, all.count { it.type == ElectricalEventType.HIGH_VOLTAGE_ISOLATED })
            assertTrue(all.all { it.category != ElectricalCategory.COMMUNICATION_ERROR })
        }
    }
}
