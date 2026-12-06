package com.thermoguard.obd.core.acoustic

import kotlin.math.max
import kotlin.math.min

/**
 * Pico que aparece al pedir el ventilador. [dbOverBaselineFloor]: altura de la captura activa sobre el piso de
 * la captura base en esa frecuencia. [rpm] solo si se conoce el numero de aspas (paso de aspas = rpm / 60 * aspas).
 */
data class FanSignature(val hz: Double, val dbOverBaselineFloor: Double, val rpm: Double?)

object FanAcoustics {
    const val DEFAULT_THRESHOLD_DB = 6.0

    /**
     * Supuesto: un electroventilador de radiador gira a unas 1000-3000 rpm con 5 a 9 aspas, asi que su
     * frecuencia de giro (17-50 Hz) y la de paso de aspas (80-450 Hz) caen entre 20 y 600 Hz.
     */
    val DEFAULT_BAND_HZ = 20.0..600.0

    /**
     * Compara una captura con demanda 0 ([baseline]) y otra con demanda > 0 ([active]). Un pico es nuevo si en
     * la activa es maximo local y supera en [thresholdDb] al nivel de la base en ese bin y sus vecinos (asi un
     * armonico del motor que ya estaba no cuenta). Devuelve el mas fuerte sobre el piso de la base, o null.
     */
    fun compare(
        baseline: AcousticSpectrum,
        active: AcousticSpectrum,
        thresholdDb: Double = DEFAULT_THRESHOLD_DB,
        blades: Int? = null,
        bandHz: ClosedFloatingPointRange<Double> = DEFAULT_BAND_HZ,
    ): FanSignature? {
        require(baseline.binHz == active.binHz && baseline.db.size == active.db.size) { "Capturas con distinta resolucion" }
        require(blades == null || blades > 0) { "Numero de aspas invalido: $blades" }
        val b = baseline.db
        val a = active.db
        val best = a.indices
            .filter { it * active.binHz in bandHz && AcousticSpectrum.isLocalMax(a, it) }
            .filter { i -> a[i] - b.subList(max(0, i - 1), min(b.size, i + 2)).max() >= thresholdDb }
            .maxByOrNull { a[it] - baseline.floor[it] } ?: return null
        val hz = best * active.binHz
        return FanSignature(hz, a[best] - baseline.floor[best], blades?.let { hz * 60 / it })
    }
}
