package com.thermoguard.obd.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape

val PanelShape = RoundedCornerShape(24.dp)

/** Lienzo negro con una vineta radial muy suave, como la pantalla de cabina. */
fun Modifier.tgCanvas(): Modifier = background(TgBackground).drawBehind {
    drawRect(
        Brush.radialGradient(
            listOf(Color(0xFF14171C), TgBackground),
            center = Offset(size.width * 0.5f, size.height * 0.28f),
            radius = maxOf(size.width, size.height) * 0.75f,
        ),
    )
}

/**
 * Panel de "vidrio" oscuro: degradado vertical y un filo superior claro de 1 dp, como metal cepillado.
 * [tint] mezcla un color encima (avisos), sin bordes pesados.
 */
fun Modifier.glass(shape: Shape = PanelShape, tint: Color? = null): Modifier = this
    .clip(shape)
    .background(Brush.verticalGradient(listOf(TgSurface, TgSurfaceLow)))
    .then(if (tint != null) Modifier.background(tint) else Modifier)
    .border(1.dp, Brush.verticalGradient(0f to TgHairline, 0.35f to Color.Transparent), shape)

/** Iconos de linea fina dibujados a mano, en una reticula de 24 unidades. */
enum class TgIcon { GAUGE, LINK, HISTORY, DIAG, SETTINGS, THERMO, PEAK, TREND, RPM, SPEED, VOLT, LOAD, CHEVRON, BACK, SIGNAL, DRIVE, STOP, PLAY, CHECK, FAN, BOLT, SNOW, FILE }

@Composable
fun LineIcon(icon: TgIcon, modifier: Modifier = Modifier, color: Color = TgText, size: Dp = 24.dp) {
    Canvas(modifier.size(size)) { drawLineIcon(icon, color) }
}

fun DrawScope.drawLineIcon(icon: TgIcon, color: Color) {
    val u = size.minDimension / 24f
    val stroke = Stroke(1.6f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun p(x: Float, y: Float) = Offset(x * u, y * u)
    fun line(vararg pts: Float) {
        val path = Path().apply {
            moveTo(pts[0] * u, pts[1] * u)
            var i = 2
            while (i < pts.size) { lineTo(pts[i] * u, pts[i + 1] * u); i += 2 }
        }
        drawPath(path, color, style = stroke)
    }
    fun circle(x: Float, y: Float, r: Float) = drawCircle(color, r * u, p(x, y), style = stroke)
    fun arc(x: Float, y: Float, r: Float, start: Float, sweep: Float) =
        drawArc(color, start, sweep, false, p(x - r, y - r), Size(2 * r * u, 2 * r * u), style = stroke)

    when (icon) {
        TgIcon.GAUGE -> {
            arc(12f, 13.5f, 8.5f, 150f, 240f)
            line(12f, 13.5f, 16.5f, 9f)
            drawCircle(color, 1.6f * u, p(12f, 13.5f))
        }
        TgIcon.RPM -> {
            arc(12f, 13f, 8f, 135f, 270f)
            for (a in listOf(135f, 202f, 270f, 337f, 45f)) {
                val r = Math.toRadians(a.toDouble())
                line(12f + 6f * kotlin.math.cos(r).toFloat(), 13f + 6f * kotlin.math.sin(r).toFloat(), 12f + 7.6f * kotlin.math.cos(r).toFloat(), 13f + 7.6f * kotlin.math.sin(r).toFloat())
            }
            line(12f, 13f, 8.5f, 9.5f)
        }
        TgIcon.LINK -> line(7f, 8f, 17f, 16f, 12f, 20f, 12f, 4f, 17f, 8f, 7f, 16f)
        TgIcon.HISTORY -> {
            arc(12f, 12f, 8.5f, -60f, 300f)
            line(17.5f, 3.6f, 16.3f, 5.5f, 18.5f, 6.4f)
            line(12f, 7.5f, 12f, 12f, 15f, 14f)
        }
        TgIcon.DIAG -> line(3f, 12.5f, 7.5f, 12.5f, 10f, 6f, 14f, 18.5f, 16.5f, 12.5f, 21f, 12.5f)
        TgIcon.SETTINGS -> {
            circle(12f, 12f, 3f)
            circle(12f, 12f, 6.8f)
            for (i in 0 until 8) {
                val r = Math.toRadians(i * 45.0)
                line(12f + 6.8f * kotlin.math.cos(r).toFloat(), 12f + 6.8f * kotlin.math.sin(r).toFloat(), 12f + 9.3f * kotlin.math.cos(r).toFloat(), 12f + 9.3f * kotlin.math.sin(r).toFloat())
            }
        }
        TgIcon.THERMO -> {
            line(11f, 4.5f, 11f, 14.5f)
            circle(11f, 17.5f, 3f)
            line(14.5f, 6f, 17f, 6f)
            line(14.5f, 9f, 17f, 9f)
            line(14.5f, 12f, 17f, 12f)
        }
        TgIcon.PEAK -> {
            line(5f, 4.5f, 19f, 4.5f)
            line(12f, 20f, 12f, 9f)
            line(7.5f, 13.5f, 12f, 9f, 16.5f, 13.5f)
        }
        TgIcon.TREND -> {
            line(3.5f, 17f, 9.5f, 11f, 13.5f, 14.5f, 20f, 7.5f)
            line(15.5f, 7.5f, 20f, 7.5f, 20f, 12f)
        }
        TgIcon.SPEED -> {
            line(5.5f, 6.5f, 11f, 12f, 5.5f, 17.5f)
            line(12.5f, 6.5f, 18f, 12f, 12.5f, 17.5f)
        }
        TgIcon.VOLT -> {
            drawRoundRect(color, p(3f, 7.5f), Size(18f * u, 11.5f * u), androidx.compose.ui.geometry.CornerRadius(2f * u), style = stroke)
            line(7f, 5f, 7f, 7.5f)
            line(17f, 5f, 17f, 7.5f)
            line(6f, 13f, 9f, 13f)
            line(15f, 13f, 18f, 13f)
            line(16.5f, 11.5f, 16.5f, 14.5f)
        }
        TgIcon.LOAD -> {
            line(5f, 19f, 5f, 14f)
            line(9.67f, 19f, 9.67f, 11f)
            line(14.33f, 19f, 14.33f, 8f)
            line(19f, 19f, 19f, 5f)
        }
        TgIcon.SIGNAL -> {
            line(5f, 19f, 5f, 16f)
            line(9.67f, 19f, 9.67f, 13f)
            line(14.33f, 19f, 14.33f, 9.5f)
            line(19f, 19f, 19f, 5.5f)
        }
        TgIcon.CHEVRON -> line(9.5f, 6f, 15.5f, 12f, 9.5f, 18f)
        TgIcon.BACK -> line(14.5f, 6f, 8.5f, 12f, 14.5f, 18f)
        TgIcon.DRIVE -> {
            circle(12f, 12f, 8.5f)
            circle(12f, 12f, 2.4f)
            line(3.5f, 11f, 9.6f, 11.6f)
            line(14.4f, 11.6f, 20.5f, 11f)
            line(12f, 14.4f, 12f, 20.5f)
        }
        TgIcon.STOP -> drawRoundRect(color, p(6.5f, 6.5f), Size(11f * u, 11f * u), androidx.compose.ui.geometry.CornerRadius(2f * u), style = stroke)
        TgIcon.PLAY -> line(8f, 5.5f, 18.5f, 12f, 8f, 18.5f, 8f, 5.5f)
        TgIcon.CHECK -> line(5f, 12.5f, 10f, 17.5f, 19f, 7f)
        TgIcon.FAN -> {
            circle(12f, 12f, 1.8f)
            // Tres aspas: el mismo petalo girado 120 grados.
            for (i in 0 until 3) {
                val r = Math.toRadians(i * 120.0)
                val c = kotlin.math.cos(r).toFloat()
                val s = kotlin.math.sin(r).toFloat()
                fun rx(x: Float, y: Float) = 12f + x * c - y * s
                fun ry(x: Float, y: Float) = 12f + x * s + y * c
                line(rx(0f, -2f), ry(0f, -2f), rx(-3.5f, -8f), ry(-3.5f, -8f), rx(2f, -9f), ry(2f, -9f), rx(1.5f, -2f), ry(1.5f, -2f))
            }
        }
        TgIcon.BOLT -> line(13.5f, 3f, 6f, 13.5f, 11.5f, 13.5f, 10.5f, 21f, 18f, 10f, 12.5f, 10f, 13.5f, 3f)
        TgIcon.SNOW -> {
            for (i in 0 until 3) {
                val r = Math.toRadians(i * 60.0 + 90.0)
                val c = kotlin.math.cos(r).toFloat()
                val s = kotlin.math.sin(r).toFloat()
                line(12f - 8.5f * c, 12f - 8.5f * s, 12f + 8.5f * c, 12f + 8.5f * s)
            }
            circle(12f, 12f, 1.6f)
        }
        TgIcon.FILE -> {
            line(6f, 3f, 14f, 3f, 18f, 7f, 18f, 21f, 6f, 21f, 6f, 3f)
            line(14f, 3f, 14f, 7f, 18f, 7f)
            line(9f, 12f, 15f, 12f)
            line(9f, 16f, 15f, 16f)
        }
    }
}
