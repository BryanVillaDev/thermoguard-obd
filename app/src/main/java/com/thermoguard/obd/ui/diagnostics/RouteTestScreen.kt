package com.thermoguard.obd.ui.diagnostics

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thermoguard.obd.core.route.MarkType
import com.thermoguard.obd.core.route.RouteMarks
import com.thermoguard.obd.data.repository.MonitorRepository
import com.thermoguard.obd.data.repository.MonitorState
import com.thermoguard.obd.service.MonitoringService
import com.thermoguard.obd.ui.components.ScreenTitle
import com.thermoguard.obd.ui.history.SimBadge
import com.thermoguard.obd.ui.history.Tg
import com.thermoguard.obd.ui.theme.LabelCaps
import com.thermoguard.obd.ui.theme.glass
import com.thermoguard.obd.ui.theme.severityColor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Altura minima de todo lo que se toca en ruta: se usa con el carro en marcha. */
internal val ROUTE_TOUCH = 64.dp

/**
 * Prueba de ruta: cabecera fija con lo esencial, marcas de estado y de evento, accesos a las pruebas y las
 * ultimas marcas. Todo el estado vive en el servicio (MonitorState.route): esta pantalla solo lo muestra y
 * pide cambios, igual que la pagina 2 del hub flotante.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RouteTestScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val state by MonitorRepository.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val route = state.route
    val now = if (state.now > 0) state.now else System.currentTimeMillis()
    fun mark(t: MarkType, v: String? = null, note: String? = null) = MonitoringService.sendMark(context, t, v, note)
    var note by rememberSaveable { mutableStateOf("") }

    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        RouteHeader(state, now)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            ScreenTitle("Prueba de ruta", "Marcas con hora en el registro", trailing = if (state.simulated) ({ SimBadge() }) else null)
            if (!state.running) Text("Inicia el monitoreo para registrar marcas.", color = Tg.Yellow, style = MaterialTheme.typography.bodyLarge)

            if (state.arrivalOffer) Section("Llegada detectada") {
                Text("El carro lleva un rato detenido. La falla aparece justo aquí: puedes seguir grabando con el motor apagado y el contacto puesto.",
                    color = Tg.Text, style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BigButton("Seguir grabando 5 min", Modifier.weight(1f), Tg.Teal) { MonitoringService.send(context, MonitoringService.ACTION_KEEP_RECORDING) }
                    BigButton("No", Modifier.weight(0.5f)) { MonitoringService.send(context, MonitoringService.ACTION_DISMISS_ARRIVAL) }
                }
            }

            Section("Estado (queda activo hasta cambiarlo)") {
                StateRow("A/C", listOf(RouteMarks.ON to "Encendido", RouteMarks.OFF to "Apagado"), route.ac, state.running) { mark(MarkType.AC, it) }
                StateRow("Caja", RouteMarks.GEARS.map { it to it }, route.gear, state.running) { mark(MarkType.GEAR, it) }
                StateRow("Luces y desempañador", listOf(RouteMarks.ON to "Encendido", RouteMarks.OFF to "Apagado"), route.lights, state.running) { mark(MarkType.LIGHTS, it) }
            }

            Section("Eventos (un toque, quedan con hora)") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(MarkType.FAN_SPINNING, MarkType.FAN_STILL, MarkType.TEMP_LIGHT, MarkType.AC_NOT_COOLING,
                        MarkType.SMELL_STEAM, MarkType.TRAFFIC_STOP, MarkType.STEEP_CLIMB).forEach { t ->
                        BigButton(t.label, Modifier.fillMaxWidth(0.48f), enabled = state.running) { mark(t) }
                    }
                }
                OutlinedTextField(note, { note = it }, label = { Text("Nota") }, modifier = Modifier.fillMaxWidth(), singleLine = false)
                BigButton("Guardar nota", Modifier.fillMaxWidth(), enabled = state.running && note.isNotBlank()) { mark(MarkType.NOTE, note = note); note = "" }
            }

            RouteTools(state)

            Section("Últimas marcas") {
                val undo = route.undoable(now)
                if (undo != null) BigButton("Deshacer: ${undo.text} (${30 - ((now - undo.at) / 1000).toInt()} s)", Modifier.fillMaxWidth(), Tg.Orange) {
                    MonitoringService.send(context, MonitoringService.ACTION_UNDO_MARK)
                }
                if (route.marks.isEmpty()) Text("Ninguna todavía", color = Tg.TextSecondary, style = MaterialTheme.typography.bodyMedium)
                val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
                route.marks.takeLast(12).asReversed().forEach { m ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text(fmt.format(Date(m.at)), color = Tg.TextSecondary, style = MaterialTheme.typography.bodyMedium.merge(Tg.Tabular), modifier = Modifier.padding(end = 12.dp))
                        Text(m.text, color = Tg.Text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Text(if (m.source.name == "HUB") "hub" else "", color = Tg.TextSecondary, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
    GuidedAbortOverlay(state)
    }
}

/** Cabecera fija: ECT grande con color por estado, demanda, pendiente, tiempo de sesion y grabacion. */
@Composable
private fun RouteHeader(state: MonitorState, now: Long) {
    val t = state.thermal
    val color = severityColor(t.state, t.isStale)
    val fan = state.experimental.fanPct?.takeIf { state.experimental.fanAt?.let { now - it <= 10_000 } == true }
    val slope = state.insight.trend30
    val session = state.sessionStartedAt?.let { (now - it) / 1000 }
    Row(Modifier.fillMaxWidth().background(Tg.Surface).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(t.currentC?.takeIf { !t.isStale }?.let { "${it.roundToInt()}°" } ?: "--°", color = color, fontSize = 52.sp, fontWeight = FontWeight.Bold,
            style = Tg.Tabular)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text("Ventilador (demanda): " + (fan?.let { "${it.roundToInt()} %" } ?: "sin dato"), color = Tg.Text, style = MaterialTheme.typography.bodyLarge)
            Text("Pendiente: " + (slope?.let { String.format(Locale.US, "%+.1f °C/min", it) } ?: "--"), color = Tg.Text, style = MaterialTheme.typography.bodyLarge)
            Text(
                (session?.let { "%d:%02d".format(it / 60, it % 60) } ?: "--:--") + "  " +
                    when {
                        !state.running -> "sin grabar"
                        state.extendedRecording -> "grabando (extendida)"
                        else -> "grabando"
                    },
                color = if (state.running) Tg.Teal else Tg.TextSecondary, style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
internal fun Section(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title.uppercase(), style = LabelCaps, color = Tg.TextSecondary, modifier = Modifier.padding(start = 6.dp))
        Column(Modifier.fillMaxWidth().glass().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }
}

@Composable
private fun StateRow(label: String, options: List<Pair<String, String>>, current: String?, enabled: Boolean, onPick: (String) -> Unit) {
    Text(label + (current?.let { "" } ?: "  (sin marcar)"), color = Tg.TextSecondary, style = MaterialTheme.typography.bodyMedium)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, text) ->
            BigButton(text, Modifier.weight(1f), if (current == value) Tg.Teal else null, enabled = enabled) { if (current != value) onPick(value) }
        }
    }
}

/** Boton grande de alto contraste (64 dp). [accent] != null: relleno (seleccionado o accion principal). */
@Composable
internal fun BigButton(text: String, modifier: Modifier = Modifier, accent: Color? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    if (accent != null) Button(onClick, modifier.heightIn(min = ROUTE_TOUCH), enabled = enabled, shape = shape,
        colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Tg.Background)) {
        Text(text, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyLarge)
    } else OutlinedButton(onClick, modifier.heightIn(min = ROUTE_TOUCH), enabled = enabled, shape = shape) {
        Text(text, color = if (enabled) Tg.Text else Tg.TextSecondary, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyLarge)
    }
}
