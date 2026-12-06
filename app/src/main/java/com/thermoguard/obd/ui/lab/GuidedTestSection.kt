package com.thermoguard.obd.ui.lab

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thermoguard.obd.core.obd.ExperimentalGate
import com.thermoguard.obd.core.obd.lab.AcPhase
import com.thermoguard.obd.core.obd.lab.GuidedSample
import com.thermoguard.obd.core.obd.lab.GuidedTest
import com.thermoguard.obd.core.obd.lab.GuidedTests
import com.thermoguard.obd.core.obd.lab.LabState
import com.thermoguard.obd.data.repository.MazdaLabRepository
import com.thermoguard.obd.data.repository.MonitorRepository
import com.thermoguard.obd.data.repository.MonitorState
import com.thermoguard.obd.ui.history.Tg
import com.thermoguard.obd.ui.theme.LabelCaps
import java.util.Locale

private fun phaseColor(p: AcPhase) = when (p) {
    AcPhase.AC_OFF -> Tg.Grey
    AcPhase.AC_ON -> Tg.Cold
    AcPhase.DEFROST -> Tg.Teal
}

/**
 * Prueba guiada "Validación A/C y ventilador": el usuario marca las fases y maneja el climatizador; la app solo
 * lee (una consulta experimental por segundo como máximo, el refrigerante primero) y se suspende como el descubrimiento.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GuidedTestSection(lab: LabState, monitor: MonitorState, block: String?) {
    var park by remember { mutableStateOf(false) }
    var brake by remember { mutableStateOf(false) }
    val now = if (monitor.now > 0) monitor.now else System.currentTimeMillis()
    val g = lab.guided
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(GuidedTests.WARNING, color = Tg.Orange, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        Text("Usted maneja el climatizador con sus manos; la app nunca ejecuta actuadores. Registra AC_STATE, FAN_DUTY, refrigerante, GEN_V, " +
            "GEN_FC, VPWR (0142), ATRV, RPM, carga y TFT (solo los candidatos que ya respondieron). Se suspende al moverse, con advertencia " +
            "térmica o sin comunicación.", color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall)
        if (g == null) {
            CheckRow("Caja en P", park) { park = it }
            CheckRow("Freno de estacionamiento aplicado", brake) { brake = it }
            Button(
                onClick = {
                    val m = MonitorRepository.state.value
                    val t = System.currentTimeMillis()
                    val dash = buildSet {
                        if (m.experimental.fanStatus == ExperimentalGate.Status.ACTIVE) add("PCM_03B9")
                        if (m.experimental.acStatus == ExperimentalGate.Status.ACTIVE) add("PCM_099B")
                    }
                    MazdaLabRepository.update {
                        it.startGuided(MazdaLabRepository.blockReason(m, t), park, brake, MazdaLabRepository.baseSample(m, t), t, dash)
                    }
                },
                enabled = !lab.active && block == null && park && brake,
                colors = ButtonDefaults.buttonColors(containerColor = Tg.Teal, contentColor = Tg.Background),
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text("Iniciar prueba guiada", fontWeight = FontWeight.Bold) }
        } else {
            val cur = g.current
            val text = if (cur == null) "Marque la fase que va a empezar" else {
                val left = (GuidedTests.PHASE_SUGGESTED_MS - (now - cur.startedAt)) / 1000
                "Fase: ${cur.phase.label} · " + if (left > 0) "quedan $left s de los 60 sugeridos" else "60 s cumplidos: puede cerrar la fase"
            }
            Text(text, color = Tg.Text, style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AcPhase.entries.forEach { p ->
                    OutlinedButton(onClick = { MazdaLabRepository.update { it.guidedPhase(p, System.currentTimeMillis()) } }, enabled = cur?.phase != p) {
                        Text(p.label)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { MazdaLabRepository.update { it.guidedClosePhase(System.currentTimeMillis()) } }, enabled = cur != null) { Text("Cerrar fase") }
                Button(onClick = { MazdaLabRepository.update { it.stop("Prueba terminada por el usuario") } }) { Text("Terminar prueba") }
            }
        }
        (g ?: lab.guidedTests.lastOrNull())?.let { t ->
            t.endReason?.let { Text("Última prueba: $it", color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall) }
            GuidedChart(t, t.endedAt ?: now)
            SummaryTable(t, now)
        }
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onCheckedChange = null)
        Text(label, color = Tg.Text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 8.dp))
    }
}

/** Una pista: etiqueta, color y valor de cada muestra; [band] dibuja una banda (AC_STATE) en vez de linea. */
private class Track(val label: String, val color: Color, val band: Boolean = false, val pick: (GuidedSample) -> Double?)

private val TRACKS = listOf(
    Track("Demanda ventilador (%)", Tg.Teal) { s -> s.values["FAN_DUTY"].takeIf { s.key == "PCM_03B9" } },
    Track("Compresor A/C (AC_STATE)", Tg.Cold, band = true) { s -> s.values["AC_STATE"].takeIf { s.key == "PCM_099B" } },
    Track("Voltaje ECU 0142 (V)", Tg.Yellow) { s -> s.base.ecuV },
    Track("GEN_FC (%)", Tg.Silver) { s -> s.values["GEN_FC"].takeIf { s.key == "PCM_16E8" } },
)

/** Transiciones con las fases sombreadas, todas las pistas con el mismo eje de tiempo. */
@Composable
private fun GuidedChart(t: GuidedTest, end: Long) {
    val measurer = rememberTextMeasurer()
    val style = TextStyle(color = Tg.TextSecondary, fontSize = 10.sp, fontFeatureSettings = "tnum")
    val t0 = t.startedAt
    val t1 = maxOf(end, t0 + 1)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (track in TRACKS) {
            val pts = t.samples.mapNotNull { s -> track.pick(s)?.let { s.at to it } }
            Canvas(Modifier.fillMaxWidth().height(56.dp)) {
                val left = 34.dp.toPx()
                val w = size.width - left
                val h = size.height - 4.dp.toPx()
                fun x(at: Long) = left + (at - t0).toFloat() / (t1 - t0) * w
                for (p in t.phases) {
                    val a = x(p.startedAt)
                    drawRect(phaseColor(p.phase).copy(alpha = 0.14f), Offset(a, 0f), Size(x(p.endedAt ?: end) - a, h))
                }
                drawText(measurer, track.label, Offset(left + 4.dp.toPx(), 0f), style.copy(color = track.color))
                if (track.band) {
                    pts.forEachIndexed { i, (at, v) ->
                        val next = pts.getOrNull(i + 1)?.first ?: end
                        if (v == 1.0) drawRect(track.color.copy(alpha = 0.6f), Offset(x(at), h * 0.45f), Size(x(next) - x(at), h * 0.4f))
                    }
                } else if (pts.isNotEmpty()) {
                    val lo = pts.minOf { it.second }
                    val hi = maxOf(pts.maxOf { it.second }, lo + 1e-6)
                    fun y(v: Double) = (h - (v - lo) / (hi - lo) * (h - 14.dp.toPx())).toFloat()
                    val path = Path()
                    pts.forEachIndexed { i, (at, v) -> if (i == 0) path.moveTo(x(at), y(v)) else path.lineTo(x(at), y(v)) }
                    drawPath(path, track.color, style = Stroke(1.4.dp.toPx()))
                    drawText(measurer, "%.1f".format(Locale.US, hi), Offset(0f, 10.dp.toPx()), style)
                    drawText(measurer, "%.1f".format(Locale.US, lo), Offset(0f, h - 12.sp.toPx()), style)
                }
                drawLine(Tg.TextSecondary.copy(alpha = 0.3f), Offset(left, h), Offset(size.width, h), 1f)
            }
        }
        Text("Sombreado: gris A/C apagado, azul A/C encendido, verde desempañado.", color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall)
    }
}

/** Media, mínimo y máximo de cada señal por fase. */
@Composable
private fun SummaryTable(t: GuidedTest, now: Long) {
    val rows = GuidedTests.summary(t, now)
    if (rows.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("RESUMEN POR FASE (MEDIA · MÍN · MÁX)", style = LabelCaps, color = Tg.TextSecondary)
        for (ps in rows) {
            Text(ps.record.phase.label, color = phaseColor(ps.record.phase), style = MaterialTheme.typography.titleSmall)
            if (ps.stats.isEmpty()) Text("Sin muestras", color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall)
            ps.stats.forEach { (name, st) ->
                Text("%s: %.2f · %.2f · %.2f (n=%d)".format(Locale.US, name, st.mean, st.min, st.max, st.n),
                    color = Tg.Text, style = MaterialTheme.typography.bodySmall.merge(Tg.Tabular))
            }
        }
    }
}
