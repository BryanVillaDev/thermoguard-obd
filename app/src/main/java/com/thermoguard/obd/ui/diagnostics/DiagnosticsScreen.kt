package com.thermoguard.obd.ui.diagnostics

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import com.thermoguard.obd.ui.components.RowDivider
import com.thermoguard.obd.ui.components.ScreenTitle
import com.thermoguard.obd.ui.theme.LabelCaps
import com.thermoguard.obd.ui.theme.LineIcon
import com.thermoguard.obd.ui.theme.TgIcon
import com.thermoguard.obd.ui.theme.glass
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.material3.OutlinedButton
import com.thermoguard.obd.ui.lab.MazdaPidLabScreen
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thermoguard.obd.core.obd.Metric
import com.thermoguard.obd.data.repository.MonitorRepository
import com.thermoguard.obd.service.MonitoringService
import com.thermoguard.obd.ui.history.SimBadge
import com.thermoguard.obd.ui.history.Tg
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DiagnosticsScreen() {
    val state by MonitorRepository.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val dtc = state.dtc
    var lab by rememberSaveable { mutableStateOf(false) }
    if (lab) {
        MazdaPidLabScreen(onBack = { lab = false })
        return
    }
    var routeTest by rememberSaveable { mutableStateOf(false) }
    if (routeTest) {
        RouteTestScreen(onBack = { routeTest = false })
        return
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        ScreenTitle("Diagnóstico", "Solo lectura OBD-II", trailing = if (state.simulated) ({ SimBadge() }) else null)

        Card("Prueba de ruta") {
            Note("Marcas de A/C, caja, luces y eventos con hora, prueba guiada del ventilador con A/C y captura acústica. También en la página 2 del indicador flotante.")
            OutlinedButton(onClick = { routeTest = true }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).height(52.dp)) {
                Text("Abrir prueba de ruta")
            }
        }

        Card("Códigos de falla (DTC)") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = { MonitoringService.send(context, MonitoringService.ACTION_READ_DTC) },
                    enabled = state.ecuOnline && !state.dtcInProgress,
                    modifier = Modifier.height(52.dp),
                ) {
                    LineIcon(TgIcon.DIAG, color = if (state.ecuOnline && !state.dtcInProgress) Tg.Background else Tg.TextSecondary, size = 18.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Leer códigos (modo 03 y 07)")
                }
                if (state.dtcInProgress) {
                    Spacer(Modifier.width(12.dp))
                    CircularProgressIndicator(Modifier.size(24.dp), color = Tg.Silver, strokeWidth = 2.dp)
                }
            }
            if (!state.ecuOnline) {
                Note("Disponible cuando la ECU esté respondiendo. Conecte el adaptador y encienda el motor o el contacto.")
            }

            if (dtc != null) {
                Spacer(Modifier.size(8.dp))
                Text(
                    "Última lectura: " + SimpleDateFormat("d MMM yyyy, HH:mm:ss", Locale("es", "CO")).format(Date(dtc.readAt)),
                    style = MaterialTheme.typography.bodySmall.merge(Tg.Tabular), color = Tg.TextSecondary,
                )
                if (dtc.error != null) {
                    Text("Error al leer: ${dtc.error}", style = MaterialTheme.typography.bodyMedium, color = Tg.Critical)
                } else if (dtc.stored.isEmpty() && dtc.pending.isEmpty()) {
                    Text("Sin códigos almacenados ni pendientes", style = MaterialTheme.typography.bodyLarge, color = Tg.Teal)
                } else {
                    CodeList("Almacenados (modo 03)", dtc.stored, Tg.Critical)
                    CodeList("Pendientes (modo 07)", dtc.pending, Tg.Orange)
                }
            }
            Spacer(Modifier.size(8.dp))
            Note("La ausencia de códigos no descarta una falla mecánica o eléctrica (por ejemplo del electroventilador o su módulo).")
            Note("Se recomienda leer con el vehículo detenido.")
            Note("Esta app es solo de lectura: no borra códigos ni actúa sobre el vehículo.")
        }

        Card("Sensores disponibles") {
            val supported = state.supportedPids
            Metric.entries.filter { it != Metric.ADAPTER_VOLTAGE && it != Metric.GEN_V && it != Metric.GEN_FC }.forEachIndexed { i, m ->
                val (label, color) = when {
                    supported == null -> "Sin detectar" to Tg.TextSecondary
                    m == Metric.ATF_TEMP -> state.atfHeader?.let { h -> "Responde (${if (h == "7E1") "TCM" else "PCM"} $h)" to Tg.Teal }
                        ?: ("No responde" to Tg.Orange)
                    m.experimentalDid != null -> when (if (m == Metric.FAN_DUTY) state.experimental.fanStatus else state.experimental.acStatus) {
                        com.thermoguard.obd.core.obd.ExperimentalGate.Status.ACTIVE -> "Responde (PCM 7E0, experimental)" to Tg.Teal
                        com.thermoguard.obd.core.obd.ExperimentalGate.Status.NO_READING -> "Sin lectura de la PCM" to Tg.Orange
                        com.thermoguard.obd.core.obd.ExperimentalGate.Status.NOT_PROBED -> "Sin probar" to Tg.TextSecondary
                    }
                    m.pid in supported -> "Soportado" to Tg.Teal
                    else -> "No soportado" to Tg.Orange
                }
                if (i > 0) RowDivider()
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(m.label, color = Tg.Text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Box(Modifier.size(7.dp).background(color, CircleShape))
                    Spacer(Modifier.width(8.dp))
                    Text(label, color = color, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Spacer(Modifier.size(8.dp))
            Note("La temperatura del ATF no es OBD-II estándar: se lee con el identificador 1E1C de Mazda (modo 22, solo lectura). Su fórmula no está confirmada para este modelo: compárala con un escáner antes de confiar en el número.")
            Note("El OBD-II genérico no informa las RPM del electroventilador, la presión ni el nivel de aceite, ni el nivel de refrigerante.")
        }

        Card("Parámetros de fabricante (experimental)") {
            Note(com.thermoguard.obd.core.obd.ManufacturerPids.VEHICLE + ". Experimental y solo lectura: nada sin identificador verificado, y ninguno decide alertas.")
            OutlinedButton(onClick = { lab = true }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).height(52.dp)) {
                Text("Abrir Mazda PID Lab (experimental)")
            }
            com.thermoguard.obd.core.obd.ManufacturerPids.MAZDA_BL.forEachIndexed { i, p ->
                if (i > 0) RowDivider()
                val color = if (p.command != null) Tg.Yellow else Tg.TextSecondary
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(p.name, color = Tg.Text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Text(p.status.label, color = color, style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(p.note, color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall)
                    p.sources.forEach { Text(it, color = Tg.TextSecondary, style = MaterialTheme.typography.labelSmall) }
                }
            }
        }
    }
}

@Composable
private fun CodeList(title: String, codes: List<String>, color: Color) {
    Spacer(Modifier.size(8.dp))
    Text(title.uppercase(), style = LabelCaps, color = Tg.TextSecondary)
    if (codes.isEmpty()) {
        Text("Ninguno", style = MaterialTheme.typography.bodyMedium, color = Tg.TextSecondary)
    }
    codes.forEach { code ->
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
            Text(
                code, color = color, fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleMedium.merge(Tg.Tabular), modifier = Modifier.width(80.dp),
            )
            val desc = DtcDescriptions.describe(code)
            Text(desc ?: "Sin descripción local", color = if (desc != null) Tg.Text else Tg.TextSecondary, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = Tg.TextSecondary, modifier = Modifier.padding(top = 4.dp))
}

@Composable
private fun Card(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title.uppercase(), style = LabelCaps, color = Tg.TextSecondary, modifier = Modifier.padding(start = 6.dp))
        Column(Modifier.fillMaxWidth().glass().padding(18.dp)) { content() }
    }
}
