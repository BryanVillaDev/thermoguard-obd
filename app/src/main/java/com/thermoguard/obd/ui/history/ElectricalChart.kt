package com.thermoguard.obd.ui.history

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thermoguard.obd.core.electrical.ElectricalCategory
import com.thermoguard.obd.core.electrical.ElectricalConfig
import com.thermoguard.obd.data.database.ElectricalEventEntity
import com.thermoguard.obd.data.database.SampleEntity
import com.thermoguard.obd.data.database.ThermalEventEntity
import com.thermoguard.obd.core.thermal.RecoveryType
import kotlin.math.ceil
import kotlin.math.floor

/** Capas de la grafica electrica, como las de ThermalChart. */
enum class ElectricalLayer(val label: String, val color: Color) {
    ECU("ECU 0142", Tg.Teal),
    ATRV("Adaptador ATRV", Tg.Cold),
    ANOMALIES("Anomalías", Tg.Orange),
    DISCREPANCY("Discrepancias", Tg.Yellow),
    COMM("Comunicación", Tg.Grey),
    THERMAL("Recuperaciones térmicas", Tg.Teal),
    TOGETHER("Ocurrieron juntos", Tg.Silver),
}

/**
 * Voltaje de ambas fuentes en la sesion, cada una con sus lecturas independientes (por momento de
 * adquisicion, no por fila del CSV) y los eventos electricos como marcadores. Un hueco corta la linea.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ElectricalChart(
    samples: List<SampleEntity>,
    events: List<ElectricalEventEntity>,
    thermal: List<ThermalEventEntity> = emptyList(),
    /** Eventos CORRELATION de la sesion: senales que coincidieron en 30 s, sin atribuir una relacion. */
    together: List<com.thermoguard.obd.data.database.EventEntity> = emptyList(),
) {
    val ecu = remember(samples) { readings(samples) { it.voltageEcuAt to it.voltageEcuV } }
    val atrv = remember(samples) { readings(samples) { it.voltageAtrvAt to it.voltageAtrvV } }
    if (ecu.isEmpty() && atrv.isEmpty() && events.isEmpty()) {
        Text("Sin lecturas de voltaje por fuente en esta sesión (las grabadas antes de esta versión no las tienen).",
            color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall)
        return
    }
    var layers by rememberSaveable { mutableStateOf(ElectricalLayer.entries.map { it.name }.toSet()) }
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = Tg.TextSecondary, fontSize = 10.sp, fontFeatureSettings = "tnum")
    val cfg = ElectricalConfig()
    Column {
        Canvas(Modifier.fillMaxWidth().height(200.dp)) {
            val left = 34.dp.toPx()
            val bottom = 16.dp.toPx()
            val w = size.width - left
            val h = size.height - bottom
            // Mismo eje de tiempo que la grafica de refrigerante (la sesion), para leerlas una sobre otra.
            val times = samples.map { it.timestamp }.ifEmpty { ecu.map { it.first } + atrv.map { it.first } + events.map { it.at } }
            val t0 = times.min()
            val t1 = maxOf(times.max(), t0 + 1)
            val values = ecu.map { it.second } + atrv.map { it.second } + events.mapNotNull { it.valueV }
            val lo = floor(minOf(values.minOrNull() ?: 12.0, cfg.lowRunningV) - 0.5)
            val hi = ceil(maxOf(values.maxOrNull() ?: 15.0, cfg.escalateFromV) + 0.5)
            fun x(t: Long) = left + (t - t0).toFloat() / (t1 - t0) * w
            fun y(v: Double) = (h * (1 - (v - lo) / (hi - lo))).toFloat()

            if (ElectricalLayer.THERMAL.name in layers) thermalBands(thermal, t0, t1, ::x, h)

            // Umbrales preventivos: bajo con motor encendido, aviso y escalada.
            val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 8f))
            listOf(cfg.lowRunningV to Tg.Orange, cfg.warnAboveV to Tg.Yellow, cfg.escalateFromV to Tg.Critical).forEach { (v, col) ->
                drawLine(col.copy(alpha = 0.7f), Offset(left, y(v)), Offset(size.width, y(v)), 1.dp.toPx(), pathEffect = dash)
                drawText(measurer, "%.1f".format(v), Offset(0f, y(v) - 7.sp.toPx()), labelStyle.copy(color = col))
            }

            for ((layer, pts) in listOf(ElectricalLayer.ECU to ecu, ElectricalLayer.ATRV to atrv)) {
                if (layer.name !in layers || pts.isEmpty()) continue
                val path = Path()
                pts.forEachIndexed { i, (t, v) ->
                    if (i == 0 || t - pts[i - 1].first > GAP_MS) path.moveTo(x(t), y(v)) else path.lineTo(x(t), y(v))
                    drawCircle(layer.color, 1.6.dp.toPx(), Offset(x(t), y(v)))
                }
                drawPath(path, layer.color.copy(alpha = 0.8f), style = Stroke(1.4.dp.toPx()))
            }

            // Marcadores: anomalias por gravedad, discrepancias como anillo, errores de comunicacion abajo.
            for (e in events) {
                if (e.at !in t0..t1) continue
                val xx = x(e.at)
                when (e.category) {
                    ElectricalCategory.SUSPECTED_ANOMALY.name -> if (ElectricalLayer.ANOMALIES.name in layers) {
                        val col = when (e.severity) { "CRITICAL" -> Tg.Critical; "WARNING" -> Tg.Orange; else -> Tg.Yellow }
                        drawLine(col.copy(alpha = 0.35f), Offset(xx, 0f), Offset(xx, h), 1.dp.toPx())
                        drawCircle(col, 4.dp.toPx(), Offset(xx, e.valueV?.let(::y) ?: 4.dp.toPx()))
                    }
                    ElectricalCategory.SENSOR_DISCREPANCY.name -> if (ElectricalLayer.DISCREPANCY.name in layers) {
                        drawCircle(Tg.Yellow, 5.dp.toPx(), Offset(xx, e.valueV?.let(::y) ?: 4.dp.toPx()), style = Stroke(1.5.dp.toPx()))
                    }
                    else -> if (ElectricalLayer.COMM.name in layers) {
                        drawLine(Tg.Grey, Offset(xx, h - 8.dp.toPx()), Offset(xx, h), 2.dp.toPx())
                    }
                }
            }

            // Coincidencias: rombo arriba y linea punteada fina en el inicio de la ventana de 30 s.
            if (ElectricalLayer.TOGETHER.name in layers) for (e in together) {
                if (e.timestamp !in t0..t1) continue
                val xx = x(e.timestamp)
                drawLine(Tg.Silver.copy(alpha = 0.5f), Offset(xx, 0f), Offset(xx, h), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 5f)))
                val r = 4.dp.toPx()
                drawPath(Path().apply { moveTo(xx, 0f); lineTo(xx + r, r); lineTo(xx, 2 * r); lineTo(xx - r, r); close() }, Tg.Silver)
            }

            drawLine(Tg.TextSecondary.copy(alpha = 0.4f), Offset(left, h), Offset(size.width, h), 1f)
            drawText(measurer, "%.0f V".format(lo), Offset(0f, h - 12.sp.toPx()), labelStyle)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ElectricalLayer.entries.forEach { l ->
                FilterChip(
                    selected = l.name in layers,
                    onClick = { layers = if (l.name in layers) layers - l.name else layers + l.name },
                    label = { Text(l.label, style = MaterialTheme.typography.labelSmall) },
                    leadingIcon = { com.thermoguard.obd.ui.dashboard.Dot(l.color, 6) },
                )
            }
        }
        Text("Líneas punteadas: ${"%.1f".format(cfg.lowRunningV)} V bajo con motor encendido, más de ${"%.1f".format(cfg.warnAboveV)} V aviso, " +
            "${"%.1f".format(cfg.escalateFromV)} V escalada. Umbrales preventivos, no de Mazda. Franjas: recuperaciones térmicas " +
            "(naranja: anomalía en ralentí), en el mismo eje de tiempo que la gráfica de refrigerante. Rombos: señales que ocurrieron " +
            "juntas en 30 s (no se atribuye una relación).",
            color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall)
    }
}

private const val GAP_MS = 15_000L

/** Franjas de las recuperaciones termicas (naranja: anomalia en ralenti). Compartido por ambas graficas de la sesion. */
internal fun DrawScope.thermalBands(thermal: List<ThermalEventEntity>, t0: Long, t1: Long, x: (Long) -> Float, h: Float) {
    for (e in thermal) {
        if (e.endedAt < t0 || e.startedAt > t1) continue
        val col = when (e.type) {
            "IDLE_ANOMALY" -> Tg.Orange
            RecoveryType.LOW_SPEED_THERMAL_RECOVERY.name -> Tg.Cold
            else -> Tg.Teal
        }
        val a = x(e.startedAt.coerceIn(t0, t1))
        val b = x(e.endedAt.coerceIn(t0, t1))
        drawRect(col.copy(alpha = 0.14f), Offset(a, 0f), Size((b - a).coerceAtLeast(2f), h))
    }
}

/** Marcas de los eventos electricos en el borde superior, por gravedad (gris: informativos). */
internal fun DrawScope.electricalTicks(events: List<ElectricalEventEntity>, t0: Long, t1: Long, x: (Long) -> Float) {
    for (e in events) {
        if (e.at !in t0..t1) continue
        val col = when (e.severity) { "CRITICAL" -> Tg.Critical; "WARNING" -> Tg.Orange; "ADVISORY" -> Tg.Yellow; else -> Tg.Grey }
        val xx = x(e.at)
        val path = Path().apply { moveTo(xx - 4.dp.toPx(), 0f); lineTo(xx + 4.dp.toPx(), 0f); lineTo(xx, 6.dp.toPx()); close() }
        drawPath(path, col)
    }
}

/** Lecturas independientes: una por momento de adquisicion, aunque se repita en varias filas. */
private fun readings(samples: List<SampleEntity>, pick: (SampleEntity) -> Pair<Long?, Double?>): List<Pair<Long, Double>> =
    samples.mapNotNull { s -> pick(s).let { (t, v) -> if (t != null && v != null) t to v else null } }.distinctBy { it.first }.sortedBy { it.first }
