package com.thermoguard.obd.ui.dashboard

import android.text.format.DateFormat
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thermoguard.obd.NotificationWarningCard
import com.thermoguard.obd.core.alerts.AlertDecision
import com.thermoguard.obd.core.alerts.AlertLevel
import com.thermoguard.obd.core.obd.Metric
import com.thermoguard.obd.core.telemetry.Availability
import com.thermoguard.obd.core.thermal.ThermalConfig
import com.thermoguard.obd.core.thermal.ThermalStatus
import com.thermoguard.obd.overlay.OverlayModel
import com.thermoguard.obd.data.preferences.AppSettings
import com.thermoguard.obd.data.repository.ChartPoint
import com.thermoguard.obd.data.repository.ConnectionPhase
import com.thermoguard.obd.data.repository.MonitorState
import com.thermoguard.obd.ui.components.ClusterGauge
import com.thermoguard.obd.ui.components.SimTag
import com.thermoguard.obd.ui.components.criticalPulse
import com.thermoguard.obd.ui.theme.LabelCaps
import com.thermoguard.obd.ui.theme.LineIcon
import com.thermoguard.obd.ui.theme.NumberLarge
import com.thermoguard.obd.ui.theme.NumberMedium
import com.thermoguard.obd.ui.theme.REFERENCE_DISCLAIMER
import com.thermoguard.obd.ui.theme.TgBackground
import com.thermoguard.obd.ui.theme.TgBlue
import com.thermoguard.obd.ui.theme.TgCrimson
import com.thermoguard.obd.ui.theme.TgHairline
import com.thermoguard.obd.ui.theme.TgIcon
import com.thermoguard.obd.ui.theme.TgOrange
import com.thermoguard.obd.ui.theme.TgRed
import com.thermoguard.obd.ui.theme.TgSilver
import com.thermoguard.obd.ui.theme.TgSurfaceHigh
import com.thermoguard.obd.ui.theme.TgTeal
import com.thermoguard.obd.ui.theme.TgText
import com.thermoguard.obd.ui.theme.TgTextDim
import com.thermoguard.obd.ui.theme.TgTextSecondary
import com.thermoguard.obd.ui.theme.TgYellow
import com.thermoguard.obd.ui.theme.ThermoGuardLogo
import com.thermoguard.obd.ui.theme.glass
import com.thermoguard.obd.ui.theme.labelEs
import com.thermoguard.obd.ui.theme.severityColor
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor

@Composable
fun DashboardScreen(vm: DashboardViewModel, onOpenConnection: () -> Unit, onDrivingMode: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth > maxHeight && maxWidth >= 600.dp
        if (!state.running) {
            EmptyDashboard(onOpenConnection)
        } else if (wide) {
            // Disposicion de infoentretenimiento: instrumento a la izquierda, widgets a la derecha.
            // El instrumento queda siempre a la vista; avisos y simulador encabezan la columna derecha.
            val gauge = (maxHeight - 150.dp).coerceIn(170.dp, 460.dp)
            Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ScrollColumn(Modifier.weight(1f)) {
                    StatusStrip(state, compact = true)
                    HeroPanel(state.thermal, settings.thermal, gauge)
                    FanDemandCard(state)
                }
                ScrollColumn(Modifier.weight(1f)) {
                    Banners(state, vm)
                    MetricsGrid(state, columns = 2)
                    SecondaryBlock(state, settings, vm, onDrivingMode)
                }
            }
        } else {
            ScrollColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                StatusStrip(state)
                Banners(state, vm)
                HeroPanel(state.thermal, settings.thermal, 340.dp)
                FanDemandCard(state)
                MetricsGrid(state, columns = 2)
                SecondaryBlock(state, settings, vm, onDrivingMode)
            }
        }
    }
}

@Composable
private fun ScrollColumn(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.verticalScroll(rememberScrollState()).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp), content = content)

@Composable
private fun Banners(state: MonitorState, vm: DashboardViewModel) {
    if (state.simulated) SimBanner(state)
    AlertBanner(state.alert, vm::acknowledge)
    state.electricalAlert?.let { e ->
        val color = when (e.severity) {
            com.thermoguard.obd.core.electrical.ElectricalSeverity.CRITICAL -> TgRed
            com.thermoguard.obd.core.electrical.ElectricalSeverity.WARNING -> TgOrange
            else -> TgYellow
        }
        WarningCard("${e.type.label} · evento eléctrico #${e.id}", "${e.category.label}. ${e.message}", color)
    }
}

/** Grafica, edad del dato, acciones y overlay. */
@Composable
private fun SecondaryBlock(state: MonitorState, settings: AppSettings, vm: DashboardViewModel, onDrivingMode: () -> Unit) {
    var layers by rememberSaveable { mutableStateOf(ChartLayer.DEFAULT.map { it.name }.toSet()) }
    SectionCard("Últimos 5 minutos") {
        ThermalChart(state.chart, state.now, settings.thermal, ChartLayer.entries.filter { it.name in layers }.toSet())
        LayerChips(layers) { name -> layers = if (name in layers) layers - name else layers + name }
    }
    DataAge(state.thermal)
    ThermalContextCard(state, settings.thermal)
    FanCard(state)
    RecoveriesCard(state)
    Button(onDrivingMode, Modifier.fillMaxWidth().height(60.dp)) {
        LineIcon(TgIcon.DRIVE, color = TgBackground, size = 22.dp)
        Spacer(Modifier.width(10.dp))
        Text("Modo conducción", style = MaterialTheme.typography.titleMedium)
    }
    OutlinedButton(vm::stop, Modifier.fillMaxWidth().height(52.dp), border = androidx.compose.foundation.BorderStroke(1.dp, TgHairline)) {
        LineIcon(TgIcon.STOP, color = TgText, size = 18.dp)
        Spacer(Modifier.width(8.dp))
        Text("Detener monitorización", color = TgText)
    }
    NotificationWarningCard()
    OverlayControls(vm, settings, state.overlayPermissionMissing)
    Spacer(Modifier.height(8.dp))
}

// ---------- Franja de estado ----------

@Composable
private fun rememberClock(): String {
    val context = LocalContext.current
    val pattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm"
    val time by produceState(SimpleDateFormat(pattern, Locale.getDefault()).format(Date()), pattern) {
        while (true) {
            value = SimpleDateFormat(pattern, Locale.getDefault()).format(Date())
            delay(60_000 - System.currentTimeMillis() % 60_000)
        }
    }
    return time
}

@Composable
private fun StatusStrip(state: MonitorState, compact: Boolean = false) {
    if (compact) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val (text, color) = connectionStatus(state)
            Box(Modifier.weight(1f)) { StatusChip(text, color) }
            if (state.simulated) SimTag()
            Text(rememberClock(), style = NumberMedium, color = TgText, modifier = Modifier.padding(start = 4.dp))
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ThermoGuardLogo(size = 26.dp)
            Spacer(Modifier.width(10.dp))
            Text("ThermoGuard", style = MaterialTheme.typography.titleMedium, color = TgText, modifier = Modifier.weight(1f))
            Text(rememberClock(), style = NumberMedium, color = TgText)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val (text, color) = connectionStatus(state)
            StatusChip(text, color)
            if (state.simulated) SimTag()
        }
    }
}

/** Texto y color del estado de enlace. Distingue Bluetooth conectado de ECU respondiendo. */
fun connectionStatus(state: MonitorState): Pair<String, Color> = when {
    !state.running -> "Detenido" to TgTextSecondary
    state.phase == ConnectionPhase.RECONNECTING -> {
        val secs = state.nextRetryAt?.let { ((it - state.now) / 1000).coerceAtLeast(0) } ?: 0
        "Reconectando (intento ${state.reconnectAttempt}, en $secs s)" to TgYellow
    }
    state.phase == ConnectionPhase.ECU_ONLINE -> "ECU respondiendo" to TgTeal
    state.phase == ConnectionPhase.ECU_NO_RESPONSE -> "ECU sin respuesta" to TgOrange
    state.phase == ConnectionPhase.INITIALIZING -> "Bluetooth conectado" to TgBlue
    state.phase == ConnectionPhase.CONNECTING -> "Conectando Bluetooth" to TgBlue
    state.phase == ConnectionPhase.ERROR -> "Error" to TgRed
    else -> state.phase.label to TgTextSecondary
}

@Composable
private fun SimBanner(state: MonitorState) {
    Row(
        Modifier.fillMaxWidth().background(TgOrange, RoundedCornerShape(22.dp)).padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("MODO SIMULADOR: ${state.scenario?.label ?: ""}", color = TgBackground, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
            Text("Datos ficticios. No provienen del vehículo.", color = TgBackground, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun AlertBanner(alert: AlertDecision, onAck: () -> Unit) {
    if (alert.level < AlertLevel.WARNING) return
    val color = if (alert.level == AlertLevel.WARNING) TgOrange else TgRed
    val title = when (alert.level) {
        AlertLevel.CRITICAL -> "ALERTA CRÍTICA"
        AlertLevel.MONITORING_LOST -> "MONITORIZACIÓN PERDIDA"
        else -> "ADVERTENCIA"
    }
    Column(
        Modifier.fillMaxWidth().background(color, RoundedCornerShape(24.dp)).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, style = LabelCaps, color = TgBackground, fontWeight = FontWeight.Bold)
        Text(alert.message, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = TgBackground)
        if (alert.continuousSound) {
            Button(
                onAck, Modifier.fillMaxWidth().height(64.dp),
                colors = ButtonDefaults.buttonColors(containerColor = TgBackground, contentColor = TgText),
            ) { Text("Reconocer alarma", style = MaterialTheme.typography.titleLarge) }
        } else if (alert.acknowledged) {
            Text("Alarma reconocida: el sonido se silenció por un tiempo, la condición sigue activa.", color = TgBackground, style = MaterialTheme.typography.bodySmall)
        }
    }
}

// ---------- Instrumento principal ----------

@Composable
private fun HeroPanel(status: ThermalStatus, cfg: ThermalConfig, gaugeSize: Dp) {
    val stale = status.isStale
    val animated by animateColorAsState(severityColor(status.state, stale), tween(300), label = "stateColor")
    val color = if (stale) severityColor(status.state, true) else animated
    Column(
        Modifier.fillMaxWidth().glass().padding(horizontal = 16.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ClusterGauge(status, cfg, Modifier.widthIn(max = gaugeSize).fillMaxWidth())
        if (stale && status.currentC != null) {
            Text("Dato desactualizado (${(status.ageMs ?: 0) / 1000} s)", color = TgYellow, style = MaterialTheme.typography.titleSmall)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Dot(color, 8)
            Spacer(Modifier.width(10.dp))
            Text(status.state.labelEs(), color = color, style = MaterialTheme.typography.headlineSmall)
        }
        Text(REFERENCE_DISCLAIMER, color = TgTextSecondary, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
    }
}

fun formatTemp(c: Double?): String = c?.let { "%.0f".format(it) } ?: "--"

/** Flecha de tendencia en texto. Banda muerta de 0,3 °C/min para no parpadear. */
fun trendGlyph(t: Double?): String = when {
    t == null -> ""
    t > 0.3 -> "▲"
    t < -0.3 -> "▼"
    else -> "▶"
}

// ---------- Widgets de metricas ----------

@Composable
private fun MetricsGrid(state: MonitorState, columns: Int) {
    val t = state.telemetry
    val now = state.now
    val status = state.thermal
    fun value(m: Metric, fmt: String, maxAge: Long = 5000): String =
        if (t[m]?.availability == Availability.UNSUPPORTED) "No soportado" else t.fresh(m, now, maxAge)?.let { fmt.format(it) } ?: "--"

    // Mismo criterio que el CSV: ECU (0142) si esta fresca, si no ATRV, siempre rotulado; la otra fuente debajo.
    val el = state.electrical
    val vLabel = if (el?.source == com.thermoguard.obd.core.electrical.VoltageSource.ATRV) "Voltaje adaptador (ATRV)" else "Voltaje ECU (0142)"
    val vValue = el?.voltageV?.let { "%.1f".format(it) } ?: "--"
    val vSub = buildString {
        if (el?.source == com.thermoguard.obd.core.electrical.VoltageSource.ECU) el?.atrvV?.let { append("ATRV %.1f V".format(it)) }
        el?.deltaV?.let { append(" · Δ %+.2f V".format(it)) }
        el?.flag?.takeIf { it != com.thermoguard.obd.core.electrical.ElectricalFlag.OK }?.let { append(if (isEmpty()) "" else " · ").append(it.label) }
    }.trim().ifEmpty { null }

    val tiles: List<@Composable (Modifier) -> Unit> = listOf(
        { m -> MetricTile("Máxima de la sesión", formatTemp(status.maxC), "°C", m, icon = TgIcon.PEAK) },
        { m -> TrendTile(status.trendCPerMin, m) },
        { m -> MetricTile("RPM", value(Metric.RPM, "%.0f"), "rpm", m, icon = TgIcon.RPM) },
        { m -> MetricTile("Velocidad", value(Metric.SPEED, "%.0f"), "km/h", m, icon = TgIcon.SPEED) },
        { m -> MetricTile(vLabel, vValue, "V", m, sub = vSub, icon = TgIcon.VOLT) },
        { m -> MetricTile("Carga motor", value(Metric.ENGINE_LOAD, "%.0f"), "%", m, icon = TgIcon.LOAD) },
        { m ->
            val atf = if (state.supportedPids != null && state.atfHeader == null) "No disponible" else value(Metric.ATF_TEMP, "%.0f", 15_000)
            MetricTile("Aceite caja (ATF)", atf, "°C", m, sub = "Sin verificar contra escáner", icon = TgIcon.THERMO)
        },
        { m -> IdleTile(status, m) },
        { m -> MetricTile("Recorrido del viaje", OverlayModel.tripKm(state.tripKm), "km", m, icon = TgIcon.SPEED) },
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        tiles.chunked(columns).forEach { row ->
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { it(Modifier.weight(1f).fillMaxHeight()) }
            }
        }
    }
}

/** Detencion actual con motor encendido y cuanto subio el refrigerante en ella; abajo, el total del viaje. */
@Composable
private fun IdleTile(status: ThermalStatus, modifier: Modifier) {
    val streak = status.idleStreakSec.toLong()
    val rise = status.idleStreakRiseC
    val sub = buildString {
        if (streak > 0 && rise != null) append("%+.1f °C en esta detención · ".format(rise))
        append("Total ${clock(status.secondsIdleEngineOn.toLong())}")
    }
    MetricTile("Ralentí", if (streak > 0) clock(streak) else "--", if (streak > 0) "min" else "", modifier, sub = sub, icon = TgIcon.STOP)
}

private fun clock(sec: Long): String = "%d:%02d".format(sec / 60, sec % 60)

@Composable
private fun TileFrame(label: String, icon: TgIcon?, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.glass(RoundedCornerShape(20.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                LineIcon(icon, color = TgSilver, size = 18.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text(label.uppercase(), style = LabelCaps, color = TgTextSecondary, maxLines = 2)
        }
        content()
    }
}

@Composable
private fun TrendTile(trend: Double?, modifier: Modifier) {
    TileFrame("Tendencia", TgIcon.TREND, modifier) {
        if (trend == null) {
            Text("--", style = NumberMedium, color = TgTextSecondary)
            Text("Calculando", style = MaterialTheme.typography.bodySmall, color = TgTextSecondary)
        } else {
            // Misma banda muerta que trendGlyph: flecha arriba, abajo o estable.
            val deg = when {
                trend > 0.3 -> -90f
                trend < -0.3 -> 90f
                else -> 0f
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                LineIcon(TgIcon.CHEVRON, Modifier.rotate(deg), color = TgText, size = 22.dp)
                Spacer(Modifier.width(4.dp))
                Text("%+.1f".format(trend), style = NumberLarge, color = TgText, maxLines = 1)
                Spacer(Modifier.width(4.dp))
                Text("°C/min", style = MaterialTheme.typography.labelMedium, color = TgTextSecondary, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

// ---------- Grafica de 5 minutos ----------

private val axisLabelStyle = TextStyle(color = TgTextDim, fontSize = 10.sp, fontFeatureSettings = "tnum")

private fun DrawScope.drawLabel(measurer: TextMeasurer, text: String, center: Offset) {
    val layout = measurer.measure(text, axisLabelStyle)
    drawText(layout, topLeft = Offset(center.x - layout.size.width / 2f, center.y - layout.size.height / 2f))
}

/** Curva suavizada por puntos medios, desde el punto actual del trazo hasta el ultimo punto. */
private fun Path.curveThrough(pts: List<Offset>) {
    for (i in 1 until pts.size) {
        val a = pts[i - 1]
        val b = pts[i]
        quadraticTo(a.x, a.y, (a.x + b.x) / 2, (a.y + b.y) / 2)
    }
    lineTo(pts.last().x, pts.last().y)
}

/** Capas de la grafica. Por defecto solo temperatura y ralenti, para no saturar. */
enum class ChartLayer(val label: String, val color: Color) {
    TEMP("Temperatura", TgText),
    SPEED("Velocidad", TgBlue),
    LOAD("Carga", TgOrange),
    RPM("RPM", TgYellow),
    IDLE("Ralentí", TgTeal),
    RECOVERY("Recuperaciones", TgTeal),
    ALERTS("Alertas", TgRed);

    companion object {
        val DEFAULT = setOf(TEMP, IDLE)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LayerChips(active: Set<String>, onToggle: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ChartLayer.entries.forEach { l ->
            FilterChip(
                selected = l.name in active,
                onClick = { onToggle(l.name) },
                label = { Text(l.label, style = MaterialTheme.typography.labelSmall) },
                leadingIcon = { Dot(l.color, 6) },
            )
        }
    }
}

/**
 * Temperatura en el eje izquierdo (°C). Velocidad, carga y RPM comparten el eje derecho normalizado a su
 * escala completa (150 km/h, 100 %, 6000 rpm), rotulada en la leyenda. Ralenti, recuperaciones y
 * alertas son bandas de fondo.
 */
@Composable
private fun ThermalChart(points: List<ChartPoint>, now: Long, cfg: ThermalConfig, layers: Set<ChartLayer>) {
    val measurer = rememberTextMeasurer()
    if (points.isEmpty()) {
        Text("Sin lecturas en los últimos 5 minutos", color = TgTextSecondary, style = MaterialTheme.typography.bodyMedium)
        return
    }
    val secondary = layers.filter { it == ChartLayer.SPEED || it == ChartLayer.LOAD || it == ChartLayer.RPM }
    Canvas(Modifier.fillMaxWidth().height(190.dp)) {
        val left = 30.dp.toPx()
        val bottom = 20.dp.toPx()
        val top = 8.dp.toPx()
        val right = if (secondary.isEmpty()) 6.dp.toPx() else 28.dp.toPx()
        val w = size.width - left - right
        val h = size.height - top - bottom
        val end = maxOf(now, points.last().t)
        val start = end - 5 * 60_000L
        val visible = points.filter { it.t >= start }
        val lo = floor((minOf(visible.minOfOrNull { it.rawC } ?: cfg.stableFromC, cfg.stableFromC) - 5) / 10) * 10
        val hi = ceil((maxOf(visible.maxOfOrNull { it.rawC } ?: cfg.criticalFromC, cfg.criticalFromC) + 3) / 10) * 10
        fun x(t: Long) = left + w * ((t - start).toFloat() / (end - start))
        fun y(c: Double) = top + h * (1f - ((c - lo) / (hi - lo)).toFloat())
        fun yFrac(f: Double) = top + h * (1f - f.coerceIn(0.0, 1.0).toFloat())

        // Bandas de fondo: ralenti, recuperacion y alerta.
        fun bands(color: Color, alpha: Float, pick: (ChartPoint) -> Boolean) {
            var from: Long? = null
            var prev: ChartPoint? = null
            for (p in visible + listOf(null)) {
                val on = p != null && pick(p) && (prev == null || p.t - prev.t <= 10_000)
                if (on && from == null) from = p!!.t
                if (!on && from != null) {
                    val to = prev?.t ?: from!!
                    drawRect(color.copy(alpha = alpha), Offset(x(from!!), top), androidx.compose.ui.geometry.Size(maxOf(x(to) - x(from!!), 2f), h))
                    from = if (p != null && pick(p)) p.t else null
                }
                prev = p
            }
        }
        if (ChartLayer.IDLE in layers) bands(TgTeal, 0.08f) { it.idle }
        if (ChartLayer.RECOVERY in layers) bands(TgBlue, 0.12f) { it.recovering }
        if (ChartLayer.ALERTS in layers) bands(TgRed, 0.16f) { it.alert }

        val step = if (hi - lo > 60) 20 else 10
        var v = lo
        while (v <= hi) {
            drawLine(Color(0xFF1C2026), Offset(left, y(v)), Offset(left + w, y(v)), strokeWidth = 1f)
            drawLabel(measurer, "%.0f".format(v), Offset(left / 2, y(v)))
            v += step
        }
        if (secondary.isNotEmpty()) {
            listOf(0.0, 0.5, 1.0).forEach { f -> drawLabel(measurer, "${(f * 100).toInt()}%", Offset(left + w + right / 2, yFrac(f))) }
        }
        for (m in 0..5) {
            val label = if (m == 5) "0 min" else "-${5 - m}"
            drawLabel(measurer, label, Offset(x(start + m * 60_000L).coerceIn(left + 12f, left + w - 18f), top + h + bottom / 2))
        }
        val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 6.dp.toPx()))
        listOf(cfg.elevatedFromC to TgYellow, cfg.warningFromC to TgOrange, cfg.criticalFromC to TgRed).forEach { (c, col) ->
            drawLine(col.copy(alpha = 0.7f), Offset(left, y(c)), Offset(left + w, y(c)), strokeWidth = 1.dp.toPx(), pathEffect = dash)
        }

        // Tramos continuos; un hueco de mas de 10 s corta la linea en vez de inventar datos.
        fun segments(value: (ChartPoint) -> Float?): List<List<Offset>> {
            val out = mutableListOf<MutableList<Offset>>()
            var prevT = Long.MIN_VALUE
            for (p in visible) {
                val yy = value(p)
                if (yy == null) { prevT = Long.MIN_VALUE; continue }
                if (out.isEmpty() || p.t - prevT > 10_000) out.add(mutableListOf())
                out.last().add(Offset(x(p.t), yy))
                prevT = p.t
            }
            return out
        }
        for (l in secondary) {
            val scale = when (l) { ChartLayer.SPEED -> 150.0; ChartLayer.RPM -> 6000.0; else -> 100.0 }
            val pick: (ChartPoint) -> Double? = when (l) { ChartLayer.SPEED -> { p -> p.speedKmh }; ChartLayer.RPM -> { p -> p.rpm }; else -> { p -> p.loadPct } }
            for (seg in segments { p -> pick(p)?.let { yFrac(it / scale) } }) {
                if (seg.size < 2) continue
                val path = Path().apply { moveTo(seg.first().x, seg.first().y); seg.drop(1).forEach { lineTo(it.x, it.y) } }
                drawPath(path, l.color.copy(alpha = 0.8f), style = Stroke(1.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        if (ChartLayer.TEMP in layers) {
            val segs = segments { p -> y(p.smoothC) }
            val base = top + h
            val fill = Brush.verticalGradient(listOf(TgSilver.copy(alpha = 0.22f), Color.Transparent), startY = top, endY = base)
            for (seg in segs) {
                val first = seg.first()
                val area = Path().apply { moveTo(first.x, base); lineTo(first.x, first.y); curveThrough(seg); lineTo(seg.last().x, base); close() }
                drawPath(area, fill)
                val line = Path().apply { moveTo(first.x, first.y); curveThrough(seg) }
                drawPath(line, TgText.copy(alpha = 0.12f), style = Stroke(6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(line, TgText, style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            segs.lastOrNull()?.lastOrNull()?.let {
                drawCircle(TgText.copy(alpha = 0.18f), 7.dp.toPx(), it)
                drawCircle(TgText, 3.dp.toPx(), it)
            }
        }
    }
    if (secondary.isNotEmpty()) {
        Text("Eje derecho: velocidad sobre 150 km/h, carga sobre 100 %, RPM sobre 6000.", color = TgTextSecondary, style = MaterialTheme.typography.bodySmall)
    }
}

// ---------- Edad del dato ----------

@Composable
private fun DataAge(status: ThermalStatus) {
    val age = status.ageMs
    val (text, color) = when {
        age == null -> "Sin lecturas de temperatura todavía" to TgTextSecondary
        age > 10_000 -> "Monitorización perdida. Última lectura hace ${age / 1000} s" to TgRed
        age > 5_000 -> "Última lectura hace ${age / 1000} s" to TgYellow
        else -> "Última lectura hace ${age / 1000} s" to TgTextSecondary
    }
    val animated by animateColorAsState(color, label = "ageColor")
    val pulse = criticalPulse(age != null && age > 10_000)
    Row(Modifier.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Dot(animated.copy(alpha = pulse))
        Spacer(Modifier.width(10.dp))
        Text(text, color = animated, style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"))
    }
}

// ---------- Estado vacio ----------

@Composable
private fun EmptyDashboard(onOpenConnection: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(180.dp)) {
                drawCircle(Brush.radialGradient(listOf(TgCrimson.copy(alpha = 0.22f), Color.Transparent)))
                drawCircle(TgHairline, size.minDimension * 0.36f, style = Stroke(1.dp.toPx()))
            }
            ThermoGuardLogo(size = 76.dp)
        }
        Text("Sin monitorización activa", style = MaterialTheme.typography.headlineMedium, color = TgText, textAlign = TextAlign.Center)
        Text(
            "Conecta el adaptador ELM327 o inicia el modo simulador desde Conexión.",
            color = TgTextSecondary, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge,
        )
        Button(onOpenConnection, Modifier.widthIn(max = 420.dp).fillMaxWidth().height(56.dp)) {
            LineIcon(TgIcon.LINK, color = TgBackground, size = 20.dp)
            Spacer(Modifier.width(8.dp))
            Text("Ir a Conexión", style = MaterialTheme.typography.titleMedium)
        }
        Text(
            "ThermoGuard es un monitor complementario: no reemplaza el indicador del tablero ni certifica que el vehículo sea seguro.",
            color = TgTextSecondary, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall,
        )
    }
}

// ---------- Componentes compartidos ----------

/** Grupo con encabezado en mayusculas fuera de un panel de vidrio. */
@Composable
fun SectionCard(title: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title != null) Text(title.uppercase(), style = LabelCaps, color = TgTextSecondary, modifier = Modifier.padding(start = 6.dp))
        Column(Modifier.fillMaxWidth().glass().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
fun WarningCard(title: String, body: String, color: Color = TgYellow, action: (@Composable () -> Unit)? = null) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        Modifier.fillMaxWidth().glass(shape, tint = color.copy(alpha = 0.08f)).border(1.dp, color.copy(alpha = 0.35f), shape).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Dot(color)
            Spacer(Modifier.width(10.dp))
            Text(title, color = color, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        }
        Text(body, color = TgText, style = MaterialTheme.typography.bodyMedium)
        action?.invoke()
    }
}

@Composable
fun StatusChip(text: String, color: Color) {
    val animated by animateColorAsState(color, label = "chipColor")
    Row(
        Modifier.background(animated.copy(alpha = 0.12f), RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(14.dp), contentAlignment = Alignment.Center) {
            Dot(animated.copy(alpha = 0.25f), 14)
            Dot(animated, 7)
        }
        Spacer(Modifier.width(8.dp))
        Text(text, color = animated, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

@Composable
fun MetricTile(label: String, value: String, unit: String, modifier: Modifier = Modifier, sub: String? = null, icon: TgIcon? = null) {
    TileFrame(label, icon, modifier) {
        val numeric = value != "--" && value != "No soportado" && value != "No disponible"
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                value,
                style = if (numeric) NumberLarge else NumberMedium,
                color = if (numeric) TgText else TgTextSecondary,
                maxLines = 1,
            )
            if (numeric) {
                Spacer(Modifier.width(4.dp))
                Text(unit, style = MaterialTheme.typography.labelMedium, color = TgTextSecondary, modifier = Modifier.padding(bottom = 5.dp))
            }
        }
        if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = TgTextSecondary)
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(value = checked, role = Role.Switch, onValueChange = onChange).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.bodyLarge, color = TgText)
        Switch(
            checked, onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = TgText, checkedTrackColor = TgCrimson, checkedBorderColor = TgCrimson,
                uncheckedThumbColor = TgTextSecondary, uncheckedTrackColor = TgSurfaceHigh, uncheckedBorderColor = TgHairline,
            ),
        )
    }
}

@Composable
fun Dot(color: Color, size: Int = 8) = Box(Modifier.size(size.dp).background(color, CircleShape))

@Composable
fun SecondaryText(text: String) = Text(text, color = TgTextSecondary, style = MaterialTheme.typography.bodyMedium)
