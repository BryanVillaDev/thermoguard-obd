package com.thermoguard.obd.data.repository

import com.thermoguard.obd.core.burst.BurstStats
import com.thermoguard.obd.core.guided.FanTestAbort
import com.thermoguard.obd.core.guided.FanTestPhase
import com.thermoguard.obd.core.guided.Precondition
import com.thermoguard.obd.core.thermal.FanVerdict

/** Rafaga en curso o la ultima cerrada, con la tasa real conseguida. */
data class BurstInfo(
    val eventId: Long,
    val type: String,
    val startedAt: Long,
    val active: Boolean,
    /** Muestras/s totales; null mientras no hay dos respuestas. */
    val rateHz: Double? = null,
    val perCommandHz: Map<String, Double> = emptyMap(),
    val stats: BurstStats? = null,
    /** Respuesta del adaptador a ATAT2 (OK, ? si no lo soporta). */
    val adaptiveTiming: String? = null,
    val file: String? = null,
)

data class GuidedInfo(
    val phase: FanTestPhase = FanTestPhase.IDLE,
    val remainingMs: Long? = null,
    val failures: List<Precondition> = emptyList(),
    val abort: FanTestAbort? = null,
    val verdict: FanVerdict? = null,
    val startedAt: Long? = null,
)

data class AcousticInfo(
    val capturing: Boolean = false,
    /** Lo ultimo que paso: "Base guardada", "Pico nuevo 186 Hz, +11 dB", un error de permiso. */
    val message: String? = null,
    /** dB del pico nuevo sobre el fondo de la base (0 si no aparecio); null sin comparacion. */
    val lastPeakDb: Double? = null,
    val lastPeakHz: Double? = null,
    val lastRpm: Double? = null,
    val baselineAt: Long? = null,
)

/** Sensores del telefono: cada valor con la hora de la lectura de la que salio. */
data class PhoneSensorsInfo(
    val gpsSpeedKmh: Double? = null,
    val altitudeM: Double? = null,
    val slopePct: Double? = null,
    val gpsDistanceKm: Double? = null,
    val gpsAt: Long? = null,
    val pitchDeg: Double? = null,
    val pitchSigned: Boolean = false,
    val pitchAt: Long? = null,
    val pitchCalibrated: Boolean = false,
    val gpsPermission: Boolean = false,
)
