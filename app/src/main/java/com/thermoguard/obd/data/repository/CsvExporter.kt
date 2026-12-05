package com.thermoguard.obd.data.repository

import com.thermoguard.obd.data.database.SampleEntity
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** CSV plano para el mecanico. Campo vacio = dato ausente (nunca 0). */
object CsvExporter {

    const val HEADER =
        "timestamp,coolant_temp_c,rpm,speed_kmh,engine_load_pct,voltage_v,thermal_trend_c_min,thermal_state,data_quality,atf_temp_c,idle_total_s,idle_streak_s,distance_km,voltage_flag"

    fun toCsv(samples: List<SampleEntity>, zone: ZoneId = ZoneId.systemDefault()): String =
        buildString {
            append(HEADER).append('\n')
            for (s in samples) {
                append(timestamp(s.timestamp, zone)).append(',')
                append(num(s.coolantC, 1)).append(',')
                append(num(s.rpm, 0)).append(',')
                append(num(s.speedKmh, 0)).append(',')
                append(num(s.engineLoadPct, 1)).append(',')
                append(num(s.voltageV, 2)).append(',')
                append(num(s.trendCPerMin, 2)).append(',')
                append(text(s.thermalState)).append(',')
                append(text(s.dataQuality)).append(',')
                append(num(s.atfC, 2)).append(',')
                append(num(s.idleTotalSec, 0)).append(',')
                append(num(s.idleStreakSec, 0)).append(',')
                append(num(s.distanceKm, 2)).append(',')
                append(s.voltageFlag?.let(::text).orEmpty()).append('\n')
            }
        }

    fun timestamp(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(ms).atZone(zone).toOffsetDateTime().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    private fun num(v: Double?, decimals: Int): String =
        if (v == null || v.isNaN()) "" else String.format(Locale.US, "%.${decimals}f", v)

    private fun text(v: String): String =
        if (v.any { it == ',' || it == '"' || it == '\n' }) "\"" + v.replace("\"", "\"\"") + "\"" else v
}
