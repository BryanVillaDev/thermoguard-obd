package com.thermoguard.obd.data.repository

import com.thermoguard.obd.data.database.SampleEntity
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** CSV plano para el mecanico. Campo vacio = dato ausente (nunca 0). */
object CsvExporter {

    const val HEADER =
        "timestamp,coolant_temp_c,rpm,speed_kmh,engine_load_pct,voltage_v,thermal_trend_c_min,thermal_state,data_quality,atf_temp_c,idle_total_s,idle_streak_s,distance_km,voltage_flag," +
            "driving_context,engine_running,idle_duration_s,thermal_trend_30s,thermal_trend_60s,thermal_recovery_type," +
            "fan_cycle_inferred,fan_inference_evidence,fan_requested_duty_pct,predicted_temp_60s,thermal_anomaly," +
            // v7: cada fuente de voltaje por separado. voltage_flag ya existia (columna 14) y se reutiliza: ver README.
            "voltage_atrv_raw,voltage_atrv_v,voltage_atrv_timestamp,voltage_ecu_v,voltage_ecu_timestamp,voltage_delta_v," +
            "voltage_source,voltage_age_ms,voltage_sample_id,electrical_event_id," +
            // v8: lecturas experimentales de la PCM (sin validar) y coincidencias en el tiempo. Al final, sin reordenar.
            "fan_duty_raw_hex,fan_duty_age_ms,ac_state,ac_state_raw_hex,gen_v_pcm,gen_fc_pct,correlation_event_id," +
            // v9: trama original y antiguedad del alternador y del compresor.
            "gen_v_raw_hex,gen_v_age_ms,gen_fc_raw_hex,gen_fc_age_ms,ac_state_age_ms," +
            // v10: antiguedad del ECT, PIDs estandar, rafaga, marcas, estado manual, GPS e inclinacion.
            "ect_age_ms,iat_c,maf_gs,map_kpa,timing_advance_deg,stft1_pct,ltft1_pct,run_time_s,ambient_c,baro_kpa,oil_c,burst_event_id,mark_type,mark_value,mark_note,ac_manual,gear_manual,lights_manual,gps_speed_kmh,gps_altitude_m,gps_slope_pct,distance_obd_km,pitch_deg"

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
                append(s.voltageFlag?.let(::text).orEmpty()).append(',')
                append(s.drivingContext?.let(::text).orEmpty()).append(',')
                append(flag(s.engineRunning)).append(',')
                // Duracion de la detencion actual (0 en movimiento); vacio si no se sabe si el motor estaba encendido.
                append(if (s.engineRunning == null) "" else num(s.idleStreakSec, 0)).append(',')
                append(num(s.trend30, 2)).append(',')
                append(num(s.trend60, 2)).append(',')
                append(s.recoveryType?.let(::text).orEmpty()).append(',')
                append(flag(s.fanCycleInferred)).append(',')
                append(s.fanEvidence?.takeIf { s.fanCycleInferred != null }?.let(::text).orEmpty()).append(',')
                // Valor original de la PCM (puede pasar de 100 %): nunca se recorta.
                append(num(s.fanDutyPct, 2)).append(',')
                append(num(s.predicted60, 1)).append(',')
                append(flag(s.thermalAnomaly)).append(',')
                append(s.voltageAtrvRaw?.let(::text).orEmpty()).append(',')
                append(num(s.voltageAtrvV, 2)).append(',')
                append(s.voltageAtrvAt?.let { timestamp(it, zone) }.orEmpty()).append(',')
                append(num(s.voltageEcuV, 3)).append(',')
                append(s.voltageEcuAt?.let { timestamp(it, zone) }.orEmpty()).append(',')
                append(num(s.voltageDeltaV, 3)).append(',')
                append(s.voltageSource?.let(::text).orEmpty()).append(',')
                append(s.voltageAgeMs?.toString().orEmpty()).append(',')
                append(s.voltageSampleId?.toString().orEmpty()).append(',')
                append(s.electricalEventId?.toString().orEmpty()).append(',')
                append(s.fanDutyRawHex?.let(::text).orEmpty()).append(',')
                append(s.fanDutyAgeMs?.toString().orEmpty()).append(',')
                append(s.acState?.toString().orEmpty()).append(',')
                append(s.acStateRawHex?.let(::text).orEmpty()).append(',')
                append(num(s.genVPcm, 3)).append(',')
                append(num(s.genFcPct, 1)).append(',')
                append(s.correlationEventId?.toString().orEmpty()).append(',')
                append(s.genVRawHex?.let(::text).orEmpty()).append(',')
                append(s.genVAgeMs?.toString().orEmpty()).append(',')
                append(s.genFcRawHex?.let(::text).orEmpty()).append(',')
                append(s.genFcAgeMs?.toString().orEmpty()).append(',')
                append(s.acStateAgeMs?.toString().orEmpty()).append(',')
                append(s.ectAgeMs?.toString().orEmpty()).append(',')
                append(num(s.iatC, 0)).append(',')
                append(num(s.mafGs, 2)).append(',')
                append(num(s.mapKpa, 0)).append(',')
                append(num(s.timingDeg, 1)).append(',')
                append(num(s.stftPct, 2)).append(',')
                append(num(s.ltftPct, 2)).append(',')
                append(num(s.runTimeS, 0)).append(',')
                append(num(s.ambientC, 0)).append(',')
                append(num(s.baroKpa, 0)).append(',')
                append(num(s.oilC, 0)).append(',')
                append(s.burstEventId?.toString().orEmpty()).append(',')
                append(s.markType?.let(::text).orEmpty()).append(',')
                append(s.markValue?.let(::text).orEmpty()).append(',')
                append(s.markNote?.let(::text).orEmpty()).append(',')
                append(s.acManual?.let(::text).orEmpty()).append(',')
                append(s.gearManual?.let(::text).orEmpty()).append(',')
                append(s.lightsManual?.let(::text).orEmpty()).append(',')
                append(num(s.gpsSpeedKmh, 1)).append(',')
                append(num(s.gpsAltitudeM, 1)).append(',')
                append(num(s.gpsSlopePct, 1)).append(',')
                append(num(s.distanceObdKm, 2)).append(',')
                append(num(s.pitchDeg, 1)).append('\n')
            }
        }

    fun timestamp(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(ms).atZone(zone).toOffsetDateTime().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    private fun num(v: Double?, decimals: Int): String =
        if (v == null || v.isNaN()) "" else String.format(Locale.US, "%.${decimals}f", v)

    private fun flag(v: Boolean?): String = when (v) { null -> ""; true -> "1"; false -> "0" }

    private fun text(v: String): String =
        if (v.any { it == ',' || it == '"' || it == '\n' }) "\"" + v.replace("\"", "\"\"") + "\"" else v
}
