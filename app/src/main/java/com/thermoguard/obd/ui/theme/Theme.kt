package com.thermoguard.obd.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.thermoguard.obd.core.thermal.ThermalState

private val Scheme = darkColorScheme(
    // Botones principales en plata calida sobre negro; el carmesi queda para seleccion y marca.
    primary = TgSilver, onPrimary = TgBackground,
    secondary = TgBlue, onSecondary = TgBackground,
    tertiary = TgOrange, onTertiary = TgBackground,
    background = TgBackground, onBackground = TgText,
    surface = TgSurface, onSurface = TgText,
    surfaceVariant = TgSurfaceHigh, onSurfaceVariant = TgTextSecondary,
    surfaceContainerLowest = TgBackground, surfaceContainerLow = TgSurface, surfaceContainer = TgSurface,
    surfaceContainerHigh = TgSurfaceHigh, surfaceContainerHighest = TgSurfaceHigh,
    secondaryContainer = TgSurfaceHigh, onSecondaryContainer = TgText,
    error = TgRed, onError = TgBackground,
    outline = TgHairline, outlineVariant = TgOutline,
)

private val TgShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** Siempre oscuro: pensado para la cabina y para contraste al sol. */
@Composable
fun ThermoGuardTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = Scheme, typography = ThermoTypography, shapes = TgShapes) {
        // Sin Scaffold ni Surface en la raiz: el color de texto por defecto se fija aqui.
        CompositionLocalProvider(LocalContentColor provides TgText, content = content)
    }

/** Color de gravedad. Dato viejo o sin sensor: gris neutro, nunca el verde de referencia. */
fun severityColor(state: ThermalState, stale: Boolean): Color = when {
    stale || state == ThermalState.SENSOR_UNAVAILABLE || state == ThermalState.CONNECTION_LOST -> TgTextSecondary
    state == ThermalState.WARMING_UP -> TgBlue
    state == ThermalState.STABLE -> TgTeal
    state == ThermalState.ELEVATED -> TgYellow
    state == ThermalState.WARNING -> TgOrange
    else -> TgRed
}

fun ThermalState.labelEs(): String = when (this) {
    ThermalState.WARMING_UP -> "Calentando"
    ThermalState.STABLE -> "Rango de referencia"
    ThermalState.ELEVATED -> "Temperatura elevada"
    ThermalState.WARNING -> "Advertencia térmica"
    ThermalState.CRITICAL -> "Alerta crítica"
    ThermalState.SENSOR_UNAVAILABLE -> "Sensor sin datos"
    ThermalState.CONNECTION_LOST -> "Conexión perdida"
}

const val REFERENCE_DISCLAIMER = "Rango de referencia configurable, no certifica que el vehículo sea seguro"
