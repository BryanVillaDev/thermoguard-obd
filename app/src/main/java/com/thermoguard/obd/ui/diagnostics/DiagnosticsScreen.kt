package com.thermoguard.obd.ui.diagnostics

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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

    Column(
        Modifier.fillMaxSize().background(Tg.Background).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Diagnóstico", style = MaterialTheme.typography.headlineSmall, color = Tg.Text, modifier = Modifier.weight(1f))
            if (state.simulated) SimBadge()
        }

        Card {
            Text("Códigos de falla (DTC)", style = MaterialTheme.typography.titleMedium, color = Tg.Text)
            Spacer(Modifier.size(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = { MonitoringService.send(context, MonitoringService.ACTION_READ_DTC) },
                    enabled = state.ecuOnline && !state.dtcInProgress,
                    colors = ButtonDefaults.buttonColors(containerColor = Tg.Teal, contentColor = Tg.Background),
                ) { Text("Leer códigos (modo 03 y 07)") }
                if (state.dtcInProgress) {
                    Spacer(Modifier.width(12.dp))
                    CircularProgressIndicator(Modifier.size(24.dp), color = Tg.Teal, strokeWidth = 2.dp)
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

        Card {
            Text("Sensores disponibles", style = MaterialTheme.typography.titleMedium, color = Tg.Text)
            Spacer(Modifier.size(8.dp))
            val supported = state.supportedPids
            Metric.entries.filter { it != Metric.ADAPTER_VOLTAGE }.forEach { m ->
                val (label, color) = when {
                    supported == null -> "Sin detectar" to Tg.TextSecondary
                    m.pid in supported -> "Soportado" to Tg.Teal
                    else -> "No soportado" to Tg.Orange
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Text(m.label, color = Tg.Text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Text(label, color = color, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Spacer(Modifier.size(8.dp))
            Note("El OBD-II genérico no informa las RPM del electroventilador, la presión ni el nivel de aceite, ni el nivel de refrigerante.")
        }
    }
}

@Composable
private fun CodeList(title: String, codes: List<String>, color: Color) {
    Spacer(Modifier.size(8.dp))
    Text(title, style = MaterialTheme.typography.labelLarge, color = Tg.TextSecondary)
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
private fun Card(content: @Composable () -> Unit) {
    Surface(color = Tg.Surface, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) { content() }
    }
}
