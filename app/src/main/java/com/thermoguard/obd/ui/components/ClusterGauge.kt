package com.thermoguard.obd.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thermoguard.obd.core.thermal.ThermalConfig
import com.thermoguard.obd.core.thermal.ThermalState
import com.thermoguard.obd.core.thermal.ThermalStatus
import com.thermoguard.obd.ui.theme.LabelCaps
import com.thermoguard.obd.ui.theme.NumberHuge
import com.thermoguard.obd.ui.theme.TgBackground
import com.thermoguard.obd.ui.theme.TgBlue
import com.thermoguard.obd.ui.theme.TgOrange
import com.thermoguard.obd.ui.theme.TgRed
import com.thermoguard.obd.ui.theme.TgTeal
import com.thermoguard.obd.ui.theme.TgText
import com.thermoguard.obd.ui.theme.TgTextDim
import com.thermoguard.obd.ui.theme.TgTextSecondary
import com.thermoguard.obd.ui.theme.TgYellow
import com.thermoguard.obd.ui.theme.severityColor
import kotlin.math.cos
import kotlin.math.sin

private const val G_MIN = 40f
private const val G_MAX = 130f
private const val START = 135f
private const val SWEEP = 270f

private fun angleOf(c: Float): Float = START + ((c.coerceIn(G_MIN, G_MAX) - G_MIN) / (G_MAX - G_MIN)) * SWEEP

private fun polar(c: Offset, r: Float, deg: Float): Offset {
    val rad = Math.toRadians(deg.toDouble())
    return Offset(c.x + r * cos(rad).toFloat(), c.y + r * sin(rad).toFloat())
}

/** Pulso lento solo en estado critico; fuera de el no hay animacion infinita corriendo. */
@Composable
fun criticalPulse(active: Boolean): Float {
    if (!active) return 1f
    val t = rememberInfiniteTransition(label = "pulse")
    val v by t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(1100), RepeatMode.Reverse), label = "pulseAlpha")
    return v
}

/**
 * Anillo de instrumento analogico: marcas cada 2 °C, mayores cada 10 °C, arco de progreso con halo
 * en el color de gravedad, banda fina de umbrales y aguja con cubo central. Con dato viejo o sin
 * sensor todo pasa a gris neutro (severityColor); sin lectura no hay arco ni aguja.
 * [inverted]: sobre fondo rojo de alerta critica, todo en blanco.
 */
@Composable
fun ClusterGauge(
    status: ThermalStatus,
    cfg: ThermalConfig,
    modifier: Modifier = Modifier,
    caption: String = "REFRIGERANTE",
    inverted: Boolean = false,
) {
    val current = status.currentC
    val stale = status.isStale
    val critical = status.state == ThermalState.CRITICAL && !stale
    val sev = severityColor(status.state, stale)
    val animated by animateColorAsState(if (inverted) TgText else sev, tween(300), label = "gaugeColor")
    // Al quedar viejo el dato, el gris entra sin transicion: nunca un instante de verde con dato viejo.
    val color = if (!inverted && (stale || current == null)) sev else animated
    val value by animateFloatAsState(current?.toFloat() ?: G_MIN, spring(dampingRatio = 0.8f, stiffness = 70f), label = "needle")
    val pulse = criticalPulse(critical && !inverted)
    val numberColor = when {
        inverted -> TgText
        current == null -> TgTextSecondary
        stale -> TgTextSecondary.copy(alpha = 0.6f)
        status.state == ThermalState.STABLE || status.state == ThermalState.WARMING_UP -> TgText
        else -> sev
    }
    val measurer = rememberTextMeasurer()

    // El arco de 270 grados deja libre el ultimo octavo inferior: se recorta del alto informado.
    BoxWithConstraints(
        modifier.layout { m, c ->
            val p = m.measure(c)
            layout(p.width, (p.height * 0.88f).toInt()) { p.place(0, 0) }
        }.aspectRatio(1f),
        contentAlignment = Alignment.Center,
    ) {
        val side = minOf(maxWidth, maxHeight)
        val density = LocalDensity.current
        val small = side < 220.dp
        val labelSize = with(density) { (side * 0.045f).toSp() }.value.coerceIn(9f, 15f).sp
        val majors = remember(small) { if (small) (40..130 step 20).toList() + 130 else (40..130 step 10).toList() }
        val labelStyle = TextStyle(fontSize = labelSize, fontWeight = FontWeight.Light, fontFeatureSettings = "tnum", color = if (inverted) TgText.copy(alpha = 0.8f) else TgTextSecondary)
        val layouts = remember(labelSize, inverted, majors) { majors.map { measurer.measure(it.toString(), labelStyle) } }

        Canvas(Modifier.fillMaxSize()) {
            val dp = density.density
            val r = size.minDimension / 2f - 10f * dp
            val c = Offset(size.width / 2f, size.height / 2f)
            fun arcAt(radius: Float, start: Float, sweep: Float, col: Color, width: Float, cap: StrokeCap = StrokeCap.Round) =
                drawArc(col, start, sweep, false, Offset(c.x - radius, c.y - radius), Size(2 * radius, 2 * radius), style = Stroke(width, cap = cap))

            val rArc = r * 0.96f
            val track = if (inverted) TgText.copy(alpha = 0.25f) else Color(0xFF1E2228)
            arcAt(rArc, START, SWEEP, track, 3f * dp)

            // Banda fina de umbrales configurados.
            val rBand = r * 0.895f
            val zones = listOf(
                G_MIN.toDouble() to cfg.stableFromC to TgBlue,
                cfg.stableFromC to cfg.elevatedFromC to TgTeal,
                cfg.elevatedFromC to cfg.warningFromC to TgYellow,
                cfg.warningFromC to cfg.criticalFromC to TgOrange,
                cfg.criticalFromC to G_MAX.toDouble() to TgRed,
            )
            for ((range, zc) in zones) {
                val a0 = angleOf(range.first.toFloat())
                val a1 = angleOf(range.second.toFloat())
                if (a1 > a0) arcAt(rBand, a0 + 0.6f, a1 - a0 - 1.2f, if (inverted) TgText.copy(alpha = 0.5f) else zc.copy(alpha = 0.55f), 2.5f * dp, StrokeCap.Butt)
            }

            // Marcas: menores cada 2 °C, mayores cada 10 °C.
            val tickOuter = r * 0.85f
            var t = G_MIN.toInt()
            while (t <= G_MAX.toInt()) {
                val major = t % 10 == 0
                val a = angleOf(t.toFloat())
                val inner = if (major) r * 0.765f else r * 0.81f
                val tc = when {
                    inverted -> TgText.copy(alpha = if (major) 0.9f else 0.5f)
                    major -> Color(0xFFB9BEC6)
                    else -> TgTextDim
                }
                drawLine(tc, polar(c, tickOuter, a), polar(c, inner, a), strokeWidth = (if (major) 1.6f else 1f) * dp, cap = StrokeCap.Round)
                t += 2
            }
            majors.forEachIndexed { i, v ->
                val l = layouts[i]
                val pos = polar(c, r * 0.665f, angleOf(v.toFloat()))
                drawText(l, topLeft = Offset(pos.x - l.size.width / 2f, pos.y - l.size.height / 2f))
            }

            if (current != null) {
                val sweep = angleOf(value) - START
                // Halo: trazos anchos translucidos debajo del arco fino.
                arcAt(rArc, START, sweep, color.copy(alpha = 0.06f * pulse), 20f * dp)
                arcAt(rArc, START, sweep, color.copy(alpha = 0.14f * pulse), 10f * dp)
                arcAt(rArc, START, sweep, color, 3f * dp)

                // La aguja nace en el borde del cubo para no cruzar la cifra.
                val a = angleOf(value)
                val from = polar(c, r * 0.52f, a)
                drawLine(color.copy(alpha = 0.18f), from, polar(c, r * 0.98f, a), strokeWidth = 7f * dp, cap = StrokeCap.Round)
                drawLine(color, from, polar(c, r * 0.98f, a), strokeWidth = 2.2f * dp, cap = StrokeCap.Round)
            }

            // Cubo central oscuro: tapa el pivote de la aguja y sostiene la cifra.
            val hub = r * 0.52f
            if (!inverted) {
                drawCircle(Brush.radialGradient(listOf(Color(0xFF15181D), TgBackground), center = c, radius = hub), hub, c)
                drawCircle(Color(0xFF2A2F36), hub, c, style = Stroke(1f * dp))
            } else {
                drawCircle(TgBackground.copy(alpha = 0.25f), hub, c)
                drawCircle(TgText.copy(alpha = 0.5f), hub, c, style = Stroke(1f * dp))
            }
        }

        val numberSize = with(density) { (side * 0.25f).toSp() }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    current?.let { "%.0f".format(it) } ?: "--",
                    style = NumberHuge.copy(fontSize = numberSize, lineHeight = numberSize, letterSpacing = (-1).sp, fontWeight = if (inverted) FontWeight.Light else FontWeight.Thin),
                    color = numberColor,
                    maxLines = 1,
                )
                Text("°C", style = LabelCaps.copy(fontSize = (numberSize.value * 0.16f).coerceAtLeast(10f).sp), color = if (inverted) TgText else TgTextSecondary, modifier = Modifier.padding(top = (side * 0.04f)))
            }
            Text(caption, style = LabelCaps.copy(fontSize = (numberSize.value * 0.12f).coerceIn(8f, 12f).sp), color = if (inverted) TgText.copy(alpha = 0.85f) else TgTextSecondary)
        }
    }
}
