package com.thermoguard.obd.core.burst

enum class TransitionType(val label: String) {
    /** La demanda del ventilador paso de 0 a mas de 0. */
    SUBE("Sube"),
    /** La demanda del ventilador paso de mas de 0 a 0. */
    BAJA("Baja"),
    /** El usuario marco un cambio del A/C. */
    MANUAL("Manual"),
}

/** [before] y [after]: demanda del ventilador (%) antes y despues; en MANUAL ambas son la ultima conocida (o null). */
data class TransitionEvent(val id: Int, val type: TransitionType, val atMs: Long, val before: Double?, val after: Double?)

/**
 * Cruces de la demanda del ventilador (DID 2203B9, %) entre 0 y mas de 0, mas el disparo manual.
 *
 * Regla de la rafaga: tras cada evento hay [burstMs] de rafaga. Mientras dure, no se abre otro evento (ni
 * cruce ni manual): esos cruces se descartan, no se encolan. Las lecturas de ese tiempo si actualizan el
 * ultimo valor, asi que al terminar la rafaga solo un cruce nuevo respecto a ese valor abre evento.
 */
class TransitionDetector(private val burstMs: Long = BurstPlan.DURATION_MS) {
    private var lastPct: Double? = null
    private var nextId = 1
    private var burstUntil: Long? = null

    fun burstActive(nowMs: Long): Boolean = burstUntil?.let { nowMs < it } == true

    /** Una lectura de 2203B9. Null (celda sin dato) no cuenta como 0: se ignora. */
    fun onFanDemand(atMs: Long, pct: Double?): TransitionEvent? {
        if (pct == null || pct.isNaN()) return null
        val prev = lastPct
        lastPct = pct
        if (prev == null) return null
        val type = when {
            prev == 0.0 && pct > 0.0 -> TransitionType.SUBE
            prev > 0.0 && pct == 0.0 -> TransitionType.BAJA
            else -> return null
        }
        return open(type, atMs, prev, pct)
    }

    /** Cambio del A/C marcado por el usuario. Null si hay una rafaga en curso. */
    fun onManual(atMs: Long): TransitionEvent? = open(TransitionType.MANUAL, atMs, lastPct, lastPct)

    private fun open(type: TransitionType, atMs: Long, before: Double?, after: Double?): TransitionEvent? {
        if (burstActive(atMs)) return null
        burstUntil = atMs + burstMs
        return TransitionEvent(nextId++, type, atMs, before, after)
    }
}
