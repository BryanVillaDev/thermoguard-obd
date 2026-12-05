package com.thermoguard.obd.core.telemetry

/**
 * Km del viaje: integra la velocidad del PID 010D (resolucion fina) y, si la ECU entrega el contador
 * 0131 (km desde el borrado de codigos, entero), lo usa para acotar el total: los cortes de
 * Bluetooth no restan km y el error del velocimetro no se acumula mas alla de 1 km.
 */
class TripDistance {

    private var integratedKm = 0.0
    private var lastSpeed: Double? = null
    private var lastSpeedAt = 0L
    private var firstOdo: Double? = null
    private var lastOdo: Double? = null

    /** Velocidad fresca; null = lectura fallida (corta la integracion, no inventa distancia). */
    fun onSpeed(kmh: Double?, now: Long) {
        val prev = lastSpeed
        val dt = now - lastSpeedAt
        if (kmh != null && prev != null && dt in 1..MAX_GAP_MS) integratedKm += (prev + kmh) / 2 * dt / 3_600_000.0
        lastSpeed = kmh
        lastSpeedAt = now
    }

    fun onDistanceSinceClear(km: Double?) {
        if (km == null) return
        // El contador se reinicia al borrar codigos (o da la vuelta en 65535): se toma como un viaje nuevo de base.
        if (lastOdo?.let { km < it } == true) { firstOdo = km - (lastOdo!! - firstOdo!!) }
        if (firstOdo == null) firstOdo = km
        lastOdo = km
    }

    /** Km del viaje. Con el contador, la distancia real esta en (delta - 1, delta + 1) por su resolucion entera. */
    val km: Double
        get() {
            val delta = lastOdo?.let { it - firstOdo!! } ?: return integratedKm
            return integratedKm.coerceIn((delta - 1).coerceAtLeast(0.0), delta + 1)
        }

    private companion object {
        /** Un hueco mayor es una desconexion: esa distancia solo la recupera el contador 0131. */
        const val MAX_GAP_MS = 5_000L
    }
}
