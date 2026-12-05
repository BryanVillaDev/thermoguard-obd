package com.thermoguard.obd.core.telemetry

/**
 * Km del viaje: integra la velocidad del PID 010D (resolucion fina). El contador 0131 de la ECU (km
 * desde el borrado de codigos, entero) solo sirve de piso: recupera lo recorrido durante un corte de
 * Bluetooth, nunca sube el total por encima de lo que el contador avanzo de verdad.
 */
class TripDistance {

    private var integratedKm = 0.0
    private var lastSpeed: Double? = null
    private var lastSpeedAt = 0L

    /** Km que el contador avanzo en el viaje, solo con pasos plausibles. */
    private var odoGainKm = 0.0
    private var lastOdo: Double? = null
    private var lastOdoAt = 0L

    /** Velocidad fresca; null = lectura fallida (corta la integracion, no inventa distancia). */
    fun onSpeed(kmh: Double?, now: Long) {
        val prev = lastSpeed
        val dt = now - lastSpeedAt
        if (kmh != null && prev != null && dt in 1..MAX_GAP_MS) integratedKm += (prev + kmh) / 2 * dt / 3_600_000.0
        lastSpeed = kmh
        lastSpeedAt = now
    }

    /**
     * Lectura del contador 0131. Un paso que baja (reinicio, o la respuesta de otro modulo con su propio
     * contador) o que sube mas de lo posible a [MAX_KMH] se descarta y la lectura pasa a ser la nueva base.
     */
    fun onDistanceSinceClear(km: Double?, now: Long) {
        if (km == null) return
        val prev = lastOdo
        if (prev != null) {
            val step = km - prev
            val possible = (now - lastOdoAt).coerceAtLeast(0) / 3_600_000.0 * MAX_KMH + 1
            if (step in 0.0..possible) odoGainKm += step
        }
        lastOdo = km
        lastOdoAt = now
    }

    /** Por la resolucion entera del contador, la distancia real es al menos (avance - 1). */
    val km: Double get() = maxOf(integratedKm, odoGainKm - 1)

    private companion object {
        /** Un hueco mayor es una desconexion: esa distancia solo la recupera el contador 0131. */
        const val MAX_GAP_MS = 5_000L
        const val MAX_KMH = 250.0
    }
}
