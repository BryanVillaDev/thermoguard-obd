package com.thermoguard.obd.core.alerts

import com.thermoguard.obd.core.thermal.ThermalConfig
import com.thermoguard.obd.core.thermal.ThermalState
import com.thermoguard.obd.core.thermal.ThermalStatus

/** Gravedad de la alerta. El orden importa: un nivel mayor interrumpe el cooldown. */
enum class AlertLevel { NONE, INFO, WARNING, MONITORING_LOST, CRITICAL }

enum class AlertReason { NONE, ELEVATED, WARNING_TEMP, RAPID_RISE, IDLE_ANOMALY, MONITORING_LOST, CRITICAL_TEMP, FAN_MISSED }

object AlertMessages {
    const val WARNING = "Temperatura elevada. Busca un lugar seguro para detenerte si continúa aumentando"
    const val CRITICAL = "Temperatura crítica. Detente en un lugar seguro y apaga el motor."
    const val IDLE_ANOMALY = "Incremento térmico anormal en ralentí. Posible problema de refrigeración."
    const val RAPID_RISE = "Incremento rápido de temperatura. Vigila el indicador y busca dónde detenerte."
    const val MONITORING_LOST = "Monitorización perdida: sin lecturas válidas de temperatura."
    const val ELEVATED = "Temperatura por encima del rango de referencia."
    const val FAN_MISSED = "No se detectó la bajada habitual del electroventilador. Posible problema de refrigeración: busca dónde detenerte."

    fun forReason(r: AlertReason): String = when (r) {
        AlertReason.NONE -> ""
        AlertReason.ELEVATED -> ELEVATED
        AlertReason.WARNING_TEMP -> WARNING
        AlertReason.RAPID_RISE -> RAPID_RISE
        AlertReason.IDLE_ANOMALY -> IDLE_ANOMALY
        AlertReason.MONITORING_LOST -> MONITORING_LOST
        AlertReason.CRITICAL_TEMP -> CRITICAL
        AlertReason.FAN_MISSED -> FAN_MISSED
    }
}

data class AlertDecision(
    val level: AlertLevel = AlertLevel.NONE,
    val reason: AlertReason = AlertReason.NONE,
    val message: String = "",
    /** Disparar sonido/vibracion/notificacion ahora (escalada o repeticion tras cooldown). */
    val fireNow: Boolean = false,
    /** Alarma repetitiva activa (critico o perdida sin reconocer). */
    val continuousSound: Boolean = false,
    /** El usuario silencio la alarma; el estado visual se mantiene. */
    val acknowledged: Boolean = false,
)

/**
 * Decide cuando sonar. Escalar de gravedad siempre dispara al instante, aunque haya cooldown
 * o reconocimiento previo. Reconocer silencia el sonido por [ackSilenceMs] sin borrar el estado.
 */
class AlertPolicy(
    var cooldownMs: Long = 60_000,
    var ackSilenceMs: Long = 120_000,
    var config: ThermalConfig = ThermalConfig(),
) {
    private var lastFiredLevel = AlertLevel.NONE
    private var lastFiredAt = Long.MIN_VALUE / 2
    private var ackLevel = AlertLevel.NONE
    private var ackUntil = Long.MIN_VALUE / 2

    var current: AlertDecision = AlertDecision()
        private set

    fun reset() {
        lastFiredLevel = AlertLevel.NONE; lastFiredAt = Long.MIN_VALUE / 2
        ackLevel = AlertLevel.NONE; ackUntil = Long.MIN_VALUE / 2; current = AlertDecision()
    }

    /** [fanMiss]: el detector de ciclos del electroventilador sospecha que no arranco (inferencia). */
    fun classify(s: ThermalStatus, fanMiss: Boolean = false): Pair<AlertLevel, AlertReason> {
        // Solo hay "perdida" si alguna vez hubo dato: al arrancar no se alarma mientras conecta.
        val lost = s.lastValidAt != null && (s.ageMs ?: 0) > config.lostAfterMs
        return when {
            lost -> AlertLevel.MONITORING_LOST to AlertReason.MONITORING_LOST
            // Entre 5 y 10 s sin dato se conserva el ultimo nivel (un critico no se apaga por un hueco).
            s.state == ThermalState.CRITICAL || s.lastLevel == ThermalState.CRITICAL && !s.state.isTemperatureLevel ->
                AlertLevel.CRITICAL to AlertReason.CRITICAL_TEMP
            s.state == ThermalState.WARNING -> AlertLevel.WARNING to AlertReason.WARNING_TEMP
            fanMiss -> AlertLevel.WARNING to AlertReason.FAN_MISSED
            s.idleAnomaly -> AlertLevel.WARNING to AlertReason.IDLE_ANOMALY
            s.rapidRise -> AlertLevel.WARNING to AlertReason.RAPID_RISE
            s.state == ThermalState.ELEVATED -> AlertLevel.INFO to AlertReason.ELEVATED
            else -> AlertLevel.NONE to AlertReason.NONE
        }
    }

    fun evaluate(s: ThermalStatus, now: Long, fanMiss: Boolean = false): AlertDecision {
        val (level, reason) = classify(s, fanMiss)
        // La sospecha de ventilador es una condicion nueva: suena aunque otra advertencia este en cooldown.
        val newFanMiss = reason == AlertReason.FAN_MISSED && current.reason != AlertReason.FAN_MISSED
        var fire = false
        if (level > lastFiredLevel) {
            fire = level >= AlertLevel.WARNING
            lastFiredLevel = level
            lastFiredAt = now
            if (level > ackLevel) ackUntil = Long.MIN_VALUE / 2
        } else if (level < lastFiredLevel) {
            // Bajo de gravedad: se rearma para que una nueva subida vuelva a sonar.
            lastFiredLevel = level
        } else if (level >= AlertLevel.WARNING && (now - lastFiredAt >= cooldownMs || newFanMiss) && now >= ackUntil) {
            fire = true
            lastFiredAt = now
        }
        // El reconocimiento solo silencia el nivel reconocido: perder el dato despues de reconocer
        // un critico es una condicion nueva y debe sonar.
        val acked = now < ackUntil && level == ackLevel
        if (acked) fire = false
        current = AlertDecision(
            level = level,
            reason = reason,
            message = AlertMessages.forReason(reason),
            fireNow = fire,
            continuousSound = (level == AlertLevel.CRITICAL || level == AlertLevel.MONITORING_LOST) && !acked,
            acknowledged = acked,
        )
        return current
    }

    /** Silencia temporalmente la alarma actual. El estado visual se conserva. */
    fun acknowledge(now: Long) {
        ackLevel = current.level
        ackUntil = now + ackSilenceMs
        current = current.copy(acknowledged = true, continuousSound = false, fireNow = false)
    }
}
