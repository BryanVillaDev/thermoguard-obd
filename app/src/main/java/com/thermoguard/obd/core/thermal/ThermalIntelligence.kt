package com.thermoguard.obd.core.thermal

import kotlin.math.abs

/**
 * Parametros iniciales del analisis termico. Ninguno es dato de Mazda: son puntos de partida
 * configurables, calibrados con viajes reales del Mazda 3 BL MZR 2.0.
 */
data class ThermalIntelConfig(
    /** Hueco mayor entre lecturas validas: interrupcion de telemetria. */
    val maxGapMs: Long = 5_000,
    val runningRpm: Double = 300.0,
    /** Detenido: velocidad a lo sumo esto. */
    val stoppedKmh: Double = 1.0,
    val movingKmh: Double = 10.0,
    /** Tiempo minimo que un contexto candidato debe sostenerse para reemplazar al actual. */
    val contextHoldMs: Long = 8_000,
    val stationaryAfterMs: Long = 20_000,
    /** Trafico lento: todas las velocidades de esta ventana a lo sumo [crawlMaxKmh]. */
    val crawlMaxKmh: Double = 15.0,
    val crawlWindowMs: Long = 45_000,
    val highLoadPct: Double = 60.0,
    val lowLoadPct: Double = 30.0,
    val warmFromC: Double = 80.0,
    // Recuperaciones
    val recoveryMinDropC: Double = 3.0,
    val recoveryMinPeakC: Double = 85.0,
    val recoveryReRiseC: Double = 2.0,
    val recoveryFlatCloseMs: Long = 120_000,
    /** Recuperacion sin superar esta velocidad: LOW_SPEED_THERMAL_RECOVERY. */
    val lowSpeedRecoveryKmh: Double = 5.0,
    // Ciclo probable del electroventilador
    val fanMinPeakC: Double = 90.0,
    val fanStoppedBeforePeakMs: Long = 30_000,
    val fanMinDropC: Double = 3.0,
    val fanMinDropDurationMs: Long = 20_000,
    val fanMaxRpmRange: Double = 250.0,
    val fanMaxLoadRange: Double = 15.0,
    // Anomalia en ralenti
    val idleAnomalyFromC: Double = 100.0,
    val idleAnomalyRateCPerMin: Double = 2.0,
    val idleAnomalyHoldMs: Long = 30_000,
    val idleNoRecoveryFromC: Double = 103.0,
    val idleNoRecoveryMs: Long = 60_000,
    // Prediccion
    val predictMinRateCPerMin: Double = 0.5,
    val predictMinSamples: Int = 8,
    val predictMinSpanMs: Long = 40_000,
    val predictMaxSpeedRange: Double = 15.0,
    val predictMaxLoadRange: Double = 25.0,
)

enum class DrivingContext(val label: String, val short: String) {
    ENGINE_OFF("Motor apagado", "Apagado"),
    WARMING_UP("Motor calentando", "Calent."),
    STATIONARY_IDLE("Detenido en ralentí", "Ralentí"),
    STOP_AND_GO("Tráfico lento o con paradas", "Tráfico"),
    LOW_LOAD_DRIVING("Conducción con carga baja", "Carga baja"),
    NORMAL_DRIVING("Conducción normal", "Normal"),
    HIGH_LOAD_DRIVING("Motor bajo carga elevada", "Carga alta"),
    LOW_LOAD_COOLING("Recuperación térmica en movimiento", "Enfría"),
    UNKNOWN("Contexto sin datos suficientes", "--"),
}

enum class RecoveryType(val label: String) {
    PASSIVE_COOLING("En movimiento"),
    PROBABLE_FAN_COOLING("Probable ventilador en ralentí"),
    /** A 5 km/h o menos sin cumplir los criterios del ventilador: la causa no se atribuye. */
    LOW_SPEED_THERMAL_RECOVERY("A baja velocidad, causa sin atribuir"),
    MIXED_COOLING("Mixta"),
    UNDETERMINED("Indeterminada"),
}

/** Nivel de evidencia de una inferencia. No es una probabilidad estadistica. */
enum class Evidence(val label: String) { INSUFFICIENT("Insuficiente"), LOW("Baja"), MODERATE("Moderada"), HIGH("Alta") }

enum class SampleQuality { GOOD, PARTIAL, BAD }

/** Una lectura de refrigerante con el contexto del vehiculo en ese instante (null = sin dato fresco). */
data class VehicleInput(
    val t: Long,
    val coolantC: Double?,
    val speedKmh: Double?,
    val rpm: Double?,
    val loadPct: Double?,
    val tpsPct: Double? = null,
)

data class FanInference(val inferred: Boolean, val evidence: Evidence, val reasons: List<String>)

/** Recuperacion termica significativa: del pico al valle posterior. */
data class RecoveryEvent(
    val startC: Double,
    val peakC: Double,
    val minC: Double,
    val peakAt: Long,
    val minAt: Long,
    val durationSec: Double,
    val dropC: Double,
    val coolRateCPerMin: Double,
    val avgSpeedKmh: Double?,
    val avgRpm: Double?,
    val avgLoadPct: Double?,
    val loadRangePct: Double?,
    val rpmRange: Double?,
    val stoppedBeforePeakSec: Double,
    val stoppedFraction: Double,
    val movingFraction: Double,
    val context: DrivingContext,
    val quality: SampleQuality,
    val type: RecoveryType,
    val fan: FanInference,
)

data class IdleStatus(
    val idle: Boolean = false,
    val idleSec: Double = 0.0,
    val startC: Double? = null,
    val riseC: Double? = null,
    val secondsAbove100: Double = 0.0,
    val secondsWithoutRecovery: Double = 0.0,
    val anomaly: Boolean = false,
)

/** Proyeccion valida solo si la tendencia actual continua. */
data class ThermalPrediction(
    val trendCPerMin: Double,
    val warningC: Double,
    val in30sC: Double,
    val in60sC: Double,
    val secondsToWarning: Double?,
    val secondsToCritical: Double?,
)

data class RecoveryCounts(
    val passive: Int = 0,
    val fan: Int = 0,
    val mixed: Int = 0,
    val lowSpeed: Int = 0,
    val undetermined: Int = 0,
    val maxDropC: Double? = null,
    val avgDurationSec: Double? = null,
)

data class ThermalInsight(
    val context: DrivingContext = DrivingContext.UNKNOWN,
    val engineRunning: Boolean? = null,
    val trend30: Double? = null,
    val trend60: Double? = null,
    val idle: IdleStatus = IdleStatus(),
    val prediction: ThermalPrediction? = null,
    val recovering: Boolean = false,
    val counts: RecoveryCounts = RecoveryCounts(),
    val lastRecovery: RecoveryEvent? = null,
    /** Ultimo ciclo probable del ventilador en la sesion (solo inferido, nunca confirmado). */
    val lastFanCycle: RecoveryEvent? = null,
    val fanCycles: Int = 0,
)

object Robust {
    /**
     * Pendiente de Theil-Sen en °C/min: mediana de las pendientes entre pares; insensible a lecturas sueltas.
     * Solo pares separados por al menos la mitad de la ventana: el PID 0105 es entero y, con subidas lentas,
     * los pares dentro del mismo escalon (pendiente 0) dominarian la mediana.
     */
    fun theilSen(points: List<Pair<Long, Double>>): Double? {
        if (points.size < 4) return null
        val minDt = (points.last().first - points.first().first) / 2
        val slopes = ArrayList<Double>(points.size * (points.size - 1) / 2)
        for (i in points.indices) for (j in i + 1 until points.size) {
            val dt = points[j].first - points[i].first
            if (dt > 0 && dt >= minDt) slopes += (points[j].second - points[i].second) / (dt / 60_000.0)
        }
        return median(slopes)
    }

    fun median(v: List<Double>): Double? = percentile(v, 50.0)

    /** Percentil con interpolacion lineal. */
    fun percentile(v: List<Double>, p: Double): Double? {
        if (v.isEmpty()) return null
        val s = v.sorted()
        val r = (p / 100.0) * (s.size - 1)
        val lo = r.toInt()
        val hi = minOf(lo + 1, s.size - 1)
        return s[lo] + (s[hi] - s[lo]) * (r - lo)
    }

    /** Desviacion absoluta mediana. */
    fun mad(v: List<Double>): Double? {
        val m = median(v) ?: return null
        return median(v.map { abs(it - m) })
    }
}

/** Clasifica el contexto de conduccion con ventanas de tiempo e histeresis. */
class DrivingContextEngine(private val cfg: ThermalIntelConfig = ThermalIntelConfig()) {
    private val window = ArrayDeque<VehicleInput>()
    private var warm = false
    private var candidate: DrivingContext? = null
    private var candidateSince = 0L

    var current = DrivingContext.UNKNOWN
        private set

    fun reset() { window.clear(); warm = false; candidate = null; current = DrivingContext.UNKNOWN }

    fun update(s: VehicleInput, trend60: Double?): DrivingContext {
        window.addLast(s)
        while (window.isNotEmpty() && s.t - window.first().t > 90_000) window.removeFirst()
        s.coolantC?.let { if (it >= cfg.warmFromC) warm = true }
        val raw = raw(s, trend60)
        when {
            raw == current -> candidate = null
            // Apagado y sin datos no esperan: el resto del analisis depende de saberlo ya.
            raw == DrivingContext.ENGINE_OFF || raw == DrivingContext.UNKNOWN || current == DrivingContext.UNKNOWN -> {
                current = raw; candidate = null
            }
            candidate != raw -> { candidate = raw; candidateSince = s.t }
            s.t - candidateSince >= cfg.contextHoldMs -> { current = raw; candidate = null }
        }
        return current
    }

    private fun raw(s: VehicleInput, trend60: Double?): DrivingContext {
        val rpm = s.rpm
        val speed = s.speedKmh
        if (rpm == null || speed == null) return DrivingContext.UNKNOWN
        if (rpm < cfg.runningRpm) return DrivingContext.ENGINE_OFF
        if (!warm) return DrivingContext.WARMING_UP
        fun last(ms: Long) = window.filter { s.t - it.t <= ms }
        val recentSpeeds = last(cfg.stationaryAfterMs).mapNotNull { it.speedKmh }
        if (speed <= cfg.stoppedKmh && recentSpeeds.all { it <= cfg.stoppedKmh } &&
            window.first().t <= s.t - cfg.stationaryAfterMs) return DrivingContext.STATIONARY_IDLE
        val speeds90 = window.mapNotNull { it.speedKmh }
        if (speeds90.isNotEmpty() && speeds90.min() <= 3 && speeds90.max() >= 15 && speeds90.average() < 25) {
            return DrivingContext.STOP_AND_GO
        }
        // Velocidad persistentemente baja (avance a paso de trafico): no es conduccion normal.
        val crawl = last(cfg.crawlWindowMs).mapNotNull { it.speedKmh }
        if (window.first().t <= s.t - cfg.crawlWindowMs && crawl.isNotEmpty() && crawl.max() <= cfg.crawlMaxKmh) {
            return DrivingContext.STOP_AND_GO
        }
        if (speed <= cfg.stoppedKmh) return DrivingContext.STATIONARY_IDLE
        val load = Robust.median(last(30_000).mapNotNull { it.loadPct })
        return when {
            load == null -> DrivingContext.NORMAL_DRIVING
            load >= cfg.highLoadPct -> DrivingContext.HIGH_LOAD_DRIVING
            load <= cfg.lowLoadPct && trend60 != null && trend60 <= -1.0 -> DrivingContext.LOW_LOAD_COOLING
            load <= cfg.lowLoadPct -> DrivingContext.LOW_LOAD_DRIVING
            else -> DrivingContext.NORMAL_DRIVING
        }
    }
}

/**
 * Criterios del ciclo probable del electroventilador. Se aplica a una recuperacion ya cerrada.
 * Nunca confirma: OBD-II generico no informa el funcionamiento fisico del ventilador.
 */
object FanCycleInferenceEngine {
    fun evaluate(e: RecoveryEvent, cfg: ThermalIntelConfig = ThermalIntelConfig(), sawtooth: Boolean = false): FanInference {
        val fails = buildList {
            if (e.quality == SampleQuality.BAD) add("telemetría interrumpida")
            if (e.avgRpm == null || e.avgRpm < cfg.runningRpm) add("sin RPM válidas de motor encendido")
            if (e.stoppedFraction < 1.0) add("el vehículo se movió durante el descenso")
            if (e.stoppedBeforePeakSec * 1000 < cfg.fanStoppedBeforePeakMs) add("menos de ${cfg.fanStoppedBeforePeakMs / 1000} s detenido antes del pico")
            if (e.peakC < cfg.fanMinPeakC) add("pico bajo ${cfg.fanMinPeakC.toInt()} °C")
            if (e.dropC < cfg.fanMinDropC) add("descenso menor a ${cfg.fanMinDropC.toInt()} °C")
            if (e.durationSec * 1000 < cfg.fanMinDropDurationMs) add("descenso de menos de ${cfg.fanMinDropDurationMs / 1000} s")
            if (e.rpmRange != null && e.rpmRange > cfg.fanMaxRpmRange) add("RPM inestables")
            if (e.loadRangePct != null && e.loadRangePct > cfg.fanMaxLoadRange) add("la carga del motor cambió")
        }
        if (fails.isNotEmpty()) return FanInference(false, Evidence.INSUFFICIENT, fails)
        val evidence = when {
            e.loadRangePct == null || e.quality != SampleQuality.GOOD -> Evidence.LOW
            sawtooth || (e.dropC >= 4.0 && e.stoppedBeforePeakSec >= 60) -> Evidence.HIGH
            else -> Evidence.MODERATE
        }
        return FanInference(true, evidence, emptyList())
    }
}

/** Separa recuperaciones termicas por contexto. Un solo seguimiento de pico y valle. */
class ThermalRecoveryEngine(private val cfg: ThermalIntelConfig = ThermalIntelConfig()) {
    private data class Pt(val s: VehicleInput, val c: Double, val ctx: DrivingContext)

    private val buffer = ArrayDeque<Pt>()
    private var peak: Pt? = null
    private var trough: Pt? = null
    private var riseFrom = 0L
    private var stoppedSince: Long? = null
    private var lastFanStopId = -1L
    private var stopId = 0L

    val recovering get() = trough != null

    fun reset() { buffer.clear(); peak = null; trough = null; stoppedSince = null }

    /** Devuelve la recuperacion que se cierra con esta lectura, si alguna. */
    fun onSample(s: VehicleInput, ctx: DrivingContext): RecoveryEvent? {
        val c = s.coolantC ?: return null
        val prev = buffer.lastOrNull()
        var closed: RecoveryEvent? = null
        if (prev != null && s.t - prev.s.t > cfg.maxGapMs) closed = interrupt()
        val p = Pt(s, c, ctx)
        buffer.addLast(p)
        while (buffer.isNotEmpty() && s.t - buffer.first().s.t > 20 * 60_000L) buffer.removeFirst()
        val stopped = s.speedKmh != null && s.speedKmh <= cfg.stoppedKmh && (s.rpm ?: 0.0) >= cfg.runningRpm
        if (stopped) { if (stoppedSince == null) { stoppedSince = s.t; stopId++ } } else stoppedSince = null

        val pk = peak
        val tr = trough
        when {
            pk == null -> { peak = p; riseFrom = s.t }
            tr == null -> when {
                c >= pk.c -> peak = p
                c <= pk.c - cfg.recoveryMinDropC -> trough = p
            }
            c < tr.c -> trough = p
            c >= tr.c + cfg.recoveryReRiseC || s.t - tr.s.t >= cfg.recoveryFlatCloseMs -> {
                closed = close(false) ?: closed
                peak = p; riseFrom = tr.s.t
            }
        }
        return closed
    }

    /** Desconexion, motor apagado o hueco: lo que estaba en curso se cierra como incompleto. */
    fun interrupt(): RecoveryEvent? {
        val e = if (trough != null) close(true) else null
        peak = null; trough = null; stoppedSince = null
        return e
    }

    private fun close(interrupted: Boolean): RecoveryEvent? {
        val pk = peak ?: return null
        val tr = trough ?: return null
        trough = null
        if (pk.c < cfg.recoveryMinPeakC) return null
        val during = buffer.filter { it.s.t in pk.s.t..tr.s.t }
        val window = buffer.filter { it.s.t in (pk.s.t - 30_000)..tr.s.t }
        val gaps = during.zipWithNext().any { (a, b) -> b.s.t - a.s.t > cfg.maxGapMs }
        val speeds = during.mapNotNull { it.s.speedKmh }
        val rpms = window.mapNotNull { it.s.rpm }
        val loads = window.mapNotNull { it.s.loadPct }
        // Cortada despues de que el descenso ya se habia asentado: el descenso es valido, pero la calidad
        // queda parcial (un corte nunca alimenta el aprendizaje del ventilador).
        val settled = interrupted && (buffer.lastOrNull()?.s?.t ?: tr.s.t) - tr.s.t >= cfg.fanMinDropDurationMs
        val quality = when {
            (interrupted && !settled) || gaps || during.size < 3 -> SampleQuality.BAD
            settled -> SampleQuality.PARTIAL
            during.any { it.s.speedKmh == null || it.s.rpm == null } -> SampleQuality.PARTIAL
            else -> SampleQuality.GOOD
        }
        // Detenido de forma continua hasta el pico, con motor encendido.
        val stoppedBefore = run {
            var since = pk.s.t
            for (q in buffer.reversed()) {
                if (q.s.t > pk.s.t) continue
                val st = q.s.speedKmh != null && q.s.speedKmh <= cfg.stoppedKmh && (q.s.rpm ?: 0.0) >= cfg.runningRpm
                if (!st) break
                since = q.s.t
            }
            (pk.s.t - since) / 1000.0
        }
        val duration = (tr.s.t - pk.s.t) / 1000.0
        val drop = pk.c - tr.c
        val stoppedFrac = if (speeds.isEmpty()) 0.0 else speeds.count { it <= cfg.stoppedKmh } / speeds.size.toDouble()
        val movingFrac = if (speeds.isEmpty()) 0.0 else speeds.count { it >= cfg.movingKmh } / speeds.size.toDouble()
        val ctx = during.groupingBy { it.ctx }.eachCount().maxByOrNull { it.value }?.key ?: DrivingContext.UNKNOWN
        val startC = buffer.filter { it.s.t in riseFrom..pk.s.t }.minOfOrNull { it.c } ?: pk.c
        val base = RecoveryEvent(
            startC = startC, peakC = pk.c, minC = tr.c, peakAt = pk.s.t, minAt = tr.s.t,
            durationSec = duration, dropC = drop,
            coolRateCPerMin = if (duration > 0) drop / (duration / 60.0) else 0.0,
            avgSpeedKmh = speeds.takeIf { it.isNotEmpty() }?.average(),
            avgRpm = during.mapNotNull { it.s.rpm }.takeIf { it.isNotEmpty() }?.average(),
            avgLoadPct = during.mapNotNull { it.s.loadPct }.takeIf { it.isNotEmpty() }?.average(),
            loadRangePct = loads.takeIf { it.size >= 2 }?.let { it.max() - it.min() },
            rpmRange = rpms.takeIf { it.size >= 2 }?.let { it.max() - it.min() },
            stoppedBeforePeakSec = stoppedBefore,
            stoppedFraction = stoppedFrac,
            movingFraction = movingFrac,
            context = ctx,
            quality = quality,
            type = RecoveryType.UNDETERMINED,
            fan = FanInference(false, Evidence.INSUFFICIENT, emptyList()),
        )
        // Segundo ciclo en la misma detencion: diente de sierra, mas evidencia.
        val sameStop = stoppedSince != null && lastFanStopId == stopId
        val fan = FanCycleInferenceEngine.evaluate(base, cfg, sawtooth = sameStop)
        if (fan.inferred) lastFanStopId = stopId
        val type = when {
            quality == SampleQuality.BAD || during.size < 4 -> RecoveryType.UNDETERMINED
            fan.inferred -> RecoveryType.PROBABLE_FAN_COOLING
            movingFrac >= 0.8 -> RecoveryType.PASSIVE_COOLING
            speeds.isNotEmpty() && speeds.max() <= cfg.lowSpeedRecoveryKmh -> RecoveryType.LOW_SPEED_THERMAL_RECOVERY
            stoppedFrac >= 0.9 -> RecoveryType.UNDETERMINED
            else -> RecoveryType.MIXED_COOLING
        }
        return base.copy(type = type, fan = fan)
    }
}

/** Ralenti: temperatura que sigue subiendo sin la recuperacion esperable. Alerta antes de completar un ciclo. */
class IdleThermalAnomalyDetector(private val cfg: ThermalIntelConfig = ThermalIntelConfig()) {
    private var since: Long? = null
    private var startC: Double? = null
    private var localMax: Double? = null
    private var lastRecoveryAt = 0L
    private var risingSince: Long? = null
    private var above100 = 0.0
    private var lastT: Long? = null

    var status = IdleStatus()
        private set

    fun reset() { since = null; startC = null; localMax = null; risingSince = null; above100 = 0.0; lastT = null; status = IdleStatus() }

    /** [noRecoveryFromC]: temperatura a partir de la cual se esperaria una recuperacion (nunca mayor a la de configuracion). */
    fun onSample(s: VehicleInput, trend30: Double?, noRecoveryFromC: Double = cfg.idleNoRecoveryFromC): IdleStatus {
        val c = s.coolantC
        val idle = c != null && s.speedKmh != null && s.speedKmh <= cfg.stoppedKmh && (s.rpm ?: 0.0) >= cfg.runningRpm
        if (!idle) { reset(); return status }
        c!!
        val t0 = since ?: s.t.also { since = it; startC = c; localMax = c; lastRecoveryAt = s.t }
        lastT?.let { if (c >= cfg.idleAnomalyFromC) above100 += ((s.t - it) / 1000.0).coerceIn(0.0, 5.0) }
        lastT = s.t
        val mx = localMax ?: c
        if (c <= mx - 2.0) { lastRecoveryAt = s.t; localMax = c } else localMax = maxOf(mx, c)
        risingSince = if (trend30 != null && trend30 > cfg.idleAnomalyRateCPerMin && c >= cfg.idleAnomalyFromC) (risingSince ?: s.t) else null
        val sustainedRise = risingSince?.let { s.t - it >= cfg.idleAnomalyHoldMs } ?: false
        val noRecovery = c >= minOf(noRecoveryFromC, cfg.idleNoRecoveryFromC) && s.t - lastRecoveryAt >= cfg.idleNoRecoveryMs &&
            trend30 != null && trend30 >= 0.5
        status = IdleStatus(
            idle = true,
            idleSec = (s.t - t0) / 1000.0,
            startC = startC,
            riseC = startC?.let { c - it },
            secondsAbove100 = above100,
            secondsWithoutRecovery = (s.t - lastRecoveryAt) / 1000.0,
            anomaly = sustainedRise || noRecovery,
        )
        return status
    }
}

/** Proyeccion por regresion robusta; solo con tendencia positiva sostenida y contexto estable. */
object ThermalPredictor {
    fun predict(
        window: List<VehicleInput>,
        contexts: List<DrivingContext>,
        trend30: Double?,
        warningC: Double,
        criticalC: Double,
        cfg: ThermalIntelConfig = ThermalIntelConfig(),
    ): ThermalPrediction? {
        val pts = window.mapNotNull { s -> s.coolantC?.let { s.t to it } }
        if (pts.size < cfg.predictMinSamples || pts.last().first - pts.first().first < cfg.predictMinSpanMs) return null
        if (contexts.distinct().size > 1) return null
        val speeds = window.mapNotNull { it.speedKmh }
        val loads = window.mapNotNull { it.loadPct }
        if (speeds.size >= 2 && speeds.max() - speeds.min() > cfg.predictMaxSpeedRange) return null
        if (loads.size >= 2 && loads.max() - loads.min() > cfg.predictMaxLoadRange) return null
        val trend = Robust.theilSen(pts) ?: return null
        if (trend < cfg.predictMinRateCPerMin || trend30 == null || trend30 <= 0.3) return null
        val c = pts.last().second
        fun secondsTo(target: Double) = if (c < target) (target - c) / trend * 60.0 else null
        return ThermalPrediction(trend, warningC, c + trend * 0.5, c + trend, secondsTo(warningC), secondsTo(criticalC))
    }
}

/** Fachada: alimenta los motores con cada lectura y arma el estado para la UI, el CSV y el aprendizaje. */
class ThermalIntelligence(
    val cfg: ThermalIntelConfig = ThermalIntelConfig(),
    var thermal: ThermalConfig = ThermalConfig(),
) {
    private val contextEngine = DrivingContextEngine(cfg)
    private val recovery = ThermalRecoveryEngine(cfg)
    private val idle = IdleThermalAnomalyDetector(cfg)
    private val recent = ArrayDeque<Pair<VehicleInput, DrivingContext>>()
    private var lastValidAt: Long? = null
    private var events = mutableListOf<RecoveryEvent>()
    private var lastFan: RecoveryEvent? = null

    /** Referencia aprendida que puede adelantar (nunca retrasar) la alerta por falta de recuperacion. */
    var learnedNoRecoveryFromC: Double? = null

    var insight = ThermalInsight()
        private set

    fun reset() {
        contextEngine.reset(); recovery.reset(); idle.reset(); recent.clear()
        lastValidAt = null; events = mutableListOf(); lastFan = null; insight = ThermalInsight()
    }

    data class Update(val insight: ThermalInsight, val closed: RecoveryEvent?, val anomalyStarted: Boolean)

    fun onSample(s: VehicleInput): Update {
        val wasAnomaly = insight.idle.anomaly
        val pts60 = recent.mapNotNull { (v, _) -> v.coolantC?.let { v.t to it } }.filter { s.t - it.first <= 60_000 }
        val trend60 = Robust.theilSen(pts60 + listOfNotNull(s.coolantC?.let { s.t to it }))
        val ctx = contextEngine.update(s, trend60)
        recent.addLast(s to ctx)
        while (recent.isNotEmpty() && s.t - recent.first().first.t > 60_000) recent.removeFirst()
        val valid = recent.filter { it.first.coolantC != null }
        val trend30 = Robust.theilSen(valid.filter { s.t - it.first.t <= 30_000 }.map { it.first.t to it.first.coolantC!! })
            ?.takeIf { valid.count { s.t - it.first.t <= 30_000 } >= 6 }
        val t60 = trend60?.takeIf { valid.size >= 8 }

        var closed: RecoveryEvent? = null
        if (ctx == DrivingContext.ENGINE_OFF) closed = recovery.interrupt()
        else if (s.coolantC != null) closed = recovery.onSample(s, ctx)
        if (s.coolantC != null) lastValidAt = s.t
        closed?.let { register(it) }

        val idleStatus = idle.onSample(s, trend30, learnedNoRecoveryFromC ?: cfg.idleNoRecoveryFromC)
        val w60 = valid.filter { s.t - it.first.t <= 60_000 }
        val prediction = ThermalPredictor.predict(w60.map { it.first }, w60.map { it.second }, trend30, thermal.warningFromC, thermal.criticalFromC, cfg)
        insight = build(ctx, s, trend30, t60, idleStatus, prediction)
        return Update(insight, closed, idleStatus.anomaly && !wasAnomaly)
    }

    /** Perdida de conexion o de datos: lo que estaba en curso queda incompleto y sin prediccion. */
    fun onInterruption(): RecoveryEvent? {
        val e = recovery.interrupt()
        e?.let { register(it) }
        idle.reset()
        recent.clear()
        insight = insight.copy(prediction = null, idle = IdleStatus(), recovering = false, trend30 = null, trend60 = null,
            counts = counts(), lastRecovery = events.lastOrNull(), lastFanCycle = lastFan, fanCycles = fanCount())
        return e
    }

    /** Sin lecturas recientes: la prediccion se cancela; un hueco largo interrumpe el seguimiento. */
    fun tick(now: Long): RecoveryEvent? {
        val last = lastValidAt ?: return null
        if (now - last > cfg.maxGapMs && (insight.prediction != null || recovery.recovering)) return onInterruption()
        return null
    }

    private fun register(e: RecoveryEvent) {
        events.add(e)
        if (e.type == RecoveryType.PROBABLE_FAN_COOLING) lastFan = e
    }

    private fun fanCount() = events.count { it.type == RecoveryType.PROBABLE_FAN_COOLING }

    private fun counts() = RecoveryCounts(
        passive = events.count { it.type == RecoveryType.PASSIVE_COOLING },
        fan = fanCount(),
        mixed = events.count { it.type == RecoveryType.MIXED_COOLING },
        lowSpeed = events.count { it.type == RecoveryType.LOW_SPEED_THERMAL_RECOVERY },
        undetermined = events.count { it.type == RecoveryType.UNDETERMINED },
        maxDropC = events.maxOfOrNull { it.dropC },
        avgDurationSec = events.takeIf { it.isNotEmpty() }?.map { it.durationSec }?.average(),
    )

    private fun build(ctx: DrivingContext, s: VehicleInput, t30: Double?, t60: Double?, idle: IdleStatus, p: ThermalPrediction?) = ThermalInsight(
        context = ctx,
        engineRunning = s.rpm?.let { it >= cfg.runningRpm },
        trend30 = t30,
        trend60 = t60,
        idle = idle,
        prediction = p,
        recovering = recovery.recovering,
        counts = counts(),
        lastRecovery = events.lastOrNull(),
        lastFanCycle = lastFan,
        fanCycles = fanCount(),
    )
}
