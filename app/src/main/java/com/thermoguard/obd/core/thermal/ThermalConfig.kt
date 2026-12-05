package com.thermoguard.obd.core.thermal

/**
 * Umbrales preventivos configurables. NO son especificaciones del fabricante y el rango de
 * referencia no certifica que el vehiculo sea seguro.
 */
data class ThermalConfig(
    val stableFromC: Double = 80.0,
    val elevatedFromC: Double = 101.0,
    val warningFromC: Double = 105.0,
    val criticalFromC: Double = 110.0,
    val hysteresisC: Double = 2.0,
    val trendWindowSec: Int = 45,
    val rapidRiseMinTempC: Double = 95.0,
    val rapidRiseRateCPerMin: Double = 3.0,
    /** Datos minimos (s) en la ventana para confiar en la pendiente. */
    val minTrendSpanSec: Int = 30,
    val idleMaxSpeedKmh: Double = 5.0,
    val idleAnomalyTempC: Double = 100.0,
    /** Sin uso desde ThermalIntelConfig (2 °C/min sostenidos 30 s); se conserva por los ajustes guardados. */
    val idleAnomalyRateCPerMin: Double = 1.0,
    val staleAfterMs: Long = 5_000,
    val lostAfterMs: Long = 10_000,
)
