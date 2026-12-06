package com.thermoguard.obd.data

import com.thermoguard.obd.core.electrical.ElectricalMonitoringEngine
import com.thermoguard.obd.core.electrical.VehicleSnapshot
import com.thermoguard.obd.core.electrical.VoltageSource
import com.thermoguard.obd.data.database.SampleEntity
import com.thermoguard.obd.data.repository.CsvExporter
import com.thermoguard.obd.data.repository.toEntity
import com.thermoguard.obd.data.repository.withElectrical
import com.thermoguard.obd.data.repository.withExperimental
import com.thermoguard.obd.data.repository.withRoute
import com.thermoguard.obd.core.route.MarkSource
import com.thermoguard.obd.core.route.MarkType
import com.thermoguard.obd.core.route.RouteMarks
import com.thermoguard.obd.core.route.RouteState
import com.thermoguard.obd.core.fan.ExperimentalSnapshot
import com.thermoguard.obd.core.obd.Elm327Parser
import com.thermoguard.obd.core.obd.Metric
import com.thermoguard.obd.core.obd.PidDecoder
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneOffset
import java.util.Locale

class CsvExporterTest {

    private fun sample(coolant: Double?, rpm: Double?, timestamp: Long = 0L) = SampleEntity(
        sessionId = 1, timestamp = timestamp, coolantC = coolant, rpm = rpm, speedKmh = null,
        engineLoadPct = 35.27, voltageV = 14.1, trendCPerMin = 0.5, thermalState = "NORMAL", dataQuality = "OK",
    )

    private fun columns(csv: String, row: Int): Map<String, String> {
        val lines = csv.lines()
        return lines[0].split(',').zip(lines[row].split(',')).toMap()
    }

    @Test fun headerIsExact() {
        val first = CsvExporter.toCsv(emptyList()).lines().first()
        assertEquals(
            "timestamp,coolant_temp_c,rpm,speed_kmh,engine_load_pct,voltage_v,thermal_trend_c_min,thermal_state,data_quality,atf_temp_c,idle_total_s,idle_streak_s,distance_km,voltage_flag," +
                "driving_context,engine_running,idle_duration_s,thermal_trend_30s,thermal_trend_60s,thermal_recovery_type," +
                "fan_cycle_inferred,fan_inference_evidence,fan_requested_duty_pct,predicted_temp_60s,thermal_anomaly," +
                "voltage_atrv_raw,voltage_atrv_v,voltage_atrv_timestamp,voltage_ecu_v,voltage_ecu_timestamp,voltage_delta_v," +
                "voltage_source,voltage_age_ms,voltage_sample_id,electrical_event_id," +
                "fan_duty_raw_hex,fan_duty_age_ms,ac_state,ac_state_raw_hex,gen_v_pcm,gen_fc_pct,correlation_event_id," +
                "gen_v_raw_hex,gen_v_age_ms,gen_fc_raw_hex,gen_fc_age_ms,ac_state_age_ms," +
                "ect_age_ms,iat_c,maf_gs,map_kpa,timing_advance_deg,stft1_pct,ltft1_pct,run_time_s,ambient_c,baro_kpa,oil_c," +
                "burst_event_id,mark_type,mark_value,mark_note,ac_manual,gear_manual,lights_manual," +
                "gps_speed_kmh,gps_altitude_m,gps_slope_pct,distance_obd_km,pitch_deg",
            first,
        )
    }

    @Test fun nullIsEmptyAndDecimalIsPoint() {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("es-CO")) // usa coma decimal; el CSV no debe
        try {
            val row = CsvExporter.toCsv(listOf(sample(null, 812.0)), ZoneOffset.ofHours(-5)).lines()[1]
            assertEquals("1969-12-31T19:00:00-05:00,,812,,35.3,14.10,0.50,NORMAL,OK,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,", row)
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test fun valuesUsePoint() {
        val row = CsvExporter.toCsv(listOf(sample(98.5, null)), ZoneOffset.UTC).lines()[1].split(',')
        assertEquals("98.5", row[1])
        assertEquals("", row[2])
        assertEquals(70, row.size)
    }

    @Test fun electricalColumnsKeepEachSourceApart() {
        val e = ElectricalMonitoringEngine()
        e.onReading(VoltageSource.ECU, "41 42 36 4C", 13.9, 1_000, VehicleSnapshot(rpm = 800.0))
        val atrv = e.onReading(VoltageSource.ATRV, "13.4V", 13.4, 1_300, VehicleSnapshot(rpm = 800.0))
        val csv = CsvExporter.toCsv(listOf(sample(90.0, 800.0, 2_000).withElectrical(e.row(2_000))), ZoneOffset.UTC)
        val c = columns(csv, 1)
        assertEquals("13.90", c["voltage_v"]) // ECU fresca: voltage_v es la ECU, y lo dice voltage_source
        assertEquals("ECU_0142", c["voltage_source"])
        assertEquals("1000", c["voltage_age_ms"])
        assertEquals("1", c["voltage_sample_id"])
        assertEquals("13.4V", c["voltage_atrv_raw"])
        assertEquals("13.40", c["voltage_atrv_v"])
        assertEquals("1970-01-01T00:00:01.3Z", c["voltage_atrv_timestamp"])
        assertEquals("13.900", c["voltage_ecu_v"])
        assertEquals("1970-01-01T00:00:01Z", c["voltage_ecu_timestamp"])
        assertEquals("0.500", c["voltage_delta_v"])
        assertEquals("OK", c["voltage_flag"])
        assertEquals("", c["electrical_event_id"])
        assertEquals(2L, atrv.reading.sampleId)

        // Sin lectura reciente: todo vacio, nada inventado.
        val stale = columns(CsvExporter.toCsv(listOf(sample(90.0, 800.0, 60_000).withElectrical(e.row(60_000))), ZoneOffset.UTC), 1)
        listOf("voltage_v", "voltage_atrv_raw", "voltage_atrv_v", "voltage_ecu_v", "voltage_delta_v", "voltage_source", "voltage_age_ms", "voltage_sample_id")
            .forEach { assertEquals(it, "", stale[it]) }
        assertEquals("NO_DATA", stale["voltage_flag"])
    }

    /** El mismo electrical_event_id en el evento guardado, en la alerta y en las filas del CSV. */
    @Test fun electricalEventIsTraceable() {
        val e = ElectricalMonitoringEngine()
        e.onReading(VoltageSource.ECU, "41 42 36 4C", 13.9, 0, VehicleSnapshot(rpm = 800.0))
        val u = e.onReading(VoltageSource.ATRV, "16.3V", 16.3, 300, VehicleSnapshot(rpm = 800.0, speedKmh = 0.0, coolantC = 92.0))
        val event = u.events.single()
        val stored = event.toEntity(sessionId = 7)
        assertEquals(event, e.alert)
        assertEquals(event.id, stored.eventNo)
        assertEquals(u.reading.sampleId, stored.sampleId)
        assertEquals("16.3V", stored.raw)
        assertEquals(92.0, stored.coolantC!!, 0.0)

        // Filas cada 2 s mientras la alerta sigue vigente: todas citan el evento y la misma muestra ATRV.
        val rows = listOf(2_000L, 4_000L).map { sample(92.0, 800.0, it).withElectrical(e.row(it)) }
        val csv = CsvExporter.toCsv(rows, ZoneOffset.UTC)
        for (i in 1..2) {
            val c = columns(csv, i)
            assertEquals(event.id.toString(), c["electrical_event_id"])
            assertEquals("16.30", c["voltage_atrv_v"])
            assertEquals(CsvExporter.timestamp(event.at, ZoneOffset.UTC), c["voltage_atrv_timestamp"])
            assertEquals("HIGH_ISOLATED", c["voltage_flag"])
        }
        // La lectura siguiente vuelve a lo normal: la alerta se cierra y las filas dejan de citarla.
        e.onReading(VoltageSource.ATRV, "13.9V", 13.9, 5_300, VehicleSnapshot(rpm = 800.0))
        assertEquals(null, e.alert)
        assertEquals(null, e.row(6_000).eventId)
    }

    /** v8: la demanda va con su valor original (sin tope) y la trama; vacio sin dato, nunca 0. */
    @Test fun experimentalColumnsKeepOriginalValues() {
        val row = sample(92.0, 800.0, 2_000).copy(
            fanDutyPct = 123.4567, fanDutyRawHex = "6203B9C0E5", fanDutyAgeMs = 1_200, acState = 1, acStateRawHex = "62099B01",
            genVPcm = 12.625, genFcPct = 64.9, correlationEventId = 3,
        )
        val c = columns(CsvExporter.toCsv(listOf(row), ZoneOffset.UTC), 1)
        assertEquals("123.46", c["fan_requested_duty_pct"])
        assertEquals("6203B9C0E5", c["fan_duty_raw_hex"])
        assertEquals("1200", c["fan_duty_age_ms"])
        assertEquals("1", c["ac_state"])
        assertEquals("62099B01", c["ac_state_raw_hex"])
        assertEquals("12.625", c["gen_v_pcm"])
        assertEquals("64.9", c["gen_fc_pct"])
        assertEquals("3", c["correlation_event_id"])
        val empty = columns(CsvExporter.toCsv(listOf(sample(92.0, 800.0)), ZoneOffset.UTC), 1)
        listOf("fan_requested_duty_pct", "fan_duty_raw_hex", "fan_duty_age_ms", "ac_state", "ac_state_raw_hex", "gen_v_pcm", "gen_fc_pct", "correlation_event_id")
            .forEach { assertEquals(it, "", empty[it]) }
    }

    /**
     * v9: lo que el sondeo deja en el snapshot llega a la fila (GEN_V, GEN_FC, AC_STATE con trama y antiguedad).
     * Tramas reales de este carro, como las entrega el sondeo con ATH0.
     */
    @Test fun polledExperimentalReadingsReachTheCsv() {
        fun dec(m: Metric, raw: String) = PidDecoder.decodeResponse(m, Elm327Parser.parse(raw, m.command))!!
        val snap = ExperimentalSnapshot(
            fanPct = dec(Metric.FAN_DUTY, "6203B937E0\r\r"), fanAt = 9_000, fanRaw = "6203B937E0",
            genV = dec(Metric.GEN_V, "6216E90065\r\r"), genVAt = 8_000, genVRaw = "6216E90065",
            genFcPct = dec(Metric.GEN_FC, "6216E85311\r\r"), genFcAt = 7_500, genFcRaw = "6216E85311",
            acValue = dec(Metric.AC_STATE, "62099B0400\r\r"), acAt = 9_500, acRaw = "62099B0400",
        )
        val c = columns(CsvExporter.toCsv(listOf(sample(92.0, 800.0, 10_000).withExperimental(snap, 10_000, null)), ZoneOffset.UTC), 1)
        assertEquals("43.65", c["fan_requested_duty_pct"])
        assertEquals("12.625", c["gen_v_pcm"])
        assertEquals("6216E90065", c["gen_v_raw_hex"])
        assertEquals("2000", c["gen_v_age_ms"])
        assertEquals("64.9", c["gen_fc_pct"])
        assertEquals("6216E85311", c["gen_fc_raw_hex"])
        assertEquals("2500", c["gen_fc_age_ms"])
        // 04 no es 00 ni 01: desconocido (vacio), con la trama completa y su antiguedad.
        assertEquals("", c["ac_state"])
        assertEquals("62099B0400", c["ac_state_raw_hex"])
        assertEquals("500", c["ac_state_age_ms"])
        val on = snap.copy(acValue = 1.0, acRaw = "62099B0100")
        assertEquals("1", columns(CsvExporter.toCsv(listOf(sample(92.0, 800.0, 10_000).withExperimental(on, 10_000, null)), ZoneOffset.UTC), 1)["ac_state"])

        // Pasados 10 s sin lectura nueva, las celdas quedan vacias: nada viejo como medicion nueva.
        val old = columns(CsvExporter.toCsv(listOf(sample(92.0, 800.0, 25_000).withExperimental(snap, 25_000, null)), ZoneOffset.UTC), 1)
        listOf("fan_requested_duty_pct", "fan_duty_raw_hex", "gen_v_pcm", "gen_v_raw_hex", "gen_v_age_ms", "gen_fc_pct", "gen_fc_raw_hex",
            "ac_state", "ac_state_raw_hex", "ac_state_age_ms").forEach { assertEquals(it, "", old[it]) }
    }

    /** Una marca del hub y otra de la pantalla: mismo registro, cada una en su fila con su hora; el estado manual en todas. */
    @Test fun hubAndScreenMarksReachTheCsv() {
        var route = RouteState()
        val (r1, hub) = RouteMarks.mark(route, 1, 3_000, MarkType.AC, "ON", null, MarkSource.HUB); route = r1
        val (r2, screen) = RouteMarks.mark(route, 2, 5_000, MarkType.NOTE, null, "vapor, olor dulce", MarkSource.SCREEN); route = r2
        val rows = listOf(
            sample(90.0, 800.0, 2_000).withRoute(RouteState()),
            sample(90.0, 800.0, 3_000).withRoute(r1, hub),
            sample(90.0, 800.0, 4_000).withRoute(r1),
            sample(90.0, 800.0, 5_000).withRoute(route, screen),
        )
        val csv = CsvExporter.toCsv(rows, ZoneOffset.UTC)
        val header = csv.lines()[0].split(',')
        fun split(line: String): List<String> {
            val out = mutableListOf<String>(); val cur = StringBuilder(); var quoted = false; var k = 0
            while (k < line.length) {
                val ch = line[k]
                when {
                    quoted && ch == '"' && line.getOrNull(k + 1) == '"' -> { cur.append('"'); k++ }
                    ch == '"' -> quoted = !quoted
                    ch == ',' && !quoted -> { out += cur.toString(); cur.clear() }
                    else -> cur.append(ch)
                }
                k++
            }
            return out + cur.toString()
        }
        fun cell(row: Int, col: String) = split(csv.lines()[row])[header.indexOf(col)]
        assertEquals("", cell(1, "mark_type"))
        assertEquals("", cell(1, "ac_manual"))
        assertEquals("AC", cell(2, "mark_type"))
        assertEquals("ON", cell(2, "mark_value"))
        assertEquals("ON", cell(3, "ac_manual"))
        assertEquals("", cell(3, "mark_type"))
        assertEquals("NOTE", cell(4, "mark_type"))
        assertEquals("vapor, olor dulce", cell(4, "mark_note"))
        assertEquals("ON", cell(4, "ac_manual"))
        assertEquals(70, header.size)
    }
}
