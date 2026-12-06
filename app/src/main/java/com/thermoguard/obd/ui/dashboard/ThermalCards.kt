package com.thermoguard.obd.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.thermoguard.obd.core.alerts.AlertMessages
import com.thermoguard.obd.core.obd.Metric
import com.thermoguard.obd.core.thermal.DrivingContext
import com.thermoguard.obd.core.thermal.VehicleThermalProfile
import com.thermoguard.obd.data.repository.MonitorState
import com.thermoguard.obd.ui.theme.TgBackground
import com.thermoguard.obd.ui.theme.TgOrange
import com.thermoguard.obd.ui.theme.TgText
import com.thermoguard.obd.ui.theme.TgTextSecondary
import com.thermoguard.obd.ui.theme.TgYellow
import java.util.Locale
import kotlin.math.roundToInt

private val ES = Locale("es", "CO")

private fun f1(v: Double) = String.format(ES, "%.1f", v)

private fun secs(s: Double): String {
    val n = s.roundToInt()
    return if (n < 60) "$n s" else "${n / 60} min ${n % 60} s"
}

@Composable
private fun Row2(label: String, value: String, color: Color = TgText) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = TgTextSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, color = color, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Note(text: String) = Text(text, color = TgTextSecondary, style = MaterialTheme.typography.bodySmall)

/** A. Contexto termico actual: temperatura, tendencia, contexto, carga, ralenti y proyeccion. */
@Composable
fun ThermalContextCard(state: MonitorState, cfg: com.thermoguard.obd.core.thermal.ThermalConfig) {
    val t = state.thermal
    val i = state.insight
    val stale = t.isStale
    SectionCard("Contexto térmico actual") {
        val headline = when {
            stale -> "Sin dato reciente"
            i.idle.anomaly -> "Ralentí con temperatura ascendente"
            i.recovering && i.context != DrivingContext.STATIONARY_IDLE -> "Recuperación térmica en movimiento"
            i.idle.idle && (i.trend30 ?: 0.0) > 0.5 -> "Ralentí con temperatura ascendente"
            else -> i.context.label
        }
        Text(headline, color = if (i.idle.anomaly && !stale) TgOrange else TgText, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Row2("Temperatura", if (stale || t.currentC == null) "--" else "${t.currentC.roundToInt()} °C")
        Row2("Tendencia (30 s)", if (stale) "--" else i.trend30?.let { String.format(ES, "%+.1f °C/min", it) } ?: "--")
        val load = state.telemetry.fresh(Metric.ENGINE_LOAD, state.now)
        Row2("Carga del motor", load?.let { "${it.roundToInt()} %" } ?: "--")
        if (i.idle.idle && !stale) {
            Row2("Tiempo en ralentí", secs(i.idle.idleSec))
            i.idle.riseC?.let { Row2("Cambio desde que se detuvo", String.format(ES, "%+.0f °C", it)) }
        }
        state.profile.byContext[i.context]?.takeIf { it.n >= 10 && !stale }?.let {
            Row2("Habitual en este contexto (P50)", "${it.p50.roundToInt()} °C")
        }
        if (i.idle.anomaly && !stale) {
            Text(
                AlertMessages.IDLE_ANOMALY, color = TgBackground, fontWeight = FontWeight.Bold,
                modifier = Modifier.fillMaxWidth().background(TgOrange, RoundedCornerShape(12.dp)).padding(12.dp),
            )
        }
        i.prediction?.takeIf { !stale }?.let { p ->
            Text("Estimación si continúa la tendencia actual", color = TgYellow, style = MaterialTheme.typography.titleSmall)
            Row2("En 30 s / 60 s", "${p.in30sC.roundToInt()} / ${p.in60sC.roundToInt()} °C", TgYellow)
            p.secondsToWarning?.let { Row2("Hasta ${cfg.warningFromC.roundToInt()} °C", "~${secs(it)}", TgYellow) }
            p.secondsToCritical?.let { Row2("Hasta ${cfg.criticalFromC.roundToInt()} °C", "~${secs(it)}", TgYellow) }
            Note("No reemplaza las alertas por temperatura real. Se cancela si cambia la velocidad, la carga o el contexto.")
        }
    }
}

/** B. Electroventilador: ciclos probables en ralenti y referencia aprendida. Nunca confirmado. */
@Composable
fun FanCard(state: MonitorState) {
    val i = state.insight
    val p = state.profile
    SectionCard("Electroventilador") {
        val last = i.lastFanCycle
        if (last == null) {
            Text("Electroventilador aún no verificable mediante telemetría", color = TgText, style = MaterialTheme.typography.titleSmall)
            Note("Hace falta el auto detenido 30 s con el motor caliente (más de 90 °C) y una bajada sostenida. Cero ciclos no indica avería.")
        } else {
            Row2("Ciclos probables en ralentí", i.fanCycles.toString())
            Row2("Último pico térmico válido", "${last.peakC.roundToInt()} °C")
            Row2("Temperatura tras la recuperación", "${last.minC.roundToInt()} °C")
            Row2("Duración de la recuperación", secs(last.durationSec))
            Row2("Nivel de evidencia", last.fan.evidence.label)
        }
        Row2("Ciclos usados para aprender", "${p.fanCycles} de ${VehicleThermalProfile.MIN_FAN_CYCLES} (${p.fanSessions} de ${VehicleThermalProfile.MIN_FAN_SESSIONS} sesiones)")
        if (p.fanReady) {
            p.fanPeak?.let { Row2("Pico habitual aprendido (P50)", "${it.p50.roundToInt()} °C") }
            p.fanTrough?.let { Row2("Baja habitual hasta (P50)", "${it.p50.roundToInt()} °C") }
            p.fanRecoverySec?.let { Row2("Recuperación habitual (P50)", secs(it.p50)) }
        } else {
            Text("Aprendiendo comportamiento térmico", color = TgYellow, style = MaterialTheme.typography.bodyMedium)
        }
        Note("Orden de la PCM (FAN DUTY): experimental y sin validar, en la tarjeta bajo el instrumento; no confirma que el ventilador gire.")
        Note("Funcionamiento físico: no confirmable con OBD-II genérico. Los ciclos se infieren por temperatura.")
    }
}

/** C. Recuperaciones termicas de la sesion, separadas por causa probable. */
@Composable
fun RecoveriesCard(state: MonitorState) {
    val c = state.insight.counts
    SectionCard("Recuperaciones térmicas") {
        Row2("En movimiento", c.passive.toString())
        Row2("En ralentí (probable ventilador)", c.fan.toString())
        Row2("Mixtas", c.mixed.toString())
        Row2("A baja velocidad (causa sin atribuir)", c.lowSpeed.toString())
        Row2("Indeterminadas", c.undetermined.toString())
        Row2("Mayor descenso", c.maxDropC?.let { "${f1(it)} °C" } ?: "--")
        Row2("Tiempo promedio de recuperación", c.avgDurationSec?.let(::secs) ?: "--")
        Note("Un descenso de temperatura no prueba que el ventilador encendió: en movimiento enfría el aire de la marcha.")
    }
}
