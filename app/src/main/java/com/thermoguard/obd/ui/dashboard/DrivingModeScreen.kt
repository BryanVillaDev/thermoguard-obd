package com.thermoguard.obd.ui.dashboard

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thermoguard.obd.core.thermal.ThermalState
import com.thermoguard.obd.data.repository.MonitorState
import com.thermoguard.obd.ui.theme.NumberHuge
import com.thermoguard.obd.ui.theme.TgBackground
import com.thermoguard.obd.ui.theme.TgOrange
import com.thermoguard.obd.ui.theme.TgRed
import com.thermoguard.obd.ui.theme.TgText
import com.thermoguard.obd.ui.theme.TgTextSecondary
import com.thermoguard.obd.ui.theme.TgYellow
import com.thermoguard.obd.ui.theme.labelEs
import com.thermoguard.obd.ui.theme.severityColor

/** Pantalla minima para mirar de reojo: no requiere interaccion mientras se conduce. */
@Composable
fun DrivingModeScreen(state: MonitorState, onExit: () -> Unit) {
    val status = state.thermal
    val stale = status.isStale
    val critical = status.state == ThermalState.CRITICAL
    val sev = severityColor(status.state, stale)
    val bg by animateColorAsState(if (critical) TgRed else sev.copy(alpha = 0.15f).compositeOver(TgBackground), label = "drivingBg")
    val fg = if (critical) TgBackground else TgText
    val (linkText, linkColor) = connectionStatus(state)

    BoxWithConstraints(Modifier.fillMaxSize().background(bg).windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp)) {
        val numberSize = (minOf(maxWidth.value * 0.42f, maxHeight.value * 0.38f)).coerceAtLeast(64f).sp
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Dot(if (critical) TgBackground else linkColor, size = 14)
                Spacer(Modifier.width(8.dp))
                Text(linkText, color = fg, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1)
                if (state.simulated) {
                    Surface(color = TgOrange, shape = RoundedCornerShape(8.dp)) {
                        Text("SIM", color = TgBackground, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                    }
                }
            }
            Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        formatTemp(status.currentC),
                        style = NumberHuge.copy(fontSize = numberSize, lineHeight = numberSize),
                        color = when {
                            critical -> fg
                            status.currentC == null || stale -> TgTextSecondary
                            else -> sev
                        },
                    )
                    Text(trendGlyph(status.trendCPerMin), color = fg, fontSize = (numberSize.value * 0.3f).sp)
                }
                Text("°C", color = if (critical) fg else TgTextSecondary, style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(8.dp))
                Text(status.state.labelEs(), color = if (critical) fg else sev, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                if (stale && status.currentC != null) {
                    Text("Dato desactualizado (${(status.ageMs ?: 0) / 1000} s)", color = if (critical) fg else TgYellow, style = MaterialTheme.typography.titleLarge)
                }
            }
            Button(
                onExit, Modifier.fillMaxWidth().height(72.dp),
                colors = ButtonDefaults.buttonColors(containerColor = if (critical) TgBackground else MaterialTheme.colorScheme.surfaceVariant, contentColor = TgText),
            ) { Text("Salir del modo conducción", style = MaterialTheme.typography.titleLarge) }
        }
    }
}
