package com.thermoguard.obd.ui.history

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import com.thermoguard.obd.ui.theme.TgBackground
import com.thermoguard.obd.ui.theme.TgBlue
import com.thermoguard.obd.ui.theme.TgOrange
import com.thermoguard.obd.ui.theme.TgRed
import com.thermoguard.obd.ui.theme.TgSilver
import com.thermoguard.obd.ui.theme.TgSurface
import com.thermoguard.obd.ui.theme.TgTeal
import com.thermoguard.obd.ui.theme.TgText
import com.thermoguard.obd.ui.theme.TgTextDim
import com.thermoguard.obd.ui.theme.TgTextSecondary
import com.thermoguard.obd.ui.theme.TgYellow

/** Alias de los tokens del tema para Historial y Diagnostico. */
internal object Tg {
    val Background = TgBackground
    val Surface = TgSurface
    val Teal = TgTeal
    val Cold = TgBlue
    val Yellow = TgYellow
    val Orange = TgOrange
    val Critical = TgRed
    val Text = TgText
    val TextSecondary = TgTextSecondary
    val Grey = TgTextDim
    val Silver: Color = TgSilver

    val Tabular = TextStyle(fontFeatureSettings = "tnum")
}
