package com.thermoguard.obd.core.burst

/**
 * Que se consulta durante la rafaga: solo [COMMANDS] en ciclo, y ECT (0105) intercalado para que entre dos
 * respuestas de ECT nunca pasen mas de [ECT_MAX_GAP_MS]. Solo lectura (modo 01 y modo 22).
 *
 * La garantia depende de que cada consulta tarde como mucho [commandBudgetMs]: ECT se pide cuando ya no
 * caben otra consulta y la propia de ECT (2 x [commandBudgetMs]) antes de cumplir los 2 s.
 */
class BurstPlan(val startMs: Long, private val commandBudgetMs: Long = DEFAULT_COMMAND_BUDGET_MS) {
    private var cursor = 0

    fun finished(nowMs: Long) = nowMs >= startMs + DURATION_MS

    /** Siguiente comando a enviar, o null si la rafaga termino. [lastEctMs]: hora de la ultima respuesta valida de ECT. */
    fun next(nowMs: Long, lastEctMs: Long?): String? {
        if (finished(nowMs)) return null
        if (lastEctMs == null || nowMs - lastEctMs > ECT_MAX_GAP_MS - 2 * commandBudgetMs) return ECT
        return COMMANDS[cursor++ % COMMANDS.size]
    }

    companion object {
        const val DURATION_MS = 20_000L
        const val ECT_MAX_GAP_MS = 2_000L
        /** Tope supuesto por consulta en el clon ELM327 (modo 22 con cambio de cabecera incluido). */
        const val DEFAULT_COMMAND_BUDGET_MS = 500L
        const val FAN = "2203B9"
        const val GEN_FC = "2216E8"
        const val GEN_V = "2216E9"
        const val ECU_V = "0142"
        const val RPM = "010C"
        const val LOAD = "0104"
        const val ECT = "0105"
        val COMMANDS = listOf(FAN, GEN_FC, GEN_V, ECU_V, RPM, LOAD)
    }
}

/** Tasa real de la rafaga a partir de las horas de respuesta: muestras/s por comando y total. */
class BurstRateMeter {
    private val counts = linkedMapOf<String, Int>()
    private var first: Long? = null
    private var last: Long? = null

    fun onResponse(command: String, atMs: Long) {
        counts[command] = (counts[command] ?: 0) + 1
        first = minOf(first ?: atMs, atMs)
        last = maxOf(last ?: atMs, atMs)
    }

    /** Segundos entre la primera y la ultima respuesta; null con menos de dos horas distintas. */
    private fun spanS(): Double? {
        val f = first ?: return null
        val l = last ?: return null
        return if (l > f) (l - f) / 1000.0 else null
    }

    fun total(): Double? = spanS()?.let { counts.values.sum() / it }

    /** Vacio mientras no haya un intervalo medible. */
    fun perCommand(): Map<String, Double> = spanS()?.let { s -> counts.mapValues { it.value / s } } ?: emptyMap()
}
