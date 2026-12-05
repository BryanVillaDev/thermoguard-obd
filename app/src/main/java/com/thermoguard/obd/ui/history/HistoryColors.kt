package com.thermoguard.obd.ui.history

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle

/** Tokens locales para no depender del tema mientras se escribe en paralelo. */
internal object Tg {
    val Background = Color(0xFF090D14)
    val Surface = Color(0xFF151C26)
    val Teal = Color(0xFF32D9AB)
    val Cold = Color(0xFF60A5FA)
    val Yellow = Color(0xFFFACC15)
    val Orange = Color(0xFFFB923C)
    val Critical = Color(0xFFEF4444)
    val Text = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFF98A2B3)
    val Grey = Color(0xFF6B7280)

    val Tabular = TextStyle(fontFeatureSettings = "tnum")
}
