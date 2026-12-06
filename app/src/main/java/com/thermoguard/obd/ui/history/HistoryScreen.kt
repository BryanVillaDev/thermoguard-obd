package com.thermoguard.obd.ui.history

import android.content.ClipData
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import com.thermoguard.obd.ui.components.RowDivider
import com.thermoguard.obd.ui.components.ScreenTitle
import com.thermoguard.obd.ui.components.Segmented
import com.thermoguard.obd.ui.components.SimTag
import com.thermoguard.obd.ui.theme.LabelCaps
import com.thermoguard.obd.ui.theme.LineIcon
import com.thermoguard.obd.ui.theme.NumberMedium
import com.thermoguard.obd.ui.theme.TgHairline
import com.thermoguard.obd.ui.theme.TgIcon
import com.thermoguard.obd.ui.theme.glass
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thermoguard.obd.data.database.EventEntity
import com.thermoguard.obd.data.database.SampleEntity
import com.thermoguard.obd.data.database.SessionEntity
import com.thermoguard.obd.data.repository.HistoryRepository
import com.thermoguard.obd.data.repository.IdleEpisode
import com.thermoguard.obd.data.repository.TripComparison
import com.thermoguard.obd.data.repository.findIdleHeatEpisodes
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val esCO = Locale("es", "CO")
private val dateFmt = DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm", esCO)
private val timeFmt = DateTimeFormatter.ofPattern("HH:mm:ss", esCO)
private fun fmt(ms: Long, f: DateTimeFormatter) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(f)

/** Mismo criterio que findIdleHeatEpisodes: un hueco mayor corta la linea. */
private const val LINE_GAP_MS = 15_000L

@Composable
fun HistoryScreen() {
    val context = LocalContext.current
    val repo = remember { HistoryRepository.from(context.applicationContext) }
    var selectedId by rememberSaveable { mutableStateOf<Long?>(null) }

    Box(Modifier.fillMaxSize()) {
        val id = selectedId
        if (id == null) {
            SessionList(repo) { selectedId = it }
        } else {
            BackHandler { selectedId = null }
            SessionDetail(repo, id) { selectedId = null }
        }
    }
}

// ---------- Lista ----------

@Composable
private fun SessionList(repo: HistoryRepository, onOpen: (Long) -> Unit) {
    val sessions by remember { repo.sessions() }.collectAsState(initial = null)
    var showSim by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(12.dp))
        ScreenTitle("Historial", "Sesiones registradas")
        Spacer(Modifier.height(12.dp))
        Segmented(listOf("Reales", "Simuladas"), if (showSim) 1 else 0, { showSim = it == 1 })
        Spacer(Modifier.height(16.dp))

        val all = sessions
        if (all == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Tg.Silver) }
            return@Column
        }
        val shown = all.filter { it.simulated == showSim } // el DAO ya ordena por startedAt DESC
        if (shown.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    if (showSim) "No hay sesiones simuladas." else "Aún no hay sesiones reales.\nInicie el monitoreo para registrar una.",
                    color = Tg.TextSecondary, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
                )
            }
            return@Column
        }
        val withKm = shown.mapNotNull { it.distanceKm }
        if (withKm.isNotEmpty()) {
            Text(
                "Total recorrido: ${km(withKm.sum())} en ${withKm.size} ${if (withKm.size == 1) "viaje" else "viajes"}",
                color = Tg.Text, style = MaterialTheme.typography.titleMedium.merge(Tg.Tabular),
            )
            Spacer(Modifier.height(12.dp))
        }
        var comparison by remember { mutableStateOf<List<TripComparison>>(emptyList()) }
        LaunchedEffect(shown.map { it.id }) { comparison = repo.comparison(shown.take(8)).take(5) }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (comparison.size >= 1) item { TripComparisonCard(comparison) }
            items(shown, key = { it.id }) { s -> SessionCard(s) { onOpen(s.id) } }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

/** Distintivo naranja de sesion o lectura simulada. */
@Composable
internal fun SimBadge() = SimTag()

@Composable
private fun SessionCard(s: SessionEntity, onClick: (() -> Unit)?) {
    Box(Modifier.fillMaxWidth().glass().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(fmt(s.startedAt, dateFmt), color = Tg.Text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (s.simulated) SimBadge()
                if (onClick != null) {
                    Spacer(Modifier.width(6.dp))
                    LineIcon(TgIcon.CHEVRON, color = Tg.TextSecondary, size = 20.dp)
                }
            }
            Text(
                (if (s.endedAt == null) "En curso" else "Duración " + duration(s.endedAt - s.startedAt)) +
                    (s.distanceKm?.let { " · " + km(it) } ?: ""),
                color = if (s.endedAt == null) Tg.Teal else Tg.TextSecondary,
                style = MaterialTheme.typography.bodyMedium.merge(Tg.Tabular),
            )
            Spacer(Modifier.height(12.dp))
            RowDivider()
            Spacer(Modifier.height(12.dp))
            Row {
                Stat("Máx", temp(s.maxCoolantC), tempColor(s.maxCoolantC), Modifier.weight(1f))
                Stat("Prom", temp(s.avgCoolantC), Tg.Text, Modifier.weight(1f))
                Stat(">105 °C", duration((s.secondsAbove105 * 1000).toLong()), if (s.secondsAbove105 > 0) Tg.Critical else Tg.Text, Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Row {
                Stat("Avisos", s.warningCount.toString(), if (s.warningCount > 0) Tg.Orange else Tg.Text, Modifier.weight(1f))
                Stat("Críticos", s.criticalCount.toString(), if (s.criticalCount > 0) Tg.Critical else Tg.Text, Modifier.weight(1f))
                Stat("Desconex.", s.disconnectCount.toString(), Tg.Text, Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Stat("Detenido con motor encendido", duration((s.secondsIdleEngineOn * 1000).toLong()), Tg.Text, Modifier)
        }
    }
}

@Composable
private fun Stat(label: String, value: String, color: Color, modifier: Modifier) {
    Column(modifier) {
        Text(label.uppercase(), color = Tg.TextSecondary, style = LabelCaps.copy(fontSize = 10.sp))
        Text(value, color = color, style = NumberMedium.copy(fontSize = 19.sp))
    }
}

private fun km(v: Double) = String.format(esCO, if (v < 10) "%.1f km" else "%.0f km", v)

private fun temp(c: Double?) = if (c == null) "--" else String.format(esCO, "%.1f °C", c)

private fun tempColor(c: Double?) = when {
    c == null -> Tg.TextSecondary
    c >= 110 -> Tg.Critical
    c >= 105 -> Tg.Orange
    c >= 101 -> Tg.Yellow
    else -> Tg.Text
}

private fun duration(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return when {
        h > 0 -> "%d h %02d min".format(h, m)
        m > 0 -> "%d min %02d s".format(m, s)
        else -> "$s s"
    }
}

// ---------- Detalle ----------

private class Detail(
    val samples: List<SampleEntity>,
    val events: List<EventEntity>,
    val episodes: List<IdleEpisode>,
    val thermal: List<com.thermoguard.obd.data.database.ThermalEventEntity> = emptyList(),
    val contexts: List<com.thermoguard.obd.data.database.ContextSummary> = emptyList(),
    val electrical: List<com.thermoguard.obd.data.database.ElectricalEventEntity> = emptyList(),
)

@Composable
private fun SessionDetail(repo: HistoryRepository, id: Long, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session by remember(id) { repo.session(id) }.collectAsState(initial = null)
    var detail by remember(id) { mutableStateOf<Detail?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(id) {
        val samples = repo.samples(id)
        detail = Detail(samples, repo.events(id), findIdleHeatEpisodes(samples), repo.thermalEvents(id), repo.contextSummary(id), repo.electricalEvents(id))
    }

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) scope.launch {
            busy = true
            runCatching { repo.writeCsvTo(context, id, uri) }
                .onSuccess { Toast.makeText(context, "CSV guardado", Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(context, "No se pudo guardar el CSV: ${it.message}", Toast.LENGTH_LONG).show() }
            busy = false
        }
    }

    val s = session
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onBack).heightIn(min = 48.dp).padding(end = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(TgIcon.BACK, color = Tg.Text, size = 24.dp)
                Spacer(Modifier.width(4.dp))
                Text("Volver al historial", color = Tg.Text, style = MaterialTheme.typography.titleMedium)
            }
        }
        if (s == null) {
            item { Text("Cargando sesión...", color = Tg.TextSecondary) }
            return@LazyColumn
        }
        item { SessionCard(s, null) }
        item {
            val d = detail
            Box(Modifier.fillMaxWidth().glass()) {
                Column(Modifier.padding(16.dp)) {
                    Text("REFRIGERANTE EN LA SESIÓN", color = Tg.TextSecondary, style = LabelCaps)
                    Spacer(Modifier.height(8.dp))
                    when {
                        d == null -> Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = Tg.Silver)
                        }
                        d.samples.none { it.coolantC != null } -> Text("Sin lecturas de refrigerante en esta sesión.", color = Tg.TextSecondary)
                        else -> {
                            SessionChart(d, Modifier.fillMaxWidth().height(240.dp))
                            Spacer(Modifier.height(8.dp))
                            Legend()
                        }
                    }
                }
            }
        }
        detail?.let { d ->
            item {
                Box(Modifier.fillMaxWidth().glass()) {
                    Column(Modifier.padding(16.dp)) {
                        Text("VOLTAJE EN LA SESIÓN (ECU Y ADAPTADOR)", color = Tg.TextSecondary, style = LabelCaps)
                        Spacer(Modifier.height(8.dp))
                        ElectricalChart(d.samples, d.electrical, d.thermal, d.events.filter { it.type == "CORRELATION" })
                    }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = !busy,
                    onClick = {
                        scope.launch {
                            busy = true
                            runCatching { repo.exportToCacheFile(context, id) }
                                .onSuccess { uri ->
                                    // Archivos de la prueba de ruta de la sesion (rafagas, acustica, prueba guiada) junto al CSV.
                                    val extra = com.thermoguard.obd.service.MonitoringService.sessionDir(context, id).listFiles().orEmpty()
                                        .sortedBy { it.name }.map { androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".fileprovider", it) }
                                    val uris = arrayListOf(uri).apply { addAll(extra) }
                                    val send = (if (extra.isEmpty()) Intent(Intent.ACTION_SEND).setType("text/csv").putExtra(Intent.EXTRA_STREAM, uri)
                                        else Intent(Intent.ACTION_SEND_MULTIPLE).setType("text/*").putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris))
                                        .putExtra(Intent.EXTRA_SUBJECT, HistoryRepository.csvFileName(s))
                                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    send.clipData = ClipData.newRawUri("", uri).apply { extra.forEach { addItem(ClipData.Item(it)) } }
                                    context.startActivity(Intent.createChooser(send, "Compartir CSV"))
                                }
                                .onFailure { Toast.makeText(context, "No se pudo exportar: ${it.message}", Toast.LENGTH_LONG).show() }
                            busy = false
                        }
                    },
                    modifier = Modifier.weight(1f).height(52.dp),
                ) { Text("Compartir CSV") }
                OutlinedButton(
                    enabled = !busy,
                    onClick = { saveLauncher.launch(HistoryRepository.csvFileName(s)) },
                    modifier = Modifier.weight(1f).height(52.dp),
                    border = BorderStroke(1.dp, TgHairline),
                ) { Text("Guardar CSV", color = Tg.Text) }
            }
        }
        val d = detail
        if (d != null) {
            if (d.episodes.isNotEmpty()) {
                item { SectionTitle("Incrementos térmicos durante detenciones") }
                items(d.episodes) { e ->
                    Row(Modifier.fillMaxWidth()) {
                        Text(fmt(e.startTs, timeFmt), color = Tg.TextSecondary, style = Tg.Tabular, modifier = Modifier.width(80.dp))
                        Text(
                            String.format(esCO, "%s, de %.1f a %.1f °C (máx %.1f °C)", duration(e.endTs - e.startTs), e.startC, e.endC, e.maxC),
                            color = Tg.Yellow, style = MaterialTheme.typography.bodyMedium.merge(Tg.Tabular),
                        )
                    }
                }
            }
            if (d.contexts.isNotEmpty()) {
                item { SectionTitle("Comportamiento por contexto") }
                items(d.contexts.sortedByDescending { it.samples }) { c ->
                    val label = com.thermoguard.obd.core.thermal.DrivingContext.entries.find { it.name == c.context }?.label ?: c.context
                    Row(Modifier.fillMaxWidth()) {
                        Text(label, color = Tg.Text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        Text(
                            String.format(esCO, "%s · prom %s · máx %s", duration(c.samples * 2_000L), temp(c.avgC), temp(c.maxC)),
                            color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall.merge(Tg.Tabular),
                        )
                    }
                }
            }
            if (d.thermal.isNotEmpty()) {
                item { SectionTitle("Recuperaciones y anomalías térmicas") }
                items(d.thermal, key = { "t" + it.id }) { e ->
                    Row(Modifier.fillMaxWidth()) {
                        Text(fmt(e.startedAt, timeFmt), color = Tg.TextSecondary, style = Tg.Tabular, modifier = Modifier.width(80.dp))
                        Column(Modifier.weight(1f)) {
                            Text(thermalEventLabel(e), color = thermalEventColor(e.type), style = MaterialTheme.typography.bodyMedium)
                            Text(thermalEventDetail(e), color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall.merge(Tg.Tabular))
                        }
                    }
                }
            }
            if (d.electrical.isNotEmpty()) {
                item { SectionTitle("Eventos eléctricos") }
                items(d.electrical, key = { "e" + it.id }) { e ->
                    Row(Modifier.fillMaxWidth()) {
                        Text(fmt(e.at, timeFmt), color = Tg.TextSecondary, style = Tg.Tabular, modifier = Modifier.width(80.dp))
                        Column(Modifier.weight(1f)) {
                            val type = com.thermoguard.obd.core.electrical.ElectricalEventType.entries.find { it.name == e.type }
                            Text("#${e.eventNo} · ${type?.label ?: e.type}", color = electricalColor(e.severity), style = MaterialTheme.typography.bodyMedium)
                            Text(e.message, color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall)
                            Text(
                                buildString {
                                    append(type?.category?.label ?: e.category)
                                    e.raw?.let { append(" · respuesta \"").append(it).append('"') }
                                    e.rpm?.let { append(String.format(esCO, " · %.0f rpm", it)) }
                                    e.speedKmh?.let { append(String.format(esCO, " · %.0f km/h", it)) }
                                    e.coolantC?.let { append(" · ").append(temp(it)) }
                                    append(" · ventilador: sin dato")
                                },
                                color = Tg.TextSecondary, style = MaterialTheme.typography.labelSmall.merge(Tg.Tabular),
                            )
                        }
                    }
                }
            }
            item { SectionTitle("Eventos") }
            if (d.events.isEmpty()) item { Text("Sin eventos registrados.", color = Tg.TextSecondary) }
            items(d.events, key = { it.id }) { e ->
                Row(Modifier.fillMaxWidth()) {
                    Text(fmt(e.timestamp, timeFmt), color = Tg.TextSecondary, style = Tg.Tabular, modifier = Modifier.width(80.dp))
                    Column(Modifier.weight(1f)) {
                        Text(e.message, color = eventColor(e.type) ?: Tg.Text, style = MaterialTheme.typography.bodyMedium)
                        if (e.coolantC != null) Text(temp(e.coolantC), color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall.merge(Tg.Tabular))
                    }
                }
            }
        }
        item {
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { confirmDelete = true }, enabled = s.endedAt != null) {
                Text(if (s.endedAt != null) "Eliminar sesión" else "Eliminar (disponible al terminar la sesión)", color = if (s.endedAt != null) Tg.Critical else Tg.TextSecondary)
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Eliminar sesión") },
            text = { Text("Se borrarán la sesión, sus muestras y sus eventos. Esta acción no se puede deshacer.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        repo.delete(id)
                        onBack()
                    }
                }) { Text("Eliminar", color = Tg.Critical) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
            containerColor = Tg.Surface, titleContentColor = Tg.Text, textContentColor = Tg.TextSecondary,
        )
    }
}

private fun thermalEventLabel(e: com.thermoguard.obd.data.database.ThermalEventEntity): String = when (e.type) {
    "IDLE_ANOMALY" -> "Incremento térmico sostenido en ralentí"
    else -> "Recuperación: " + (com.thermoguard.obd.core.thermal.RecoveryType.entries.find { it.name == e.type }?.label?.lowercase() ?: e.type)
}

private fun thermalEventDetail(e: com.thermoguard.obd.data.database.ThermalEventEntity): String = buildString {
    if (e.peakC != null && e.minC != null) append(String.format(esCO, "%.0f → %.0f °C", e.peakC, e.minC))
    else if (e.peakC != null) append(String.format(esCO, "máx %.0f °C", e.peakC))
    append(" · ").append(duration((e.durationSec * 1000).toLong()))
    e.avgSpeedKmh?.let { append(String.format(esCO, " · %.0f km/h", it)) }
    if (e.type == "PROBABLE_FAN_COOLING") {
        val ev = com.thermoguard.obd.core.thermal.Evidence.entries.find { it.name == e.fanEvidence }?.label?.lowercase()
        append(" · inferido, evidencia ").append(ev ?: "--")
    }
    if (e.quality == "BAD") append(" · incompleta")
}

private fun electricalColor(severity: String): Color = when (severity) {
    "CRITICAL" -> Tg.Critical
    "WARNING" -> Tg.Orange
    "ADVISORY" -> Tg.Yellow
    else -> Tg.Grey
}

private fun thermalEventColor(type: String): Color = when (type) {
    "IDLE_ANOMALY" -> Tg.Orange
    "PROBABLE_FAN_COOLING" -> Tg.Teal
    else -> Tg.Text
}

/** Compara los viajes reales recientes: montaña o carga alta, carretera, tráfico y recuperación en ralentí. */
@Composable
private fun TripComparisonCard(rows: List<TripComparison>) {
    Box(Modifier.fillMaxWidth().glass()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("COMPARAR VIAJES (REFRIGERANTE PROMEDIO)", color = Tg.TextSecondary, style = LabelCaps)
            Row(Modifier.fillMaxWidth()) {
                listOf("Viaje", "Carga alta", "Carretera", "Tráfico", "Ralentí").forEachIndexed { i, h ->
                    Text(h, color = Tg.TextSecondary, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(if (i == 0) 1.3f else 1f))
                }
            }
            rows.forEach { r ->
                Row(Modifier.fillMaxWidth()) {
                    Text(fmt(r.session.startedAt, DateTimeFormatter.ofPattern("d MMM HH:mm", esCO)), color = Tg.Text,
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1.3f))
                    listOf(r.highLoadC, r.normalC, r.trafficC, r.idleC).forEach { c ->
                        Text(c?.let { String.format(esCO, "%.0f°", it) } ?: "--", color = tempColor(c),
                            style = MaterialTheme.typography.bodySmall.merge(Tg.Tabular), modifier = Modifier.weight(1f))
                    }
                }
                Text(
                    buildString {
                        append("Ralentí: ${r.idleFanRecoveries} recuperaciones probables por ventilador")
                        r.avgIdleRecoverySec?.let { append(String.format(esCO, " (prom %.0f s)", it)) }
                        append(" · en movimiento: ${r.passiveRecoveries}")
                        if (r.anomalies > 0) append(" · anomalías en ralentí: ${r.anomalies}")
                    },
                    color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall,
                )
            }
            Text("Solo viajes grabados desde esta versión. Carga alta incluye subidas, sin afirmar que lo sean.",
                color = Tg.TextSecondary, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text.uppercase(), color = Tg.TextSecondary, style = LabelCaps, modifier = Modifier.padding(top = 8.dp, start = 6.dp))
}

private fun eventColor(type: String): Color? = when (type) {
    "CRITICAL", "MONITORING_LOST" -> Tg.Critical
    "WARNING", "IDLE_ANOMALY", "RAPID_RISE", "VOLTAGE_SUSTAINED" -> Tg.Orange
    "DISCONNECT", "VOLTAGE_INTERMITTENT" -> Tg.Grey
    else -> null
}

@Composable
private fun Legend() {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        LegendItem(Tg.Teal, "Refrigerante")
        LegendItem(Tg.Cold.copy(alpha = 0.5f), "Velocidad")
        LegendItem(Tg.Yellow.copy(alpha = 0.4f), "Calentamiento detenido")
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        LegendItem(Tg.Critical, "Crítico")
        LegendItem(Tg.Orange, "Aviso")
        LegendItem(Tg.Grey, "Desconexión")
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        LegendItem(Tg.Teal.copy(alpha = 0.3f), "Recuperación")
        LegendItem(Tg.Cold.copy(alpha = 0.3f), "A baja velocidad")
        LegendItem(Tg.Orange.copy(alpha = 0.3f), "Anomalía en ralentí")
    }
    Text("Triángulos arriba: eventos eléctricos, en el mismo eje de tiempo que la gráfica de voltaje.",
        color = Tg.TextSecondary, style = MaterialTheme.typography.labelSmall)
}

@Composable
private fun LegendItem(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(color, RoundedCornerShape(2.dp)))
        Spacer(Modifier.width(4.dp))
        Text(label, color = Tg.TextSecondary, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun SessionChart(d: Detail, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = Tg.TextSecondary, fontSize = 10.sp, fontFeatureSettings = "tnum")
    val temps = remember(d) { d.samples.mapNotNull { it.coolantC } }
    val speeds = remember(d) { d.samples.mapNotNull { it.speedKmh } }

    Canvas(modifier) {
        val left = 34.dp.toPx()
        val bottom = 16.dp.toPx()
        val w = size.width - left
        val h = size.height - bottom
        val t0 = d.samples.first().timestamp
        val t1 = maxOf(d.samples.last().timestamp, t0 + 1)
        val yMin = minOf(60.0, temps.min() - 2)
        val yMax = maxOf(115.0, temps.max() + 2)
        val vMax = maxOf(120.0, speeds.maxOrNull() ?: 0.0)
        fun x(t: Long) = left + (t - t0).toFloat() / (t1 - t0) * w
        fun y(c: Double) = (h * (1 - (c - yMin) / (yMax - yMin))).toFloat()

        // Recuperaciones termicas y anomalias en ralenti: mismas franjas que en la grafica electrica.
        thermalBands(d.thermal, t0, t1, ::x, h)

        // Calentamiento con el vehiculo detenido
        d.episodes.forEach { e ->
            drawRect(Tg.Yellow.copy(alpha = 0.18f), Offset(x(e.startTs), 0f), Size((x(e.endTs) - x(e.startTs)).coerceAtLeast(2f), h))
        }

        // Umbrales 101 / 105 / 110
        val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 8f))
        listOf(101.0 to Tg.Yellow, 105.0 to Tg.Orange, 110.0 to Tg.Critical).forEach { (c, col) ->
            val yy = y(c)
            drawLine(col.copy(alpha = 0.7f), Offset(left, yy), Offset(size.width, yy), 1.dp.toPx(), pathEffect = dash)
            drawText(measurer, c.roundToInt().toString(), Offset(0f, yy - 7.sp.toPx()), labelStyle.copy(color = col))
        }
        drawText(measurer, yMin.roundToInt().toString(), Offset(0f, h - 12.sp.toPx()), labelStyle)

        // Velocidad, trazo tenue en su propia escala 0..vMax
        lineThrough(d.samples, { it.speedKmh }, ::x) { (h * (1 - it / vMax)).toFloat() }
            ?.let { drawPath(it, Tg.Cold.copy(alpha = 0.35f), style = Stroke(1.dp.toPx())) }

        // Refrigerante: los nulos y los huecos cortan la linea, nunca se dibuja 0
        lineThrough(d.samples, { it.coolantC }, ::x, ::y)
            ?.let { drawPath(it, Tg.Teal, style = Stroke(2.dp.toPx())) }

        // Eventos
        d.events.forEach { e ->
            val col = when (e.type) {
                "CRITICAL" -> Tg.Critical
                "WARNING" -> Tg.Orange
                "DISCONNECT" -> Tg.Grey
                else -> return@forEach
            }
            val xx = x(e.timestamp.coerceIn(t0, t1))
            drawLine(col.copy(alpha = 0.6f), Offset(xx, 0f), Offset(xx, h), 1.dp.toPx())
            drawCircle(col, 4.dp.toPx(), Offset(xx, e.coolantC?.let(::y) ?: 4.dp.toPx()))
        }

        // Marcadores electricos arriba, en el mismo eje de tiempo que la grafica de voltaje.
        electricalTicks(d.electrical, t0, t1, ::x)

        // Eje de tiempo
        drawLine(Tg.TextSecondary.copy(alpha = 0.4f), Offset(left, h), Offset(size.width, h), 1f)
        drawText(measurer, fmt(t0, timeFmt), Offset(left, h + 2.dp.toPx()), labelStyle)
        val end = measurer.measure(fmt(t1, timeFmt), labelStyle)
        drawText(end, topLeft = Offset(size.width - end.size.width, h + 2.dp.toPx()))
    }
}

private fun lineThrough(
    samples: List<SampleEntity>,
    value: (SampleEntity) -> Double?,
    x: (Long) -> Float,
    y: (Double) -> Float,
): Path? {
    val path = Path()
    var drawing = false
    var lastT = 0L
    var any = false
    for (s in samples) {
        val v = value(s)
        if (v == null) { drawing = false; continue }
        if (drawing && s.timestamp - lastT <= LINE_GAP_MS) path.lineTo(x(s.timestamp), y(v))
        else path.moveTo(x(s.timestamp), y(v))
        drawing = true
        lastT = s.timestamp
        any = true
    }
    return if (any) path else null
}
