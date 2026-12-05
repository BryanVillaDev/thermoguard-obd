package com.thermoguard.obd.core.telemetry

/**
 * Decide cuando el vehiculo quedo apagado para cerrar la sesion y no dejar el servicio vivo para siempre.
 * El puerto OBD tiene corriente con el carro apagado: el adaptador sigue enlazado aunque la ECU ya no conteste,
 * asi que la senal es "sin motor en marcha" (RPM, o refrigerante si la ECU no da RPM) durante [timeoutMs].
 * Contacto en ON sin arrancar, ECU muda o adaptador caido cuentan igual: ninguno actualiza la marca.
 */
class VehicleOffDetector(startedAt: Long, private val timeoutMs: Long = TIMEOUT_MS) {

    private var lastRunningAt = startedAt

    /** Lectura de RPM; ralenti (unos 700) cuenta como en marcha, 0 es contacto sin motor. */
    fun onRpm(rpm: Double?, ts: Long) {
        if (rpm != null && rpm >= RUNNING_RPM) lastRunningAt = maxOf(lastRunningAt, ts)
    }

    /** Respaldo para una ECU sin PID de RPM: cualquier dato valido del motor. */
    fun onEngineData(ts: Long) {
        lastRunningAt = maxOf(lastRunningAt, ts)
    }

    fun isOff(now: Long): Boolean = now - lastRunningAt >= timeoutMs

    companion object {
        const val TIMEOUT_MS = 5 * 60 * 1000L
        const val RUNNING_RPM = 300.0
    }
}
