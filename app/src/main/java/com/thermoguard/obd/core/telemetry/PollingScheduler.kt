package com.thermoguard.obd.core.telemetry

import com.thermoguard.obd.core.obd.Metric

/**
 * Decide que metrica consultar a continuacion. El refrigerante siempre gana cuando le toca;
 * el resto se reparte por quien esta mas atrasado respecto de su propio intervalo (nadie se queda sin turno).
 * Si el adaptador es lento los intervalos se estiran, primero los secundarios: RPM, velocidad y demanda del
 * ventilador se estiran como mucho [PRIMARY_MAX_STRETCH]; el refrigerante nunca pasa de 1000 ms. Las lecturas de varios comandos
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
    fun slowFactor(avgLatencyMs: Double): Double = (avgLatencyMs / 150.0).coerceIn(1.0, MAX_STRETCH)

    fun intervalFor(metric: Metric, avgLatencyMs: Double): Long = when (metric) {
        Metric.COOLANT -> (avgLatencyMs * 5).toLong().coerceIn(500, 1000)
        in PRIMARY -> (metric.baseIntervalMs * slowFactor(avgLatencyMs).coerceAtMost(PRIMARY_MAX_STRETCH)).toLong()
        else -> (metric.baseIntervalMs * secondaryStretch(avgLatencyMs)).toLong()
    }

    /** Tiempo del adaptador de una lectura: un comando, o tres con cabecera fisica (ATSH, consulta, ATSH7DF). */
    private fun cost(m: Metric, avgLatencyMs: Double) = avgLatencyMs * if (m.multiCommand) 3 else 1

    /**
     * Cuanto se estiran las secundarias: lo que pide la latencia, o lo necesario para que todo lo activo quepa en
     * [TARGET_LOAD] del tiempo del adaptador despues del refrigerante, RPM, velocidad y ventilador. Hasta [MAX_STRETCH].
     */
    fun secondaryStretch(avgLatencyMs: Double): Double {
        val (first, rest) = metrics.partition { it == Metric.COOLANT || it in PRIMARY }
        val firstLoad = first.sumOf { cost(it, avgLatencyMs) / intervalFor(it, avgLatencyMs) }
        val restLoad = rest.sumOf { cost(it, avgLatencyMs) / it.baseIntervalMs }
        val room = TARGET_LOAD - firstLoad
        val needed = if (room <= 0) MAX_STRETCH else restLoad / room
        return maxOf(slowFactor(avgLatencyMs), needed).coerceIn(1.0, MAX_STRETCH)
    }

    /** Siguiente metrica a consultar, o null si nada esta vencido todavia. */
    fun next(now: Long, avgLatencyMs: Double): Metric? {
        fun overdue(m: Metric): Long = now - (lastPoll[m] ?: Long.MIN_VALUE / 2) - intervalFor(m, avgLatencyMs)
        // Atraso relativo a su intervalo: con el adaptador saturado todos avanzan, los de intervalo corto mas seguido.
        fun lateness(m: Metric): Double = overdue(m).toDouble() / intervalFor(m, avgLatencyMs) * (if (m in PRIMARY) PRIMARY_WEIGHT else 1.0)
        if (Metric.COOLANT in metrics && overdue(Metric.COOLANT) >= 0) return Metric.COOLANT
        // Tres comandos (ATSH, consulta, ATSH7DF) solo en el hueco que deja la lectura del refrigerante recien hecha.
        val afterCoolant = Metric.COOLANT !in metrics ||
            lastPoll[Metric.COOLANT]?.let { now - it <= minOf(avgLatencyMs * AFTER_COOLANT_LATENCIES, intervalFor(Metric.COOLANT, avgLatencyMs).toDouble()) } == true
        return metrics.filter { it != Metric.COOLANT && overdue(it) >= 0 && (afterCoolant || !it.multiCommand) }.maxByOrNull { lateness(it) }
    }

    /** Tiempo hasta que algo venza, para dormir sin ocupar CPU. */
    fun msUntilNext(now: Long, avgLatencyMs: Double): Long =
        metrics.minOfOrNull { (lastPoll[it] ?: 0L) + intervalFor(it, avgLatencyMs) - now }?.coerceIn(0, 1000) ?: 1000

    fun markPolled(metric: Metric, now: Long) { lastPoll[metric] = now }

    companion object {
        /** Hueco tras la lectura del refrigerante (en latencias medias) en el que puede empezar una lectura de varios comandos. */
        const val AFTER_COOLANT_LATENCIES = 1.5

        /** Se estiran poco cuando el adaptador va lento: el resto cede primero. */
        val PRIMARY = setOf(Metric.RPM, Metric.SPEED, Metric.FAN_DUTY)
        const val PRIMARY_MAX_STRETCH = 1.33
        const val MAX_STRETCH = 4.0
        /** Fraccion del tiempo del adaptador que se planifica; el resto absorbe latencias irregulares. */
        const val TARGET_LOAD = 0.85
        /** Con el mismo atraso relativo, una prioritaria gana; las secundarias igual avanzan (su atraso crece). */
        const val PRIMARY_WEIGHT = 3.0
    }
}
