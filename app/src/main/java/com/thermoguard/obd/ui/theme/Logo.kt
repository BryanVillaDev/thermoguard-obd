package com.thermoguard.obd.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Escudo plateado con termometro carmesi, mismo trazo que el icono del lanzador. */
@Composable
fun ThermoGuardLogo(modifier: Modifier = Modifier, size: Dp = 32.dp, color: Color = TgSilver, accent: Color = TgCrimsonBright) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val shield = Path().apply {
            moveTo(w * 0.5f, h * 0.06f)
            lineTo(w * 0.88f, h * 0.2f)
            lineTo(w * 0.88f, h * 0.48f)
            cubicTo(w * 0.88f, h * 0.72f, w * 0.7f, h * 0.86f, w * 0.5f, h * 0.95f)
            cubicTo(w * 0.3f, h * 0.86f, w * 0.12f, h * 0.72f, w * 0.12f, h * 0.48f)
            lineTo(w * 0.12f, h * 0.2f)
            close()
        }
        drawPath(shield, color, style = Stroke(w * 0.055f, join = StrokeJoin.Round))
        val cx = w * 0.46f
        drawLine(accent, Offset(cx, h * 0.28f), Offset(cx, h * 0.62f), strokeWidth = w * 0.08f, cap = StrokeCap.Round)
        drawCircle(accent, radius = w * 0.09f, center = Offset(cx, h * 0.68f))
        for (i in 0..2) {
            val y = h * (0.32f + i * 0.09f)
            drawLine(color, Offset(cx + w * 0.11f, y), Offset(cx + w * 0.2f, y), strokeWidth = w * 0.035f, cap = StrokeCap.Round)
        }
    }
}
