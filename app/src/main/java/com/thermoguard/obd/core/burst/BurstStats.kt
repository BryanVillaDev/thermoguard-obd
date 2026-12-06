package com.thermoguard.obd.core.burst

/**
 * Una respuesta registrada en la ventana de la rafaga. [value] decodificado (null si no se pudo), [rawHex]
 * la trama original y [ageMs] la edad del dato al registrarlo, la que entregue quien registra.
 */
data class BurstSample(val atMs: Long, val command: String, val value: Double?, val rawHex: String?, val ageMs: Long?)

/**
 * Deltas: media de los 10 s posteriores menos media de los 5 s previos. Caidas de voltaje: media previa
 * menos minimo posterior (positivo = bajo). Null si falta alguno de los dos lados.
 */
data class BurstStats(
    val genFcDeltaPct: Double?,
    val loadDeltaPct: Double?,
    val ecuVoltDropV: Double?,
    val genVoltDropV: Double?,
    val rpmDelta: Double?,
)

object BurstStatsCalc {
    const val PRE_MS = 5_000L
    const val POST_MS = 10_000L

    /** Previos: [evento - 5 s, evento). Posteriores: [evento, evento + 10 s]. */
    fun compute(eventAtMs: Long, samples: List<BurstSample>): BurstStats {
        fun side(cmd: String, pre: Boolean) = samples.filter { s ->
            s.command == cmd && s.value != null && !s.value.isNaN() &&
                if (pre) s.atMs in (eventAtMs - PRE_MS) until eventAtMs else s.atMs in eventAtMs..(eventAtMs + POST_MS)
        }.map { it.value!! }

        fun delta(cmd: String): Double? {
            val a = side(cmd, true).takeIf { it.isNotEmpty() } ?: return null
            val b = side(cmd, false).takeIf { it.isNotEmpty() } ?: return null
            return b.average() - a.average()
        }

        fun drop(cmd: String): Double? {
            val a = side(cmd, true).takeIf { it.isNotEmpty() } ?: return null
            val b = side(cmd, false).minOrNull() ?: return null
            return a.average() - b
        }

        return BurstStats(
            genFcDeltaPct = delta(BurstPlan.GEN_FC),
            loadDeltaPct = delta(BurstPlan.LOAD),
            ecuVoltDropV = drop(BurstPlan.ECU_V),
            genVoltDropV = drop(BurstPlan.GEN_V),
            rpmDelta = delta(BurstPlan.RPM),
        )
    }
}
