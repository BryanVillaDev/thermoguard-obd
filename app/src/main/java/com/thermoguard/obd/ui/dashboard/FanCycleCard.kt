package com.thermoguard.obd.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thermoguard.obd.core.alerts.AlertMessages
import com.thermoguard.obd.core.thermal.FanCycleStatus
import kotlin.math.roundToInt

// Colores propios: no depende de ui/theme.
private val CardBg = Color(0xFF121418)
private val TextMain = Color(0xFFF8FAFC)
private val TextDim = Color(0xFF8A9099)
private val Red = Color(0xFFB3122E)

/** Ciclos del electroventilador inferidos por la temperatura del refrigerante. */
@Composable
fun FanCycleCard(status: FanCycleStatus, simulated: Boolean, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .fillMaxWidth()
            .background(CardBg, shape)
            .then(if (status.suspectedFanMiss) Modifier.border(2.dp, Red, shape) else Modifier)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            (if (simulated) "[SIMULADOR] " else "") + "Ciclos del electroventilador (inferidos)",
            color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.semantics { heading() },
        )

        if (status.suspectedFanMiss) {
            Text(
                AlertMessages.FAN_MISSED,
                color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.fillMaxWidth().background(Red, RoundedCornerShape(10.dp)).padding(12.dp),
            )
        }

        val last = status.lastCycle
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Item("Ciclos en la sesión", status.cycles.toString())
            Item("Último pico / valle", last?.let { "${it.peakC.roundToInt()} / ${it.troughC.roundToInt()} °C" } ?: "--")
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Item(
                if (status.baselineLearned) "Encendido habitual (aprendido)" else "Encendido supuesto (por defecto)",
                "${status.baselineC.roundToInt()} °C",
            )
            Item("Desde la última bajada", status.secondsSinceLastDrop?.let(::duration) ?: "--")
        }
        Text(status.text, color = TextDim, fontSize = 13.sp)
        Text(
            "Se infiere por la temperatura; OBD-II genérico no informa el estado real del ventilador.",
            color = TextDim, fontSize = 11.sp,
        )
    }
}

@Composable
private fun Item(label: String, value: String) {
    Column {
        Text(label, color = TextDim, fontSize = 12.sp)
        Text(value, color = TextMain, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
    }
}

private fun duration(sec: Long): String = if (sec < 60) "$sec s" else "${sec / 60} min ${sec % 60} s"
