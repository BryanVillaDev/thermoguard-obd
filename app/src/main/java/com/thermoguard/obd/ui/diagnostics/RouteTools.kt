package com.thermoguard.obd.ui.diagnostics

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.thermoguard.obd.core.guided.FanTestPhase
import com.thermoguard.obd.data.preferences.AppPreferences
import com.thermoguard.obd.data.repository.MonitorState
import com.thermoguard.obd.service.MonitoringService
import com.thermoguard.obd.ui.history.Tg
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

/** Prueba guiada, captura acustica, inclinacion, GPS y la ultima rafaga, dentro de Prueba de ruta. */
@Composable
fun RouteTools(state: MonitorState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { AppPreferences(context) }
    fun send(action: String) = MonitoringService.send(context, action)
    fun has(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    var pendingAfterMic by remember { mutableStateOf<String?>(null) }
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        // Con o sin permiso se sigue: sin microfono la parte acustica del veredicto queda INCONCLUSA.
        pendingAfterMic?.let(::send); pendingAfterMic = null
    }
    val gpsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        send(MonitoringService.ACTION_SYNC_OVERLAY)
    }
    fun withMic(action: String) {
        if (has(Manifest.permission.RECORD_AUDIO)) send(action) else { pendingAfterMic = action; micLauncher.launch(Manifest.permission.RECORD_AUDIO) }
    }

    val g = state.guided
    val now = if (state.now > 0) state.now else System.currentTimeMillis()
    Section("Prueba guiada del ventilador con A/C") {
        Text("Detenido, motor encendido y refrigerante entre 85 y 92 °C. 60 s sin A/C, 90 s con A/C y 60 s sin A/C. " +
            "Se aborta sola con 100 °C o 6 s sin dato del refrigerante.", color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall)
        when {
            g.phase.active -> {
                Text(g.phase.label, color = Tg.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                g.remainingMs?.let { ms -> Text("%d:%02d".format(ms / 60_000, ms / 1000 % 60), color = Tg.Teal, fontSize = 48.sp, fontWeight = FontWeight.Bold, style = Tg.Tabular) }
                if (g.phase == FanTestPhase.WAITING_AC_ON) BigButton("Encendí el A/C", Modifier.fillMaxWidth(), Tg.Teal) { send(MonitoringService.ACTION_GUIDED_AC_ON) }
                if (g.phase == FanTestPhase.RECOVERY_AC_OFF) Text("Apague el A/C ahora y márquelo arriba.", color = Tg.Yellow, style = MaterialTheme.typography.bodyLarge)
                BigButton("Cancelar prueba", Modifier.fillMaxWidth()) { send(MonitoringService.ACTION_GUIDED_CANCEL) }
            }
            else -> {
                BigButton("Iniciar prueba guiada", Modifier.fillMaxWidth(), Tg.Teal, enabled = state.running) { withMic(MonitoringService.ACTION_GUIDED_START) }
                g.failures.forEach { Text("No se puede iniciar: ${it.label}", color = Tg.Orange, style = MaterialTheme.typography.bodyMedium) }
                g.abort?.let { Text("Última prueba abortada: ${it.reason.label}", color = Tg.Critical, style = MaterialTheme.typography.bodyMedium) }
            }
        }
        g.verdict?.let { v ->
            Text(v.text, color = Tg.Text, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyLarge)
            Text("Regla: ${v.rule}", color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall)
            v.used.forEach { (k, value) ->
                Text("$k: " + (value?.let { String.format(Locale.US, "%.2f", it) } ?: "sin dato"), color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall.merge(Tg.Tabular))
            }
        }
    }

    Section("Firma acústica del ventilador (10 s)") {
        Text("Teléfono a 30 cm de la parrilla, por fuera. Nunca dentro del vano del motor. Se guarda solo el espectro, no el audio. " +
            "Primero una captura con demanda 0 y luego otra con el ventilador pedido.", color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall)
        BigButton(if (state.acoustic.capturing) "Capturando…" else "Capturar 10 s", Modifier.fillMaxWidth(), enabled = state.running && !state.acoustic.capturing) {
            withMic(MonitoringService.ACTION_ACOUSTIC_CAPTURE)
        }
        state.acoustic.message?.let { Text(it, color = Tg.Text, style = MaterialTheme.typography.bodyMedium) }
        var blades by rememberSaveable { mutableStateOf("") }
        LaunchedEffect(Unit) { prefs.fanBlades().takeIf { it > 0 }?.let { blades = it.toString() } }
        OutlinedTextField(blades, { t ->
            blades = t.filter(Char::isDigit).take(2)
            scope.launch { prefs.setFanBlades(blades.toIntOrNull() ?: 0) }
        }, label = { Text("Aspas del ventilador (vacío: solo Hz)") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
    }

    Section("Inclinación y GPS del teléfono") {
        val s = state.sensors
        Text("Inclinación: " + when {
            s.pitchDeg == null -> "sin lectura"
            !s.pitchCalibrated -> "sin calibrar"
            !s.pitchSigned -> String.format(Locale.US, "%.1f° (sin signo hasta acelerar en recta)", s.pitchDeg)
            else -> String.format(Locale.US, "%+.1f°", s.pitchDeg)
        }, color = Tg.Text, style = MaterialTheme.typography.bodyLarge)
        BigButton("Calibrar inclinación a cero (carro en plano)", Modifier.fillMaxWidth(), enabled = state.running) { send(MonitoringService.ACTION_CALIBRATE_PITCH) }
        if (!has(Manifest.permission.ACCESS_FINE_LOCATION)) {
            Text("Sin permiso de ubicación la distancia del CSV queda vacía (la de OBD sigue en distance_obd_km).", color = Tg.Yellow, style = MaterialTheme.typography.bodySmall)
            BigButton("Permitir GPS", Modifier.fillMaxWidth()) {
                gpsLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
        } else {
            Text("GPS: " + (s.gpsSpeedKmh?.let { "${it.roundToInt()} km/h" } ?: "sin fix") +
                (s.slopePct?.let { String.format(Locale.US, ", pendiente %+.1f %%", it) } ?: "") +
                (s.gpsDistanceKm?.let { String.format(Locale.US, ", %.2f km", it) } ?: ""), color = Tg.Text, style = MaterialTheme.typography.bodyMedium)
        }
    }

    state.burst?.let { b ->
        Section("Ráfaga #${b.eventId} (${b.type})" + if (b.active) " en curso" else "") {
            Text("Tasa real: " + (b.rateHz?.let { String.format(Locale.US, "%.1f muestras/s", it) } ?: "midiendo") +
                ", ATAT2: ${b.adaptiveTiming ?: "?"}", color = Tg.Text, style = MaterialTheme.typography.bodyMedium)
            b.stats?.let { st ->
                fun f(v: Double?, p: String) = v?.let { String.format(Locale.US, p, it) } ?: "sin dato"
                Text("Excitación ${f(st.genFcDeltaPct, "%+.1f %%")}, carga ${f(st.loadDeltaPct, "%+.1f %%")}, caída ECU ${f(st.ecuVoltDropV, "%.3f V")}, " +
                    "RPM ${f(st.rpmDelta, "%+.0f")}", color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall)
            }
            b.file?.let { Text("Archivo: $it (se comparte con el CSV de la sesión)", color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

/** Pantalla roja del aborto de la prueba guiada, por encima de todo hasta que el usuario la cierra. */
@Composable
fun GuidedAbortOverlay(state: MonitorState) {
    val abort = state.guided.abort ?: return
    var dismissedAt by rememberSaveable { mutableStateOf<Long?>(null) }
    if (dismissedAt == abort.atMs || state.guided.phase != FanTestPhase.ABORTED) return
    Box(Modifier.fillMaxSize().background(Tg.Critical).padding(24.dp), contentAlignment = Alignment.Center) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("PRUEBA ABORTADA", color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold)
            Text(abort.reason.label + (abort.ectC?.let { " (${it.roundToInt()} °C)" } ?: ""), color = Color.White, fontSize = 22.sp)
            Text(abort.instruction, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            Row { BigButton("Entendido", Modifier.fillMaxWidth(), Color.White) { dismissedAt = abort.atMs } }
        }
    }
}
