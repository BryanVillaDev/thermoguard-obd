package com.thermoguard.obd.core.obd.lab

import com.thermoguard.obd.core.thermal.ThermalState

/**
 * Cuando puede correr el laboratorio: solo con el vehiculo detenido (velocidad 0 reciente), con la ECU
 * respondiendo y sin advertencia termica. Los umbrales termicos son los de la ThermalConfig del usuario
 * (via [ThermalState]); aqui no se define ninguno.
 */
object LabSafety {

    /** [speedKmh]: velocidad fresca (TelemetrySnapshot.fresh, maximo 5 s), null si no hay. Null = se puede. */
    fun blockReason(speedKmh: Double?, ecuOnline: Boolean, thermal: ThermalState): String? = when {
        !ecuOnline -> "Sin comunicación con la ECU"
        thermal == ThermalState.WARNING || thermal == ThermalState.CRITICAL ->
            "Temperatura del refrigerante en advertencia o crítica: el laboratorio se detiene"
        thermal == ThermalState.SENSOR_UNAVAILABLE || thermal == ThermalState.CONNECTION_LOST -> "Sin dato fresco del refrigerante"
        else -> parkedReason(speedKmh)
    }

    /** Solo la condicion de estacionado: tambien la exigen los marcadores manuales. */
    fun parkedReason(speedKmh: Double?): String? = when {
        speedKmh == null -> "Sin velocidad reciente: no se puede confirmar que el vehículo esté detenido"
        speedKmh > 0.0 -> "Vehículo en movimiento"
        else -> null
    }
}
