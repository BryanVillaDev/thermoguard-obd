package com.thermoguard.obd.ui.dashboard

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.thermoguard.obd.core.thermal.ThermalConfig
import com.thermoguard.obd.core.thermal.ThermalState
import com.thermoguard.obd.data.repository.MonitorState
import com.thermoguard.obd.ui.components.ClusterGauge
import com.thermoguard.obd.ui.components.SimTag
import com.thermoguard.obd.ui.components.criticalPulse
import com.thermoguard.obd.ui.theme.LineIcon
import com.thermoguard.obd.ui.theme.TgBackground
import com.thermoguard.obd.ui.theme.TgIcon
import com.thermoguard.obd.ui.theme.TgRed
import com.thermoguard.obd.ui.theme.TgSurfaceHigh
import com.thermoguard.obd.ui.theme.TgText
import com.thermoguard.obd.ui.theme.TgYellow
import com.thermoguard.obd.ui.theme.labelEs
import com.thermoguard.obd.ui.theme.severityColor

/** Pantalla minima para mirar de reojo: no requiere interaccion mientras se conduce. */
@Composable
fun DrivingModeScreen(state: MonitorState, cfg: ThermalConfig = ThermalConfig(), onExit: () -> Unit) {
    val status = state.thermal
    val stale = status.isStale
    val critical = status.state == ThermalState.CRITICAL
    val sev = severityColor(status.state, stale)
    // Critico: todo el lienzo se tine de rojo con un pulso lento; si no, negro con un halo del color de gravedad.
    val pulse = criticalPulse(critical)
    val animatedTint by animateColorAsState(if (critical) TgRed else sev, tween(350), label = "drivingTint")
    val tint = if (stale && !critical) sev else animatedTint
    val fg = TgText
    val (linkText, linkColor) = connectionStatus(state)

    BoxWithConstraints(
        Modifier.fillMaxSize().background(TgBackground).drawBehind {
            if (critical) {
                drawRect(TgRed.copy(alpha = 0.72f + 0.2f * pulse))
            } else {
                drawRect(Brush.radialGradient(listOf(tint.copy(alpha = 0.16f), Color.Transparent), center = Offset(size.width / 2, size.height * 0.42f), radius = maxOf(size.width, size.height) * 0.6f))
            }
        }.windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp),
    ) {
        val wide = maxWidth > maxHeight
        val top: @Composable () -> Unit = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Dot(if (critical) fg else linkColor, size = 12)
                Spacer(Modifier.width(10.dp))
                Text(linkText, color = fg, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1)
                if (state.simulated) SimTag(text = "SIM")
            }
        }
        val info: @Composable ColumnScope.() -> Unit = {
            Text(status.state.labelEs(), color = if (critical) fg else sev, style = MaterialTheme.typography.headlineLarge, fontWeight = if (critical) FontWeight.SemiBold else FontWeight.Normal, textAlign = TextAlign.Center)
            if (stale && status.currentC != null) {
                Text("Dato desactualizado (${(status.ageMs ?: 0) / 1000} s)", color = if (critical) fg else TgYellow, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            }
            Trend(status.trendCPerMin, fg)
        }
        val exit: @Composable (Modifier) -> Unit = { m ->
            Button(
                onExit, m.height(72.dp),
                colors = ButtonDefaults.buttonColors(containerColor = if (critical) TgBackground else TgSurfaceHigh, contentColor = TgText),
            ) { Text("Salir del modo conducción", style = MaterialTheme.typography.titleLarge) }
        }
        // El tamano del instrumento sale del espacio libre; en critico se dibuja en blanco sobre rojo.
        if (wide) {
            Column(Modifier.fillMaxSize()) {
                top()
                Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    ClusterGauge(status, cfg, Modifier.fillMaxHeight().padding(vertical = 8.dp), inverted = critical)
                    Column(Modifier.weight(1f).padding(start = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
                        info()
                        Spacer(Modifier.height(8.dp))
                        exit(Modifier.fillMaxWidth())
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                top()
                Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)) {
                    ClusterGauge(status, cfg, Modifier.fillMaxWidth().padding(horizontal = 4.dp), inverted = critical)
                    info()
                }
                exit(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun Trend(t: Double?, color: Color) {
    if (t == null) return
    val deg = when {
        t > 0.3 -> -90f
        t < -0.3 -> 90f
        else -> 0f
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        LineIcon(TgIcon.CHEVRON, Modifier.rotate(deg), color = color, size = 32.dp)
        Spacer(Modifier.width(6.dp))
        Text("%+.1f °C/min".format(t), color = color, style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"))
    }
}
