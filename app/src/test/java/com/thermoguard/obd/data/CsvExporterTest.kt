package com.thermoguard.obd.data

import com.thermoguard.obd.data.database.SampleEntity
import com.thermoguard.obd.data.repository.CsvExporter
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneOffset
import java.util.Locale

class CsvExporterTest {

    private fun sample(coolant: Double?, rpm: Double?) = SampleEntity(
        sessionId = 1, timestamp = 0L, coolantC = coolant, rpm = rpm, speedKmh = null,
        engineLoadPct = 35.27, voltageV = 14.1, trendCPerMin = 0.5, thermalState = "NORMAL", dataQuality = "OK",
    )

    @Test fun headerIsExact() {
        val first = CsvExporter.toCsv(emptyList()).lines().first()
        assertEquals(
            "timestamp,coolant_temp_c,rpm,speed_kmh,engine_load_pct,voltage_v,thermal_trend_c_min,thermal_state,data_quality,atf_temp_c,idle_total_s,idle_streak_s,distance_km,voltage_flag," +
                "driving_context,engine_running,idle_duration_s,thermal_trend_30s,thermal_trend_60s,thermal_recovery_type," +
                "fan_cycle_inferred,fan_inference_evidence,fan_requested_duty_pct,predicted_temp_60s,thermal_anomaly",
            first,
        )
    }

    @Test fun nullIsEmptyAndDecimalIsPoint() {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("es-CO")) // usa coma decimal; el CSV no debe
        try {
            val row = CsvExporter.toCsv(listOf(sample(null, 812.0)), ZoneOffset.ofHours(-5)).lines()[1]
            assertEquals("1969-12-31T19:00:00-05:00,,812,,35.3,14.10,0.50,NORMAL,OK,,,,,,,,,,,,,,,,", row)
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test fun valuesUsePoint() {
        val row = CsvExporter.toCsv(listOf(sample(98.5, null)), ZoneOffset.UTC).lines()[1].split(',')
        assertEquals("98.5", row[1])
        assertEquals("", row[2])
        assertEquals(25, row.size)
    }
}
