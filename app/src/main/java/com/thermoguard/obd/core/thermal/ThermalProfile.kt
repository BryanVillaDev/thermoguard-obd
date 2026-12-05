package com.thermoguard.obd.core.thermal

/** Observacion aprendida de una sesion real. [kind] y [context] se guardan como texto en Room. */
data class ThermalObservation(val sessionId: Long, val at: Long, val kind: String, val context: String?, val value: Double)

object ObservationKind {
    /** Mediana del refrigerante en un bloque de 60 s con contexto estable. */
    const val CONTEXT_TEMP = "CONTEXT_TEMP"
    /** Tendencia positiva en ralenti sin recuperacion (°C/min). */
    const val IDLE_WARM_RATE = "IDLE_WARM_RATE"
    const val FAN_PEAK = "FAN_PEAK"
    const val FAN_TROUGH = "FAN_TROUGH"
    const val FAN_RECOVERY_SEC = "FAN_RECOVERY_SEC"
    const val FAN_COOL_RATE = "FAN_COOL_RATE"
}

data class RobustStat(val n: Int, val p10: Double, val p50: Double, val p90: Double, val p95: Double, val mad: Double) {
    companion object {
        fun of(v: List<Double>): RobustStat? = if (v.isEmpty()) null else RobustStat(
            v.size, Robust.percentile(v, 10.0)!!, Robust.percentile(v, 50.0)!!, Robust.percentile(v, 90.0)!!,
            Robust.percentile(v, 95.0)!!, Robust.mad(v)!!,
        )
    }
}

/**
 * Comportamiento termico aprendido del vehiculo. Solo describe: nunca cambia los umbrales de seguridad
 * ni hace normal una temperatura peligrosa.
 */
data class VehicleThermalProfile(
    val moving: RobustStat? = null,
    val idle: RobustStat? = null,
    val highLoad: RobustStat? = null,
    val lowLoad: RobustStat? = null,
    val byContext: Map<DrivingContext, RobustStat> = emptyMap(),
    val idleWarmRate: RobustStat? = null,
    val fanPeak: RobustStat? = null,
    val fanTrough: RobustStat? = null,
    val fanRecoverySec: RobustStat? = null,
    val fanCoolRate: RobustStat? = null,
    val fanCycles: Int = 0,
    val fanSessions: Int = 0,
) {
    /** Referencia del ventilador: al menos 5 ciclos validos en 3 sesiones distintas. */
    val fanReady get() = fanCycles >= MIN_FAN_CYCLES && fanSessions >= MIN_FAN_SESSIONS

    companion object {
        const val MIN_FAN_CYCLES = 5
        const val MIN_FAN_SESSIONS = 3

        private val MOVING = setOf(DrivingContext.STOP_AND_GO, DrivingContext.LOW_LOAD_DRIVING, DrivingContext.NORMAL_DRIVING,
            DrivingContext.HIGH_LOAD_DRIVING, DrivingContext.LOW_LOAD_COOLING)

        fun build(obs: List<ThermalObservation>): VehicleThermalProfile {
            val ctxTemps = obs.filter { it.kind == ObservationKind.CONTEXT_TEMP }
                .mapNotNull { o -> DrivingContext.entries.find { it.name == o.context }?.let { it to o.value } }
            fun temps(set: Set<DrivingContext>) = RobustStat.of(ctxTemps.filter { it.first in set }.map { it.second })
            fun kind(k: String) = obs.filter { it.kind == k }
            val peaks = kind(ObservationKind.FAN_PEAK)
            return VehicleThermalProfile(
                moving = temps(MOVING),
                idle = temps(setOf(DrivingContext.STATIONARY_IDLE)),
                highLoad = temps(setOf(DrivingContext.HIGH_LOAD_DRIVING)),
                lowLoad = temps(setOf(DrivingContext.LOW_LOAD_DRIVING, DrivingContext.LOW_LOAD_COOLING)),
                byContext = ctxTemps.groupBy({ it.first }, { it.second }).mapValues { RobustStat.of(it.value)!! },
                idleWarmRate = RobustStat.of(kind(ObservationKind.IDLE_WARM_RATE).map { it.value }),
                fanPeak = RobustStat.of(peaks.map { it.value }),
                fanTrough = RobustStat.of(kind(ObservationKind.FAN_TROUGH).map { it.value }),
                fanRecoverySec = RobustStat.of(kind(ObservationKind.FAN_RECOVERY_SEC).map { it.value }),
                fanCoolRate = RobustStat.of(kind(ObservationKind.FAN_COOL_RATE).map { it.value }),
                fanCycles = peaks.size,
                fanSessions = peaks.map { it.sessionId }.distinct().size,
            )
        }

        /**
         * Observaciones de un ciclo probable del ventilador. Solo ciclos con evidencia moderada o alta,
         * muestras buenas y pico bajo la advertencia: un ciclo anormal no se aprende.
         */
        fun fanObservations(sessionId: Long, e: RecoveryEvent, warningC: Double): List<ThermalObservation> {
            if (e.type != RecoveryType.PROBABLE_FAN_COOLING || e.fan.evidence < Evidence.MODERATE ||
                e.quality != SampleQuality.GOOD || e.peakC >= warningC) return emptyList()
            return listOf(
                ThermalObservation(sessionId, e.peakAt, ObservationKind.FAN_PEAK, null, e.peakC),
                ThermalObservation(sessionId, e.minAt, ObservationKind.FAN_TROUGH, null, e.minC),
                ThermalObservation(sessionId, e.minAt, ObservationKind.FAN_RECOVERY_SEC, null, e.durationSec),
                ThermalObservation(sessionId, e.minAt, ObservationKind.FAN_COOL_RATE, null, e.coolRateCPerMin),
            )
        }
    }
}

/**
 * Junta bloques de 60 s con contexto estable para aprender temperaturas habituales. Un bloque se
 * descarta entero si tuvo huecos, cambio de contexto, anomalia, temperatura de advertencia o mas,
 * motor apagado o calentamiento.
 */
class ProfileBlockCollector(private val sessionId: Long, private val warningC: Double, private val maxGapMs: Long = 5_000) {
    private var start: Long? = null
    private var ctx: DrivingContext? = null
    private val temps = mutableListOf<Double>()
    private var lastT = 0L
    private var spoiled = false

    fun onSample(s: VehicleInput, insight: ThermalInsight): List<ThermalObservation> {
        val c = s.coolantC ?: return emptyList()
        val k = insight.context
        val excluded = k in setOf(DrivingContext.ENGINE_OFF, DrivingContext.WARMING_UP, DrivingContext.UNKNOWN)
        if (start == null || k != ctx || s.t - lastT > maxGapMs || excluded) {
            reset(s.t, k)
            if (excluded) spoiled = true
        }
        lastT = s.t
        if (c >= warningC || insight.idle.anomaly) spoiled = true
        temps += c
        if (s.t - start!! < 60_000) return emptyList()
        val out = if (!spoiled && temps.size >= 10) buildList {
            add(ThermalObservation(sessionId, s.t, ObservationKind.CONTEXT_TEMP, k.name, Robust.median(temps)!!))
            val t60 = insight.trend60
            if (k == DrivingContext.STATIONARY_IDLE && t60 != null && t60 > 0 && !insight.recovering) {
                add(ThermalObservation(sessionId, s.t, ObservationKind.IDLE_WARM_RATE, k.name, t60))
            }
        } else emptyList()
        reset(s.t, k)
        return out
    }

    private fun reset(t: Long, k: DrivingContext) { start = t; ctx = k; temps.clear(); spoiled = false }
}
