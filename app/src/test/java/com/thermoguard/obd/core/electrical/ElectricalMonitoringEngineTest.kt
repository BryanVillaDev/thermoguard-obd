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

    @Test fun atrvOvervoltageWithNormalEcuIsUncorroboratedNotCritical() {
        val e = ElectricalMonitoringEngine()
        val updates = (0 until 3).flatMap { i ->
            listOf(e.ecu(14.0, i * 5 * s), e.atrv(15.8 + i * 0.1, i * 5 * s + 200))
        }
        val types = updates.events().map { it.type }
        // No se suprime: queda como evidencia y avisa, pero la ECU (prioritaria) no lo confirma.
        assertTrue(types.containsAll(listOf(ElectricalEventType.HIGH_VOLTAGE_ISOLATED, ElectricalEventType.OVERVOLTAGE_UNCORROBORATED)))
        assertTrue(ElectricalEventType.OVERVOLTAGE_CRITICAL !in types)
        assertTrue(ElectricalEventType.OVERVOLTAGE_CONFIRMED !in types)
        val u = updates.events().single { it.type == ElectricalEventType.OVERVOLTAGE_UNCORROBORATED }
        assertEquals(VoltageSource.ATRV, u.source)
        assertEquals(ElectricalSeverity.ADVISORY, u.severity)
        assertEquals(14.0, u.otherV!!, 1e-9)
        assertEquals(-1.9, u.deltaV!!, 1e-9) // ECU menos ATRV
        assertEquals(ElectricalFlag.OVERVOLTAGE_UNCORROBORATED, e.row(10 * s + 300).flag)

        // Sin la ECU para contrastar, el ATRV alto avisa con mas peso.
        val alone = ElectricalMonitoringEngine()
        val ev = listOf(alone.atrv(16.0, 0), alone.atrv(16.1, 5 * s), alone.atrv(16.2, 10 * s)).events()
        assertEquals(ElectricalSeverity.WARNING, ev.single { it.type == ElectricalEventType.OVERVOLTAGE_UNCORROBORATED }.severity)
        assertTrue(ev.none { it.type == ElectricalEventType.OVERVOLTAGE_CRITICAL })

        // La ECU alta sin el ATRV que la acompane tambien es no corroborada, con peso de advertencia.
        val ecuHigh = ElectricalMonitoringEngine()
        val ecuEv = (0 until 2).flatMap { i -> listOf(ecuHigh.atrv(14.0, i * 5 * s), ecuHigh.ecu(15.6, i * 5 * s + 200)) }.events()
        assertEquals(ElectricalSeverity.WARNING, ecuEv.single { it.type == ElectricalEventType.OVERVOLTAGE_UNCORROBORATED }.severity)
    }

    @Test fun confirmedByBothSourcesEscalatesToCritical() {
        val e = ElectricalMonitoringEngine()
        val ev = (0 until 3).flatMap { i -> listOf(e.ecu(15.6, i * 5 * s), e.atrv(15.7, i * 5 * s + 200)) }.events()
        assertTrue(ev.any { it.type == ElectricalEventType.OVERVOLTAGE_CONFIRMED })
        val c = ev.single { it.type == ElectricalEventType.OVERVOLTAGE_CRITICAL }
        assertEquals(ElectricalSeverity.CRITICAL, c.severity)
        assertEquals(ElectricalFlag.OVERVOLTAGE_CRITICAL, e.row(10 * s + 300).flag)
    }

    /** ATRV y ECU leidos casi juntos cada 5 s; el ATRV marca la ECU + [offset] con algo de ruido. */
    private fun ElectricalMonitoringEngine.trip(from: Long, pairs: Int, ecuV: (Int) -> Double, atrvV: (Int, Double) -> Double,
                                                vehicle: VehicleSnapshot = VehicleSnapshot(rpm = 1500.0, speedKmh = 40.0)): List<ElectricalUpdate> =
        (0 until pairs).flatMap { i ->
            val t = from + i * 5 * s
            val v = ecuV(i)
            listOf(ecu(v, t, vehicle), atrv(atrvV(i, v), t + 120, vehicle))
        }

    /** Viaje real del 5 de diciembre, 15:04: ATRV 2,19 V por encima de la ECU en todo el recorrido. */
    @Test fun december5SystematicOffsetIsDetectedAndNotAnOvervoltage() {
        val e = ElectricalMonitoringEngine()
        val noise = listOf(0.0, 0.1, -0.1, 0.05, -0.05)
        val ups = e.trip(0, 300, { i -> 13.9 + noise[i % 5] }, { i, v -> v + 2.19 + noise[(i + 2) % 5] })
        val ev = ups.events()
        val offset = ev.single { it.type == ElectricalEventType.SYSTEMATIC_OFFSET }
        assertEquals(ElectricalCategory.SENSOR_DISCREPANCY, offset.category)
        assertEquals(ElectricalSeverity.INFO, offset.severity)
        assertTrue(offset.message.contains("multímetro"))
        assertEquals(2.19, e.offset!!, 0.1)
        assertTrue(ev.none { it.type == ElectricalEventType.OVERVOLTAGE_CRITICAL || it.type == ElectricalEventType.OVERVOLTAGE_CONFIRMED })
        // Solo los primeros ~30 s, antes de reconocer el desfase, avisan; despues nada mas.
        val lastAdvisory = ev.filter { it.severity >= ElectricalSeverity.ADVISORY }.maxOf { it.at }
        assertTrue(lastAdvisory <= offset.at)
        assertNull(e.alert)
        val row = e.row(300 * 5 * s)
        assertEquals(ElectricalFlag.SENSOR_OFFSET, row.flag)
        // Sin correccion: el CSV guarda lo que el adaptador contesto y voltage_v sigue siendo la ECU.
        assertEquals(VoltageSource.ECU, row.source)
        assertTrue(row.atrvV!! > 15.5)
        assertEquals(row.ecuV!!, row.voltageV!!, 1e-9)
    }

    @Test fun withKnownOffsetAtrvLeavingItIsNotSuppressed() {
        val e = ElectricalMonitoringEngine()
        e.trip(0, 10, { 13.9 }, { _, v -> v + 2.2 })
        // El ATRV se dispara a 18,5 V con la ECU quieta: se sale del desfase, avisa y es discrepancia.
        val ev = e.trip(10 * 5 * s, 3, { 13.9 }, { _, _ -> 18.5 }).events().map { it.type }
        assertTrue(ElectricalEventType.HIGH_VOLTAGE_ISOLATED in ev)
        assertTrue(ElectricalEventType.OVERVOLTAGE_UNCORROBORATED in ev)
        assertTrue(ElectricalEventType.SENSOR_DISCREPANCY in ev)

        // La ECU sube y el ATRV sube con ella (mismo desfase): sobretension confirmada por ambas.
        val c = ElectricalMonitoringEngine()
        c.trip(0, 10, { 13.9 }, { _, v -> v + 2.2 })
        val up = c.trip(10 * 5 * s, 3, { 15.8 }, { _, v -> v + 2.2 }).events().map { it.type }
        assertTrue(ElectricalEventType.OVERVOLTAGE_CONFIRMED in up)
        assertTrue(ElectricalEventType.OVERVOLTAGE_CRITICAL in up)

        // La ECU sube y el ATRV no se mueve: la ECU sola, no corroborada.
        val n = ElectricalMonitoringEngine()
        n.trip(0, 10, { 13.9 }, { _, v -> v + 2.2 })
        val alone = n.trip(10 * 5 * s, 2, { 15.8 }, { _, _ -> 16.1 }).events()
        assertTrue(alone.none { it.type == ElectricalEventType.OVERVOLTAGE_CONFIRMED })
        assertEquals(VoltageSource.ECU, alone.single { it.type == ElectricalEventType.OVERVOLTAGE_UNCORROBORATED }.source)
    }

    /** Viaje real del 5 de diciembre, 18:10: en marcha minima a 101 °C la dispersion sube y el desfase no debe perderse. */
    @Test fun establishedOffsetSurvivesNoisyIdle() {
        val e = ElectricalMonitoringEngine()
        e.trip(0, 20, { 13.9 }, { _, v -> v + 2.3 })
        assertEquals(2.3, e.offset!!, 0.05)
        // Pares desfasados en el tiempo: la ECU cae y se recupera entre lecturas, el ATRV con 0,1 V de resolucion.
        val jitter = listOf(0.0, 0.5, -0.4, 0.3, -0.3, 0.6, -0.5)
        val ev = e.trip(20 * 5 * s, 40, { i -> 13.4 + jitter[i % 7] }, { i, v -> v + 2.3 + jitter[(i + 3) % 7] })
        assertEquals(2.3, e.offset!!, 0.4)
        assertTrue(ev.events().none { it.type == ElectricalEventType.OVERVOLTAGE_UNCORROBORATED })
    }

    @Test fun noisyDifferencesAreNotASystematicOffset() {
        val e = ElectricalMonitoringEngine()
        val diffs = listOf(0.1, 1.5, -0.8, 2.0, 0.3, 1.2, -0.5, 0.9)
        e.trip(0, 40, { 13.9 }, { i, v -> v + diffs[i % diffs.size] })
        assertNull(e.offset)
    }

    @Test fun idleVoltageDropIsAnObservationForThermalCorrelation() {
        val e = ElectricalMonitoringEngine()
        val idle = VehicleSnapshot(rpm = 750.0, speedKmh = 0.0)
        val ev = e.trip(0, 10, { i -> if (i < 6) 14.0 else 13.55 }, { _, v -> v + 2.2 }, idle).events()
        val drop = ev.single { it.type == ElectricalEventType.IDLE_VOLTAGE_DROP }
        assertEquals(ElectricalSeverity.INFO, drop.severity) // ni alerta ni notificacion
        assertEquals(VoltageSource.ECU, drop.source)
        assertTrue(drop.message.contains("no se atribuye"))
        assertNull(e.alert)
        assertEquals(listOf(drop), e.idleDropsBetween(0, 60 * s))
        assertTrue(e.idleDropsBetween(60 * s, 120 * s).isEmpty())
        assertEquals(ElectricalFlag.IDLE_VOLTAGE_DROP, e.row(46 * s).flag)

        // La misma caida en movimiento no es de ralenti.
        val m = ElectricalMonitoringEngine()
        val moving = m.trip(0, 10, { i -> if (i < 6) 14.0 else 13.55 }, { _, v -> v + 2.2 }).events()
        assertTrue(moving.none { it.type == ElectricalEventType.IDLE_VOLTAGE_DROP })
    }

    @Test fun bothSourcesHighAtOnceConfirmWithoutWaiting() {
        val e = ElectricalMonitoringEngine()
        e.ecu(15.4, 0)
        val u = e.atrv(15.3, 300)
        assertEquals(ElectricalEventType.OVERVOLTAGE_CONFIRMED, u.events.single().type)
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
        assertEquals(listOf(ElectricalEventType.HIGH_VOLTAGE_ISOLATED, ElectricalEventType.OVERVOLTAGE_UNCORROBORATED), seq)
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

    /**
     * Repite las columnas electricas de un CSV real (THERMOGUARD_REPLAY_CSV): cada lectura independiente entra
     * una vez, por su momento de adquisicion. Imprime el desfase, los eventos y las banderas resultantes.
     */
    @Test fun replayRealCsvIfProvided() {
        val path = System.getenv("THERMOGUARD_REPLAY_CSV") ?: return
        val lines = java.io.File(path).readLines()
        val h = lines.first().split(',')
        fun col(r: List<String>, n: String) = h.indexOf(n).takeIf { it >= 0 }?.let { r.getOrNull(it) }?.takeIf { it.isNotEmpty() }
        fun ms(v: String?) = v?.let { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() }
        data class R(val t: Long, val src: VoltageSource, val v: Double, val raw: String, val vehicle: VehicleSnapshot)
        val reads = linkedMapOf<Pair<VoltageSource, Long>, R>()
        for (l in lines.drop(1)) {
            val r = l.split(',')
            val vehicle = VehicleSnapshot(col(r, "rpm")?.toDouble(), col(r, "speed_kmh")?.toDouble(), col(r, "coolant_temp_c")?.toDouble())
            ms(col(r, "voltage_ecu_timestamp"))?.let { t -> col(r, "voltage_ecu_v")?.toDouble()?.let { reads.putIfAbsent(VoltageSource.ECU to t, R(t, VoltageSource.ECU, it, "", vehicle)) } }
            ms(col(r, "voltage_atrv_timestamp"))?.let { t -> col(r, "voltage_atrv_v")?.toDouble()?.let { reads.putIfAbsent(VoltageSource.ATRV to t, R(t, VoltageSource.ATRV, it, col(r, "voltage_atrv_raw") ?: "", vehicle)) } }
        }
        val e = ElectricalMonitoringEngine()
        val events = reads.values.sortedBy { it.t }.flatMap { e.onReading(it.src, it.raw, it.v, it.t, it.vehicle).events }
        println("REPLAY_ELEC desfase=${e.offset} eventos=${events.groupingBy { it.type }.eachCount()}")
        events.filter { it.severity >= ElectricalSeverity.ADVISORY || it.type == ElectricalEventType.SYSTEMATIC_OFFSET || it.type == ElectricalEventType.IDLE_VOLTAGE_DROP }
            .forEach { println("REPLAY_ELEC #${it.id} ${it.type} ${it.severity} ${it.message}") }
        assertTrue(events.none { it.type == ElectricalEventType.OVERVOLTAGE_CRITICAL } || e.offset == null)
        assertTrue(reads.isNotEmpty())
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
            assertTrue(spiking.name, ElectricalEventType.OVERVOLTAGE_CONFIRMED !in types)
            assertTrue(spiking.name, ElectricalEventType.OVERVOLTAGE_UNCORROBORATED !in types)
            assertTrue(spiking.name, ElectricalEventType.OVERVOLTAGE_CRITICAL !in types)
            assertTrue(spiking.name, ElectricalEventType.SENSOR_DISCREPANCY !in types) // un solo par en desacuerdo
            assertTrue(spiking.name, ElectricalEventType.HIGH_VOLTAGE_INTERMITTENT in types)
            assertEquals(7, all.count { it.type == ElectricalEventType.HIGH_VOLTAGE_ISOLATED })
            assertTrue(all.all { it.category != ElectricalCategory.COMMUNICATION_ERROR })
        }
    }
}
