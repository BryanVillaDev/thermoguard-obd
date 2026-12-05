package com.thermoguard.obd.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val base = Typography()

/** Titulos en peso medio y cifras finas, sans del sistema. */
val ThermoTypography = base.copy(
    displayLarge = base.displayLarge.copy(fontWeight = FontWeight.Light),
    displayMedium = base.displayMedium.copy(fontWeight = FontWeight.Light),
    headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.Light),
    headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Light),
    headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Normal),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Medium),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.Medium),
    labelLarge = base.labelLarge.copy(fontWeight = FontWeight.Medium, letterSpacing = 0.4.sp),
)

/** Numeros tabulares: los digitos no bailan al cambiar el valor. */
val NumberHuge = TextStyle(fontSize = 88.sp, lineHeight = 92.sp, fontWeight = FontWeight.Thin, fontFeatureSettings = "tnum", letterSpacing = (-2).sp)
val NumberLarge = TextStyle(fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.Light, fontFeatureSettings = "tnum")
val NumberMedium = TextStyle(fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.Light, fontFeatureSettings = "tnum")
val LabelCaps = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = 1.5.sp)
