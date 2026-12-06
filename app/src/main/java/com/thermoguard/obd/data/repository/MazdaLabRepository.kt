package com.thermoguard.obd.data.repository

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.thermoguard.obd.core.obd.ManufacturerPids
import com.thermoguard.obd.core.obd.Metric
import com.thermoguard.obd.core.obd.lab.BaseSample
import com.thermoguard.obd.core.obd.lab.LabExport
import com.thermoguard.obd.core.obd.lab.LabSafety
import com.thermoguard.obd.core.obd.lab.LabState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Estado del Mazda PID Lab. La UI pide, el servicio ejecuta entre lecturas del refrigerante.
 * shortcut: solo en memoria mientras viva el proceso (la evidencia durable es la exportacion); pasar a Room si
 * hace falta conservar sesiones del laboratorio entre reinicios.
 */
object MazdaLabRepository {
    private val _state = MutableStateFlow(LabState())
    val state: StateFlow<LabState> = _state.asStateFlow()

    fun update(transform: (LabState) -> LabState) = _state.update(transform)

    /** Datos del sondeo normal ahora mismo; null lo que no sea fresco. */
    fun baseSample(s: MonitorState, now: Long): BaseSample = BaseSample(
        coolantC = s.thermal.currentC.takeIf { !s.thermal.isStale },
        rpm = s.telemetry.fresh(Metric.RPM, now),
        speedKmh = s.telemetry.fresh(Metric.SPEED, now),
        loadPct = s.telemetry.fresh(Metric.ENGINE_LOAD, now),
        ecuV = s.telemetry.fresh(Metric.ECU_VOLTAGE, now, 15_000),
        atrvV = s.telemetry.fresh(Metric.ADAPTER_VOLTAGE, now, 15_000),
        at = buildMap {
            s.thermal.lastValidAt?.takeIf { !s.thermal.isStale }?.let { put("coolant_temp_c", it) }
            // Solo de las lecturas que entran en la muestra (frescas), con su hora de adquisicion.
            for ((name, m, maxAge) in listOf(Triple("rpm", Metric.RPM, 5_000L), Triple("speed_kmh", Metric.SPEED, 5_000L),
                Triple("engine_load_pct", Metric.ENGINE_LOAD, 5_000L), Triple("voltage_ecu_v", Metric.ECU_VOLTAGE, 15_000L),
                Triple("voltage_atrv_v", Metric.ADAPTER_VOLTAGE, 15_000L))) {
                if (s.telemetry.fresh(m, now, maxAge) != null) s.telemetry[m]?.let { put(name, it.timestamp) }
            }
        },
    )

    fun blockReason(s: MonitorState, now: Long): String? =
        LabSafety.blockReason(s.telemetry.fresh(Metric.SPEED, now), s.ecuOnline, s.thermal.state)

    /** Escribe el JSON (o el CSV) en cacheDir/exports, el mismo FileProvider del CSV de sesiones, y devuelve su uri. */
    suspend fun export(context: Context, simulated: Boolean, json: Boolean): Uri = withContext(Dispatchers.IO) {
        val s = state.value
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val base = "thermoguard_mazda_lab_${if (simulated) "SIM" else "real"}_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
        val file = if (json) File(dir, "$base.json").apply { writeText(LabExport.json(s, ManufacturerPids.VEHICLE)) }
        else File(dir, "$base.csv").apply { writeText(LabExport.csv(s)) }
        FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
    }
}
