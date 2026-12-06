package com.thermoguard.obd.ui.dashboard

import android.provider.Settings
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.thermoguard.obd.core.fan.AcLook
import com.thermoguard.obd.core.fan.FanDemand
import com.thermoguard.obd.core.fan.FanLook
import com.thermoguard.obd.data.repository.MonitorState
import com.thermoguard.obd.ui.theme.LabelCaps
import com.thermoguard.obd.ui.theme.LineIcon
import com.thermoguard.obd.ui.theme.NumberLarge
import com.thermoguard.obd.ui.theme.TgBackground
import com.thermoguard.obd.ui.theme.TgBlue
import com.thermoguard.obd.ui.theme.TgIcon
import com.thermoguard.obd.ui.theme.TgOrange
import com.thermoguard.obd.ui.theme.TgTeal
import com.thermoguard.obd.ui.theme.TgText
import com.thermoguard.obd.ui.theme.TgTextDim
import com.thermoguard.obd.ui.theme.TgTextSecondary
import com.thermoguard.obd.ui.theme.TgYellow
import com.thermoguard.obd.ui.theme.glass
import kotlin.math.roundToInt

/** Color del ventilador por estado: turquesa con demanda, amarillo desactualizado, gris en el resto. */
fun fanColor(look: FanLook): Color = when (look) {
    FanLook.ACTIVE -> TgTeal
    FanLook.STALE -> TgYellow
    FanLook.IDLE -> TgTextSecondary
    FanLook.UNKNOWN, FanLook.NO_READING -> TgTextDim
}

/** Animacion reducida del sistema (escala de duracion de animadores en 0): sin giro, solo el numero. */
@Composable
fun rememberReducedMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember(resolver) { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
}

private fun duration(ms: Long): String {
    val s = ms / 1000
    return if (s < 60) "$s s" else "${s / 60} min ${s % 60} s"
}

/**
 * Tarjeta compacta bajo el instrumento principal: demanda de la PCM al electroventilador (DID 03B9) y compresor
 * del A/C (099B). Experimental: es la orden de la PCM, no las RPM del ventilador, y nunca decide alertas.
 */
@Composable
fun FanDemandCard(state: MonitorState) {
    val e = state.experimental
    val view = FanDemand.view(e, state.now, state.ecuOnline)
    val ac = FanDemand.ac(e, state.now, state.ecuOnline)
    val color = fanColor(view.look)
    val main = when (view.look) {
        FanLook.UNKNOWN, FanLook.NO_READING -> view.look.label
        else -> view.valueText
    }
    val description = buildString {
        append("Demanda de la PCM al electroventilador: ")
        append(if (view.look == FanLook.UNKNOWN || view.look == FanLook.NO_READING) view.look.label else "${view.valueText}, ${view.look.label}")
        if (view.outOfRange) append(", fuera de rango, requiere validación")
        append(". Experimental, no son las RPM del ventilador. ").append(ac.label).append('.')
    }
    Column(
        Modifier.fillMaxWidth().glass().padding(16.dp).semantics(mergeDescendants = true) { contentDescription = description },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FanGlyph(view.spin, color, dashed = view.look == FanLook.UNKNOWN || view.look == FanLook.NO_READING, size = 72.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("DEMANDA PCM · ELECTROVENTILADOR", style = LabelCaps, color = TgTextSecondary, maxLines = 1)
                Text(main, style = if (main == view.valueText) NumberLarge else MaterialTheme.typography.titleMedium, color = color)
                if (view.outOfRange) Text("fuera de rango, requiere validación", color = TgOrange, style = MaterialTheme.typography.bodySmall)
                if (view.look == FanLook.STALE) {
                    val age = e.fanAt?.let { (state.now - it) / 1000 } ?: 0
                    Text("Dato desactualizado ($age s)", color = TgYellow, style = MaterialTheme.typography.bodySmall)
                }
                Text("Orden de la PCM, no RPM del ventilador", color = TgTextSecondary, style = MaterialTheme.typography.bodySmall)
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "EXPERIMENTAL", color = TgBackground, fontWeight = FontWeight.Bold, fontSize = 10.sp, letterSpacing = 1.sp,
                    modifier = Modifier.background(TgOrange, RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 3.dp),
                )
                AcChip(ac)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Activo ${duration(e.fanActiveMs)}", color = TgTextSecondary, style = MaterialTheme.typography.bodySmall)
            Text("Máx ${e.fanMaxPct?.roundToInt()?.let { "$it %" } ?: "--"}", color = TgTextSecondary, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Copo de nieve con el estado del compresor (segun OBDb, 099B es "A/C compressor, state", no la solicitud). */
@Composable
private fun AcChip(ac: AcLook) {
    val color = if (ac == AcLook.ON) TgBlue else TgTextSecondary
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (ac == AcLook.UNKNOWN) Text("?", color = TgTextSecondary, style = MaterialTheme.typography.titleSmall)
        else LineIcon(TgIcon.SNOW, color = color, size = 16.dp)
        Spacer(Modifier.width(4.dp))
        Text(ac.label, color = color, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

/**
 * Ventilador de 5 aspas en Canvas. [spin] 0..1 de la velocidad maxima (ya limitado a 100 %). Solo pide frames
 * mientras gira y la pantalla esta visible; con 0, o con animacion reducida, no hay frames.
 */
@Composable
fun FanGlyph(spin: Float, color: Color, dashed: Boolean, size: Dp, modifier: Modifier = Modifier) {
    val reduced = rememberReducedMotion()
    val speed by animateFloatAsState(if (reduced) 0f else spin, tween(600), label = "fanSpeed")
    val currentSpeed by rememberUpdatedState(speed)
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val visible = lifecycle.isAtLeast(Lifecycle.State.STARTED)
    var angle by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(speed > 0f && visible) {
        if (!(currentSpeed > 0f && visible)) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            withFrameNanos { t ->
                angle = (angle + currentSpeed * MAX_DEG_PER_SEC * (t - last) / 1_000_000_000f) % 360f
                last = t
            }
        }
    }
    Canvas(modifier.size(size)) {
        val ring = 1.5.dp.toPx()
        drawCircle(
            color.copy(alpha = if (dashed) 0.8f else 0.6f), radius = this.size.minDimension / 2 - ring,
            style = Stroke(ring, pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())) else null),
        )
        rotate(angle) { drawBlades(color) }
    }
}

private fun DrawScope.drawBlades(color: Color) {
    val r = size.minDimension / 2
    val c = Offset(size.width / 2, size.height / 2)
    for (i in 0 until 5) {
        rotate(i * 72f, c) {
            val blade = Path().apply {
                moveTo(c.x, c.y - r * 0.16f)
                cubicTo(c.x - r * 0.34f, c.y - r * 0.30f, c.x - r * 0.26f, c.y - r * 0.70f, c.x + r * 0.02f, c.y - r * 0.74f)
                cubicTo(c.x + r * 0.20f, c.y - r * 0.60f, c.x + r * 0.16f, c.y - r * 0.30f, c.x + r * 0.08f, c.y - r * 0.14f)
                close()
            }
            drawPath(blade, color.copy(alpha = 0.85f))
        }
    }
    drawCircle(color, r * 0.16f, c)
    drawCircle(TgText.copy(alpha = 0.15f), r * 0.07f, c)
}

/** Velocidad maxima (100 % de demanda): dos vueltas por segundo. */
private const val MAX_DEG_PER_SEC = 720f
