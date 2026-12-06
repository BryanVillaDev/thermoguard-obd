package com.thermoguard.obd.core.telemetry

import com.thermoguard.obd.core.obd.Metric

/**
 * Decide que metrica consultar a continuacion. El refrigerante siempre gana cuando le toca;
 * el resto se reparte por quien esta mas atrasado. Los intervalos se estiran si el adaptador
 * es lento, pero el del refrigerante nunca pasa de 1000 ms. Las lecturas de varios comandos
 * (DID con cabecera fisica: ATF, FAN_DUTY, AC_STATE) ceden ante el refrigerante: solo empiezan justo
 * despues de una lectura del refrigerante, nunca cuando esta por vencer.
 */
class PollingScheduler(
    metrics: List<Metric>,
) {
    private val metrics = metrics.toMutableList()
    private val lastPoll = mutableMapOf<Metric, Long>()

    /** Agrega o quita una metrica del sondeo (las experimentales entran y salen durante la sesion). */
    fun setActive(metric: Metric, on: Boolean) {
        if (on && metric !in metrics) metrics += metric
        if (!on) metrics -= metric
    }

    fun isActive(metric: Metric) = metric in metrics

    /** Factor >= 1 que estira los intervalos secundarios cuando la latencia media es alta. */
    fun slowFactor(avgLatencyMs: Double): Double = (avgLatencyMs / 150.0).coerceIn(1.0, 4.0)

    fun intervalFor(metric: Metric, avgLatencyMs: Double): Long = when (metric) {
        Metric.COOLANT -> (avgLatencyMs * 3).toLong().coerceIn(500, 1000)
        else -> (metric.baseIntervalMs * slowFactor(avgLatencyMs)).toLong()
    }

    /** Siguiente metrica a consultar, o null si nada esta vencido todavia. */
    fun next(now: Long, avgLatencyMs: Double): Metric? {
        fun overdue(m: Metric): Long = now - (lastPoll[m] ?: Long.MIN_VALUE / 2) - intervalFor(m, avgLatencyMs)
        if (Metric.COOLANT in metrics && overdue(Metric.COOLANT) >= 0) return Metric.COOLANT
        // Tres comandos (ATSH, consulta, ATSH7DF) solo en el hueco que deja la lectura del refrigerante recien hecha.
        val afterCoolant = Metric.COOLANT !in metrics ||
            lastPoll[Metric.COOLANT]?.let { now - it <= minOf(avgLatencyMs * AFTER_COOLANT_LATENCIES, intervalFor(Metric.COOLANT, avgLatencyMs).toDouble()) } == true
        return metrics.filter { it != Metric.COOLANT && overdue(it) >= 0 && (afterCoolant || !it.multiCommand) }.maxByOrNull { overdue(it) }
    }

    /** Tiempo hasta que algo venza, para dormir sin ocupar CPU. */
    fun msUntilNext(now: Long, avgLatencyMs: Double): Long =
        metrics.minOfOrNull { (lastPoll[it] ?: 0L) + intervalFor(it, avgLatencyMs) - now }?.coerceIn(0, 1000) ?: 1000

    fun markPolled(metric: Metric, now: Long) { lastPoll[metric] = now }

    companion object {
        /** Hueco tras la lectura del refrigerante (en latencias medias) en el que puede empezar una lectura de varios comandos. */
        const val AFTER_COOLANT_LATENCIES = 1.5
    }
}
