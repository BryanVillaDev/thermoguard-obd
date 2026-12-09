package com.thermoguard.obd.core.telemetry

/**
 * Llegada: tras haber rodado, la velocidad queda en 0 de forma sostenida. Ahi se ofrece seguir grabando
 * (la falla aparece con el carro quieto, justo cuando el usuario apagaria). Una oferta por parada:
 * vuelve a armarse solo cuando el carro rueda de nuevo.
 */
class ArrivalDetector(private val holdMs: Long = HOLD_MS) {

    private var moved = false
    private var stoppedSince: Long? = null
    private var offered = false

    /** Lectura de velocidad (null = sin dato: no cuenta ni como parado ni como rodando). Devuelve true al llegar. */
    fun onSpeed(kmh: Double?, now: Long): Boolean {
        if (kmh == null) return false
        if (kmh >= MOVING_KMH) { moved = true; offered = false; stoppedSince = null; return false }
        if (kmh >= 1.0) { stoppedSince = null; return false }
        val since = stoppedSince ?: now.also { stoppedSince = it }
        if (moved && !offered && now - since >= holdMs) { offered = true; return true }
        return false
    }

    companion object {
        const val HOLD_MS = 30_000L
        const val MOVING_KMH = 10.0
    }
}
