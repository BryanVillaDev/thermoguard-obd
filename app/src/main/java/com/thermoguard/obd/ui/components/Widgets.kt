package com.thermoguard.obd.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thermoguard.obd.ui.theme.LabelCaps
import com.thermoguard.obd.ui.theme.LineIcon
import com.thermoguard.obd.ui.theme.TgBackground
import com.thermoguard.obd.ui.theme.TgIcon
import com.thermoguard.obd.ui.theme.TgOrange
import com.thermoguard.obd.ui.theme.TgOutline
import com.thermoguard.obd.ui.theme.TgSilver
import com.thermoguard.obd.ui.theme.TgSurfaceHigh
import com.thermoguard.obd.ui.theme.TgText
import com.thermoguard.obd.ui.theme.TgTextSecondary

/** Titulo grande y ligero de las pantallas de configuracion. */
@Composable
fun ScreenTitle(title: String, subtitle: String? = null, trailing: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp, start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineMedium, color = TgText)
            if (subtitle != null) Text(subtitle.uppercase(), style = LabelCaps, color = TgTextSecondary)
        }
        trailing?.invoke()
    }
}

/** Distintivo naranja del simulador: debe ser imposible de pasar por alto. */
@Composable
fun SimTag(modifier: Modifier = Modifier, text: String = "SIMULADOR") {
    Text(
        text,
        color = TgBackground, fontWeight = FontWeight.Bold, fontSize = 12.sp, letterSpacing = 1.2.sp,
        modifier = modifier.background(TgOrange, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

/** Fila de ajuste: titulo, valor secundario y chevron. */
@Composable
fun NavRow(title: String, value: String? = null, icon: TgIcon? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            LineIcon(icon, color = TgSilver, size = 22.dp)
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = TgText)
            if (value != null) Text(value, style = MaterialTheme.typography.bodySmall, color = TgTextSecondary)
        }
        LineIcon(TgIcon.CHEVRON, color = TgTextSecondary, size = 20.dp)
    }
}

@Composable
fun RowDivider() = HorizontalDivider(thickness = 1.dp, color = TgOutline.copy(alpha = 0.6f))

/** Control segmentado tipo pildora. [accent] rellena la opcion elegida. */
@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, accent: Color = TgSilver) {
    Row(modifier.fillMaxWidth().background(TgSurfaceHigh, RoundedCornerShape(50)).padding(4.dp)) {
        options.forEachIndexed { i, label ->
            val on = i == selected
            val bg by animateColorAsState(if (on) accent else Color.Transparent, tween(220), label = "seg")
            Box(
                Modifier.weight(1f).height(44.dp).background(bg, RoundedCornerShape(50))
                    .clickable(role = Role.RadioButton) { onSelect(i) },
                contentAlignment = Alignment.Center,
            ) {
                Text(label, color = if (on) TgBackground else TgTextSecondary, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center, maxLines = 1)
            }
        }
    }
}
