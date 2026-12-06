package com.thermoguard.obd.overlay

import com.thermoguard.obd.alerts.Notifications
import androidx.compose.ui.graphics.toArgb
import com.thermoguard.obd.core.alerts.AlertLevel
import com.thermoguard.obd.core.fan.AcLook
import com.thermoguard.obd.core.fan.FanDemand
import com.thermoguard.obd.core.fan.FanLook
import com.thermoguard.obd.core.obd.Metric
import com.thermoguard.obd.core.telemetry.Availability
import com.thermoguard.obd.core.thermal.DrivingContext
import com.thermoguard.obd.core.thermal.ThermalState
import com.thermoguard.obd.data.repository.MonitorState
import com.thermoguard.obd.ui.theme.TgBlue
import com.thermoguard.obd.ui.theme.TgTeal
import com.thermoguard.obd.ui.theme.TgTextSecondary
import com.thermoguard.obd.ui.theme.TgYellow
import java.util.Locale
import kotlin.math.roundToInt

/** Datos opcionales del indicador flotante. La temperatura del refrigerante siempre se muestra. */
enum class OverlayItem(val label: String) {
    STATE("Estado térmico"),
    TREND("Tendencia"),
    SESSION_MAX("Máxima de la sesión"),
    DATA_AGE("Antigüedad del dato"),
    SPEED("Velocidad"),
    RPM("RPM"),
    TRIP_KM("Km del viaje"),
    ECU_LINK("Conexión ECU"),
    FAN_DUTY("Electroventilador (demanda PCM)"),
    AC_STATE("Compresor A/C");

    companion object {
        /** Los experimentales no van por defecto: los activa el usuario. */
        val DEFAULTS = setOf(STATE, TREND, SPEED, ECU_LINK)
        val TEMPERATURE = listOf(STATE, TREND, SESSION_MAX, DATA_AGE)
        val VEHICLE = listOf(SPEED, RPM, TRIP_KM, ECU_LINK)
        val EXPERIMENTAL = listOf(FAN_DUTY, AC_STATE)

        /** Nombres guardados a enum; los desconocidos (versiones viejas o futuras) se ignoran. */
        fun parse(names: Set<String>): Set<OverlayItem> = names.mapNotNull { n -> entries.find { it.name == n } }.toSet()
    }
}

enum class OverlaySize(val label: String, val scale: Float) {
    SMALL("Pequeño", 0.8f),
    MEDIUM("Mediano", 1f),
    LARGE("Grande", 1.3f),
}

data class OverlayCell(val label: String, val value: String)

enum class OverlayGlyph { FAN, SNOW }

/**
 * Fila experimental: icono, valor y etiqueta corta. [spin] 0..1 (limitado a 100 %): solo el ventilador gira, y
 * solo con demanda y dato fresco. [dashed]: aro punteado (desconocido).
 */
data class OverlayRow(val glyph: OverlayGlyph, val value: String, val label: String, val color: Int, val spin: Float = 0f, val dashed: Boolean = false)

/** Lo que dibuja el indicador (overlay real y vista previa). Se calcula fuera del hilo principal. */
data class OverlayModel(
    val temp: String,
    /** null = estado oculto por configuracion. */
    val label: String?,
    val color: Int,
    /** null = punto de conexion oculto. */
    val dotColor: Int?,
    val trend: Int?,
    val sim: Boolean,
    val critical: Boolean,
    val cells: List<OverlayCell>,
    val rows: List<OverlayRow> = emptyList(),
) {
    companion object {
        private val ES = Locale("es", "CO")

        fun from(s: MonitorState, items: Set<OverlayItem>): OverlayModel {
            val t = s.thermal
            val c = t.currentC
            val noData = c == null || t.isStale || t.state == ThermalState.SENSOR_UNAVAILABLE || t.state == ThermalState.CONNECTION_LOST
            val i = s.insight
            val toWarning = i.prediction?.secondsToWarning?.takeIf { it <= 180 }
            val label = when {
                noData && c != null -> "Desactualizado, últ. ${c.roundToInt()}°"
                noData -> Notifications.stateLabel(t.state)
                i.idle.anomaly -> "Alerta térmica en ralentí"
                toWarning != null -> "${i.prediction!!.warningC.roundToInt()} °C en ~${(toWarning / 10).roundToInt() * 10} s si sigue"
                (i.trend30 ?: 0.0) >= 2.0 -> "Temperatura en aumento"
                i.context != DrivingContext.UNKNOWN -> Notifications.stateLabel(t.state) + " · " + i.context.short
                else -> Notifications.stateLabel(t.state)
            }
            val cells = buildList {
                if (OverlayItem.TREND in items) {
                    val v = t.trendCPerMin?.takeUnless { noData }
                    add(OverlayCell("°C/MIN", v?.let { String.format(ES, "%+.1f", it) } ?: "--"))
                }
                if (OverlayItem.SESSION_MAX in items) add(OverlayCell("MÁX", t.maxC?.let { "${it.roundToInt()}°" } ?: "--"))
                if (OverlayItem.SPEED in items) add(OverlayCell("KM/H", metric(s, Metric.SPEED)))
                if (OverlayItem.RPM in items) add(OverlayCell("RPM", metric(s, Metric.RPM)))
                if (OverlayItem.TRIP_KM in items) add(OverlayCell("KM", if (s.running) tripKm(s.tripKm) else "--"))
                val age = t.ageMs
                if (OverlayItem.DATA_AGE in items && age != null && age > 2000) {
                    add(OverlayCell("DATO", if (age < 60_000) "${age / 1000} s" else ">1 min"))
                }
            }
            val rows = buildList {
                if (OverlayItem.FAN_DUTY in items) {
                    val v = FanDemand.view(s.experimental, s.now, s.ecuOnline && s.running)
                    val color = when (v.look) {
                        FanLook.ACTIVE -> TgTeal.toArgb()
                        FanLook.STALE -> TgYellow.toArgb()
                        else -> TgTextSecondary.toArgb()
                    }
                    val unknown = v.look == FanLook.UNKNOWN || v.look == FanLook.NO_READING
                    add(OverlayRow(OverlayGlyph.FAN, if (unknown) "?" else v.valueText, if (v.outOfRange) "VENT. FUERA RANGO" else "VENT. PCM", color, v.spin, unknown))
                }
                if (OverlayItem.AC_STATE in items) {
                    val ac = FanDemand.ac(s.experimental, s.now, s.ecuOnline && s.running)
                    add(OverlayRow(OverlayGlyph.SNOW, when (ac) { AcLook.ON -> "ON"; AcLook.OFF -> "OFF"; AcLook.UNKNOWN -> "?" }, "COMPRESOR A/C",
                        if (ac == AcLook.ON) TgBlue.toArgb() else TgTextSecondary.toArgb()))
                }
            }
            return OverlayModel(
                temp = if (noData) "--°" else "${c!!.roundToInt()}°",
                label = label.takeIf { OverlayItem.STATE in items },
                color = Notifications.severityColor(s),
                dotColor = when {
                    OverlayItem.ECU_LINK !in items -> null
                    s.ecuOnline -> Notifications.COLOR_TEAL
                    s.btConnected -> Notifications.COLOR_YELLOW
                    else -> Notifications.COLOR_RED
                },
                trend = if (noData || OverlayItem.TREND !in items) null else Notifications.trendDirection(s),
                sim = s.simulated,
                critical = s.alert.level == AlertLevel.CRITICAL,
                cells = cells,
                rows = rows,
            )
        }

        /** Decimas hasta 100 km para que la celda (48 dp) no se desborde. */
        fun tripKm(km: Double): String = String.format(ES, if (km < 100) "%.1f" else "%.0f", km)

        /** Nunca un 0 inventado: "--" sin dato reciente, "N/D" si el vehiculo no lo soporta. */
        private fun metric(s: MonitorState, m: Metric): String {
            if (s.telemetry[m]?.availability == Availability.UNSUPPORTED) return "N/D"
            if (!s.running) return "--"
            return s.telemetry.fresh(m, s.now)?.roundToInt()?.toString() ?: "--"
        }
    }
}
