package com.thermoguard.obd.core.telemetry

import com.thermoguard.obd.core.obd.Metric

/**
 * Decide que metrica consultar a continuacion. El refrigerante siempre gana cuando le toca;
 * el resto se reparte por quien esta mas atrasado. Los intervalos se estiran si el adaptador
 * es lento, pero el del refrigerante nunca pasa de 1000 ms.
 */
class PollingScheduler(
    private val metrics: List<Metric>,
) {
    private val lastPoll = mutableMapOf<Metric, Long>()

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
        return metrics.filter { it != Metric.COOLANT && overdue(it) >= 0 }.maxByOrNull { overdue(it) }
    }

    /** Tiempo hasta que algo venza, para dormir sin ocupar CPU. */
    fun msUntilNext(now: Long, avgLatencyMs: Double): Long =
        metrics.minOfOrNull { (lastPoll[it] ?: 0L) + intervalFor(it, avgLatencyMs) - now }?.coerceIn(0, 1000) ?: 1000

    fun markPolled(metric: Metric, now: Long) { lastPoll[metric] = now }
}
