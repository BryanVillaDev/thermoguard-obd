package com.thermoguard.obd.ui.dashboard

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thermoguard.obd.core.alerts.AlertDecision
import com.thermoguard.obd.core.alerts.AlertLevel
import com.thermoguard.obd.core.obd.Metric
import com.thermoguard.obd.core.telemetry.Availability
import com.thermoguard.obd.core.thermal.ThermalConfig
import com.thermoguard.obd.core.thermal.ThermalStatus
import com.thermoguard.obd.data.preferences.AppSettings
import com.thermoguard.obd.data.repository.ChartPoint
import com.thermoguard.obd.data.repository.ConnectionPhase
import com.thermoguard.obd.data.repository.MonitorState
import com.thermoguard.obd.NotificationWarningCard
import com.thermoguard.obd.ui.theme.LabelCaps
import com.thermoguard.obd.ui.theme.NumberHuge
import com.thermoguard.obd.ui.theme.NumberLarge
import com.thermoguard.obd.ui.theme.NumberMedium
import com.thermoguard.obd.ui.theme.REFERENCE_DISCLAIMER
import com.thermoguard.obd.ui.theme.TgBackground
import com.thermoguard.obd.ui.theme.TgBlue
import com.thermoguard.obd.ui.theme.TgOrange
import com.thermoguard.obd.ui.theme.TgOutline
import com.thermoguard.obd.ui.theme.TgRed
import com.thermoguard.obd.ui.theme.TgSurface
import com.thermoguard.obd.ui.theme.TgSurfaceHigh
import com.thermoguard.obd.ui.theme.TgTeal
import com.thermoguard.obd.ui.theme.TgText
import com.thermoguard.obd.ui.theme.TgTextSecondary
import com.thermoguard.obd.ui.theme.TgYellow
import com.thermoguard.obd.ui.theme.ThermoGuardLogo
import com.thermoguard.obd.ui.theme.labelEs
import com.thermoguard.obd.ui.theme.severityColor
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

@Composable
fun DashboardScreen(vm: DashboardViewModel, onOpenConnection: () -> Unit, onDrivingMode: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth > maxHeight && maxWidth >= 600.dp
        if (!state.running) {
            EmptyDashboard(onOpenConnection)
        } else if (wide) {
            Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ScrollColumn(Modifier.weight(1f)) { PrimaryBlock(state, settings, vm) }
                ScrollColumn(Modifier.weight(1f)) { SecondaryBlock(state, settings, vm, onDrivingMode) }
            }
        } else {
            ScrollColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                PrimaryBlock(state, settings, vm)
                SecondaryBlock(state, settings, vm, onDrivingMode)
            }
        }
    }
}

@Composable
private fun ScrollColumn(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.verticalScroll(rememberScrollState()).padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp), content = content)

/** (1) cabecera, simulador, alerta, (2-6) indicador, estado, maximo y tendencia. */
@Composable
private fun PrimaryBlock(state: MonitorState, settings: AppSettings, vm: DashboardViewModel) {
    DashHeader(state)
    if (state.simulated) SimBanner(state)
    AlertBanner(state.alert, vm::acknowledge)
    SectionCard {
        ThermalGauge(state.thermal, settings.thermal)
        ThermalSummary(state.thermal)
    }
}

/** (7) metricas, (8) grafica, (9) edad del dato, (10) overlay y acciones. */
@Composable
private fun SecondaryBlock(state: MonitorState, settings: AppSettings, vm: DashboardViewModel, onDrivingMode: () -> Unit) {
    MetricsGrid(state)
    SectionCard("Últimos 5 minutos") { ThermalChart(state.chart, state.now, settings.thermal) }
    DataAge(state.thermal)
    NotificationWarningCard()
    OverlayControls(vm, settings, state.overlayPermissionMissing)
    Button(onDrivingMode, Modifier.fillMaxWidth().height(56.dp)) { Text("Modo conducción", style = MaterialTheme.typography.titleMedium) }
    OutlinedButton(vm::stop, Modifier.fillMaxWidth()) { Text("Detener monitorización") }
}

// ---------- Cabecera y banners ----------

@Composable
private fun DashHeader(state: MonitorState) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        ThermoGuardLogo(size = 32.dp)
        Spacer(Modifier.width(8.dp))
        Text("ThermoGuard", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        val (text, color) = connectionStatus(state)
        StatusChip(text, color)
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
    Surface(color = TgOrange, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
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
    Surface(color = color, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = LabelCaps, color = TgBackground)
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
}

// ---------- Indicador semicircular ----------

private const val G_MIN = 40f
private const val G_MAX = 130f

private fun angleOf(c: Double): Float = 180f + ((c.toFloat().coerceIn(G_MIN, G_MAX) - G_MIN) / (G_MAX - G_MIN)) * 180f

@Composable
private fun ThermalGauge(status: ThermalStatus, cfg: ThermalConfig) {
    val current = status.currentC
    val stale = status.isStale
    val color by animateColorAsState(severityColor(status.state, stale), label = "gaugeColor")
    val sweep by animateFloatAsState(if (current == null) 0f else angleOf(current) - 180f, tween(600), label = "gaugeSweep")
    val measurer = rememberTextMeasurer()
    Box(Modifier.fillMaxWidth().aspectRatio(1.55f), contentAlignment = Alignment.BottomCenter) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = size.width * 0.055f
            val r = minOf(size.width / 2 - stroke, size.height - stroke)
            val c = Offset(size.width / 2, r + stroke)
            val arcTopLeft = Offset(c.x - r, c.y - r)
            val arcSize = Size(2 * r, 2 * r)
            drawArc(TgSurfaceHigh, 180f, 180f, false, arcTopLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            if (current != null) {
                drawArc(color, 180f, sweep, false, arcTopLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            }
            // Zonas en los umbrales configurados, en un arco fino interior.
            val zr = r - stroke * 1.1f
            val zones = listOf(
                G_MIN.toDouble() to cfg.stableFromC to TgBlue,
                cfg.stableFromC to cfg.elevatedFromC to TgTeal,
                cfg.elevatedFromC to cfg.warningFromC to TgYellow,
                cfg.warningFromC to cfg.criticalFromC to TgOrange,
                cfg.criticalFromC to G_MAX.toDouble() to TgRed,
            )
            for ((range, zc) in zones) {
                val a0 = angleOf(range.first)
                val a1 = angleOf(range.second)
                if (a1 > a0) drawArc(zc.copy(alpha = 0.75f), a0, a1 - a0, false, Offset(c.x - zr, c.y - zr), Size(2 * zr, 2 * zr), style = Stroke(stroke * 0.28f))
            }
            for (v in listOf(40, 60, 80, 100, 120, 130)) {
                drawLabel(measurer, v.toString(), polar(c, r - stroke * 2.4f, angleOf(v.toDouble())))
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val numberColor = when {
                current == null -> TgTextSecondary
                stale -> TgTextSecondary.copy(alpha = 0.55f)
                else -> color
            }
            Text(formatTemp(current), style = NumberHuge, color = numberColor)
            Text("°C refrigerante", style = MaterialTheme.typography.labelMedium, color = TgTextSecondary)
        }
    }
}

private fun polar(c: Offset, radius: Float, deg: Float): Offset {
    val rad = Math.toRadians(deg.toDouble())
    return Offset(c.x + radius * cos(rad).toFloat(), c.y + radius * sin(rad).toFloat())
}

private val axisLabelStyle = TextStyle(color = TgTextSecondary, fontSize = 11.sp, fontFeatureSettings = "tnum")

private fun DrawScope.drawLabel(measurer: TextMeasurer, text: String, center: Offset) {
    val layout = measurer.measure(text, axisLabelStyle)
    drawText(layout, topLeft = Offset(center.x - layout.size.width / 2f, center.y - layout.size.height / 2f))
}

@Composable
private fun ThermalSummary(status: ThermalStatus) {
    val stale = status.isStale
    val color by animateColorAsState(severityColor(status.state, stale), label = "stateColor")
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (stale && status.currentC != null) {
            Text("Dato desactualizado (${(status.ageMs ?: 0) / 1000} s)", color = TgYellow, style = MaterialTheme.typography.titleSmall)
        }
        Text(status.state.labelEs(), color = color, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text(REFERENCE_DISCLAIMER, color = TgTextSecondary, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
    }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MetricTile("Máxima de la sesión", formatTemp(status.maxC), "°C", Modifier.weight(1f))
        MetricTile("Tendencia", status.trendCPerMin?.let { "%s %+.1f".format(trendGlyph(it), it) } ?: "--", "°C/min", Modifier.weight(1f),
            sub = if (status.trendCPerMin == null) "Calculando" else null)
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

// ---------- Metricas secundarias ----------

@Composable
private fun MetricsGrid(state: MonitorState) {
    val t = state.telemetry
    val now = state.now
    fun value(m: Metric, fmt: String, maxAge: Long = 5000): String =
        if (t[m]?.availability == Availability.UNSUPPORTED) "No soportado" else t.fresh(m, now, maxAge)?.let { fmt.format(it) } ?: "--"

    // Voltaje ECU (0142) si hay dato fresco; si no, el del adaptador (ATRV) rotulado aparte.
    val ecuV = t.fresh(Metric.ECU_VOLTAGE, now, 15_000)
    val (vLabel, vValue, vSub) = if (ecuV != null) Triple("Voltaje ECU", "%.1f".format(ecuV), null)
    else Triple("Voltaje adaptador", value(Metric.ADAPTER_VOLTAGE, "%.1f", 15_000), "Medido por el ELM327 (ATRV), no por la ECU")

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricTile("RPM", value(Metric.RPM, "%.0f"), "rpm", Modifier.weight(1f))
            MetricTile("Velocidad", value(Metric.SPEED, "%.0f"), "km/h", Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MetricTile(vLabel, vValue, "V", Modifier.weight(1f), sub = vSub)
            MetricTile("Carga motor", value(Metric.ENGINE_LOAD, "%.0f"), "%", Modifier.weight(1f))
        }
    }
}

// ---------- Grafica de 5 minutos ----------

@Composable
private fun ThermalChart(points: List<ChartPoint>, now: Long, cfg: ThermalConfig) {
    val measurer = rememberTextMeasurer()
    if (points.isEmpty()) {
        Text("Sin lecturas en los últimos 5 minutos", color = TgTextSecondary, style = MaterialTheme.typography.bodyMedium)
        return
    }
    Canvas(Modifier.fillMaxWidth().height(180.dp)) {
        val left = 32.dp.toPx()
        val bottom = 20.dp.toPx()
        val top = 8.dp.toPx()
        val right = 8.dp.toPx()
        val w = size.width - left - right
        val h = size.height - top - bottom
        val end = maxOf(now, points.last().t)
        val start = end - 5 * 60_000L
        val visible = points.filter { it.t >= start }
        val lo = floor((minOf(visible.minOfOrNull { it.rawC } ?: cfg.stableFromC, cfg.stableFromC) - 5) / 10) * 10
        val hi = ceil((maxOf(visible.maxOfOrNull { it.rawC } ?: cfg.criticalFromC, cfg.criticalFromC) + 3) / 10) * 10
        fun x(t: Long) = left + w * ((t - start).toFloat() / (end - start))
        fun y(c: Double) = top + h * (1f - ((c - lo) / (hi - lo)).toFloat())

        val step = if (hi - lo > 60) 20 else 10
        var v = lo
        while (v <= hi) {
            drawLine(TgOutline, Offset(left, y(v)), Offset(left + w, y(v)), strokeWidth = 1f)
            drawLabel(measurer, "%.0f".format(v), Offset(left / 2, y(v)))
            v += step
        }
        for (m in 0..5) {
            val label = if (m == 5) "0 min" else "-${5 - m}"
            drawLabel(measurer, label, Offset(x(start + m * 60_000L).coerceIn(left + 12f, left + w - 18f), top + h + bottom / 2))
        }
        val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
        listOf(cfg.elevatedFromC to TgYellow, cfg.warningFromC to TgOrange, cfg.criticalFromC to TgRed).forEach { (c, col) ->
            drawLine(col.copy(alpha = 0.8f), Offset(left, y(c)), Offset(left + w, y(c)), strokeWidth = 1.5.dp.toPx(), pathEffect = dash)
        }

        // Trazo suavizado; un hueco de mas de 10 s corta la linea en vez de inventar datos.
        val path = Path()
        var prev: Offset? = null
        var prevT = 0L
        for (p in visible) {
            val o = Offset(x(p.t), y(p.smoothC))
            val pv = prev
            if (pv == null || p.t - prevT > 10_000) {
                pv?.let { path.lineTo(it.x, it.y) }
                path.moveTo(o.x, o.y)
            } else {
                path.quadraticBezierTo(pv.x, pv.y, (pv.x + o.x) / 2, (pv.y + o.y) / 2)
            }
            prev = o
            prevT = p.t
        }
        prev?.let { path.lineTo(it.x, it.y) }
        drawPath(path, TgText, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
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
    Row(verticalAlignment = Alignment.CenterVertically) {
        Dot(animated)
        Spacer(Modifier.width(8.dp))
        Text(text, color = animated, style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"))
    }
}

// ---------- Overlay ----------

/** Activa o desactiva el indicador flotante; pide el permiso de superposicion si falta. */
@Composable
fun OverlayControls(vm: DashboardViewModel, settings: AppSettings, permissionMissing: Boolean, showLockToggle: Boolean = false) {
    val context = LocalContext.current
    var explain by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (Settings.canDrawOverlays(context)) {
            explain = false
            vm.setOverlayEnabled(true)
        }
    }
    SectionCard("Indicador flotante") {
        Text("Muestra la temperatura encima de otras apps, por ejemplo el navegador.", color = TgTextSecondary, style = MaterialTheme.typography.bodyMedium)
        SwitchRow("Mostrar indicador flotante", settings.overlayEnabled) { on ->
            when {
                !on -> vm.setOverlayEnabled(false)
                Settings.canDrawOverlays(context) -> vm.setOverlayEnabled(true)
                else -> { explain = true }
            }
        }
        if (showLockToggle) {
            SwitchRow("Modo configuración: permite arrastrar", !settings.overlayLocked) { drag ->
                vm.updateOverlay { setOverlayLocked(!drag) }
            }
            Text("Desactívalo al conducir: así el indicador no recibe toques.", color = TgTextSecondary, style = MaterialTheme.typography.bodySmall)
        }
        if (explain || permissionMissing) {
            WarningCard(
                "Falta el permiso de superposición",
                "Android exige autorizar \"Mostrar sobre otras apps\" para ThermoGuard. Se abrirá la pantalla del sistema: activa el permiso y vuelve.",
            ) {
                Button({
                    launcher.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
                }) { Text("Abrir permiso") }
            }
        }
    }
}

// ---------- Estado vacio ----------

@Composable
private fun EmptyDashboard(onOpenConnection: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        ThermoGuardLogo(size = 72.dp)
        Text("Sin monitorización activa", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text(
            "Conecta el adaptador ELM327 o inicia el modo simulador desde Conexión.",
            color = TgTextSecondary, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge,
        )
        Button(onOpenConnection, Modifier.fillMaxWidth().height(56.dp)) { Text("Ir a Conexión", style = MaterialTheme.typography.titleMedium) }
        Text(
            "ThermoGuard es un monitor complementario: no reemplaza el indicador del tablero ni certifica que el vehículo sea seguro.",
            color = TgTextSecondary, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall,
        )
    }
}

// ---------- Componentes compartidos ----------

@Composable
fun SectionCard(title: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(color = TgSurface, shape = RoundedCornerShape(16.dp), modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (title != null) Text(title.uppercase(), style = LabelCaps, color = TgTextSecondary)
            content()
        }
    }
}

@Composable
fun WarningCard(title: String, body: String, color: Color = TgYellow, action: (@Composable () -> Unit)? = null) {
    Surface(
        color = color.copy(alpha = 0.12f), shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, color.copy(alpha = 0.6f)), modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = color, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(body, color = TgText, style = MaterialTheme.typography.bodyMedium)
            action?.invoke()
        }
    }
}

@Composable
fun StatusChip(text: String, color: Color) {
    val animated by animateColorAsState(color, label = "chipColor")
    Surface(color = animated.copy(alpha = 0.14f), shape = RoundedCornerShape(50), border = BorderStroke(1.dp, animated.copy(alpha = 0.5f))) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Dot(animated)
            Spacer(Modifier.width(6.dp))
            Text(text, color = animated, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

@Composable
fun MetricTile(label: String, value: String, unit: String, modifier: Modifier = Modifier, sub: String? = null) {
    Surface(color = TgSurface, shape = RoundedCornerShape(12.dp), modifier = modifier) {
        Column(Modifier.padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = TgTextSecondary, maxLines = 1)
            Spacer(Modifier.height(4.dp))
            val numeric = value != "--" && value != "No soportado"
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    value,
                    style = if (numeric) NumberLarge else NumberMedium,
                    color = if (numeric) TgText else TgTextSecondary,
                    maxLines = 1,
                )
                if (numeric) {
                    Spacer(Modifier.width(4.dp))
                    Text(unit, style = MaterialTheme.typography.labelMedium, color = TgTextSecondary, modifier = Modifier.padding(bottom = 4.dp))
                }
            }
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = TgTextSecondary)
        }
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Switch, onValueChange = onChange).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
fun Dot(color: Color, size: Int = 8) = Box(Modifier.size(size.dp).background(color, CircleShape))

@Composable
fun SecondaryText(text: String) = Text(text, color = TgTextSecondary, style = MaterialTheme.typography.bodyMedium)
