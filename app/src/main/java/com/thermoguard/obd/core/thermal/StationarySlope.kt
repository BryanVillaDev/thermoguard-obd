package com.thermoguard.obd.core.thermal

/**
 * Una lectura con su timestamp real (ms). Null = sin dato (nunca un 0 inventado).
 * [iatC] es el PID 010F; [fanDemandPct] es la demanda de la PCM al ventilador (2203B9).
 */
data class StationarySample(
    val t: Long,
    val ectC: Double?,
    val speedKmh: Double?,
    val iatC: Double? = null,
    val fanDemandPct: Double? = null,
)

/**
 * Criterio de cobertura de una ventana (valores iniciales, configurables):
 * - todas las lecturas de la ventana con velocidad conocida estan en 0 (una sola > 0 la descarta);
 * - los puntos usados tienen ECT y velocidad 0 (una lectura sin velocidad no se usa: no se sabe si estaba detenido);
 * - al menos [minPoints] puntos, el primero y el ultimo separados al menos [minCoverage] de la ventana,
 *   y ningun hueco entre puntos consecutivos mayor que [maxGapMs].
 */
data class StationarySlopeConfig(
    val minCoverage: Double = 0.8,
    val maxGapMs: Long = 5_000,
    val minPoints: Int = 5,
)

enum class FanDemandGroup { ZERO, ACTIVE }

/**
 * Pendiente de ECT de una ventana en parado. [normalizedPerMin] = pendiente / (ECT media - IAT media), en 1/min;
 * null si falta IAT o la diferencia es <= 0. [fanGroup] null si no hubo dato de demanda o la ventana mezcla 0 y > 0.
 */
data class SlopeWindow(
    val startMs: Long,
    val endMs: Long,
    val windowMs: Long,
    val points: Int,
    val slopeCPerMin: Double,
    val meanEctC: Double,
    val meanIatC: Double?,
    val normalizedPerMin: Double?,
    val fanGroup: FanDemandGroup?,
)

/** Estadisticas de un grupo de ventanas. Las de la normalizada solo cuentan ventanas con IAT ([normalizedCount]). */
data class SlopeGroupStats(
    val count: Int,
    val meanCPerMin: Double?,
    val medianCPerMin: Double?,
    val normalizedCount: Int,
    val meanNormalizedPerMin: Double?,
    val medianNormalizedPerMin: Double?,
)

/** Agregado de la sesion por demanda del ventilador. Las ventanas sin grupo quedan en [windows] pero fuera de los grupos. */
data class SessionSlopes(
    val windowMs: Long,
    val zeroDemand: SlopeGroupStats,
    val activeDemand: SlopeGroupStats,
    val windows: List<SlopeWindow>,
)

object StationarySlope {
    const val WINDOW_30S = 30_000L
    const val WINDOW_60S = 60_000L

    /**
     * Pendiente por minimos cuadrados en °C/min sobre (timestamp ms, valor). Null con menos de 2 puntos o sin dispersion
     * en el tiempo. Mismo calculo que ThermalAnalysisEngine.trend(), que es privado a su ventana.
     */
    fun leastSquares(points: List<Pair<Long, Double>>): Double? {
        if (points.size < 2) return null
        val t0 = points.first().first
        val mx = points.sumOf { (it.first - t0) / 60_000.0 } / points.size
        val my = points.sumOf { it.second } / points.size
        var num = 0.0
        var den = 0.0
        for ((t, y) in points) {
            val dx = (t - t0) / 60_000.0 - mx
            num += dx * (y - my)
            den += dx * dx
        }
        return if (den == 0.0) null else num / den
    }

    /**
     * Ventanas en parado sin solaparse, en orden. Cada una empieza en una lectura utilizable; si no cumple la cobertura,
     * se prueba desde la siguiente lectura utilizable; si cumple, la siguiente empieza donde esta termina.
     * [samples] debe venir ordenado por tiempo.
     */
    fun windows(samples: List<StationarySample>, windowMs: Long, cfg: StationarySlopeConfig = StationarySlopeConfig()): List<SlopeWindow> {
        val out = mutableListOf<SlopeWindow>()
        var i = 0
        while (i < samples.size) {
            if (!usable(samples[i])) { i++; continue }
            val end = samples[i].t + windowMs
            var j = i
            while (j < samples.size && samples[j].t <= end) j++
            val w = evaluate(samples.subList(i, j), samples[i].t, windowMs, cfg)
            if (w == null) { i++; continue }
            out += w
            i = j - 1 // la ultima lectura de esta ventana abre la siguiente (avanza: una ventana valida tiene >= 2 puntos)
        }
        return out
    }

    /** Pendiente de una ventana ya recortada; null si no cumple el criterio de cobertura. */
    private fun evaluate(win: List<StationarySample>, start: Long, windowMs: Long, cfg: StationarySlopeConfig): SlopeWindow? {
        if (win.any { (it.speedKmh ?: 0.0) != 0.0 }) return null
        val pts = win.filter(::usable)
        if (pts.size < cfg.minPoints) return null
        if (pts.last().t - pts.first().t < cfg.minCoverage * windowMs) return null
        if (pts.zipWithNext().any { (a, b) -> b.t - a.t > cfg.maxGapMs }) return null
        val slope = leastSquares(pts.map { it.t to it.ectC!! }) ?: return null
        val meanEct = pts.sumOf { it.ectC!! } / pts.size
        val iats = pts.mapNotNull { it.iatC }
        val meanIat = if (iats.isEmpty()) null else iats.average()
        val fans = pts.mapNotNull { it.fanDemandPct }
        val group = when {
            fans.isEmpty() -> null
            fans.all { it == 0.0 } -> FanDemandGroup.ZERO
            fans.all { it > 0.0 } -> FanDemandGroup.ACTIVE
            else -> null
        }
        return SlopeWindow(
            startMs = start,
            endMs = pts.last().t,
            windowMs = windowMs,
            points = pts.size,
            slopeCPerMin = slope,
            meanEctC = meanEct,
            meanIatC = meanIat,
            normalizedPerMin = normalized(slope, meanEct, meanIat),
            fanGroup = group,
        )
    }

    /** Pendiente / (ECT - IAT). Null si falta IAT o la diferencia es <= 0. */
    fun normalized(slopeCPerMin: Double, ectC: Double, iatC: Double?): Double? {
        val diff = ectC - (iatC ?: return null)
        return if (diff <= 0.0) null else slopeCPerMin / diff
    }

    fun aggregate(windows: List<SlopeWindow>, windowMs: Long): SessionSlopes {
        fun stats(g: FanDemandGroup): SlopeGroupStats {
            val ws = windows.filter { it.fanGroup == g }
            val s = ws.map { it.slopeCPerMin }
            val n = ws.mapNotNull { it.normalizedPerMin }
            return SlopeGroupStats(
                count = ws.size,
                meanCPerMin = s.takeIf { it.isNotEmpty() }?.average(),
                medianCPerMin = Robust.median(s),
                normalizedCount = n.size,
                meanNormalizedPerMin = n.takeIf { it.isNotEmpty() }?.average(),
                medianNormalizedPerMin = Robust.median(n),
            )
        }
        return SessionSlopes(windowMs, stats(FanDemandGroup.ZERO), stats(FanDemandGroup.ACTIVE), windows)
    }

    /** Ventanas y agregado de una sesion para una duracion (30 s o 60 s). */
    fun session(samples: List<StationarySample>, windowMs: Long, cfg: StationarySlopeConfig = StationarySlopeConfig()): SessionSlopes =
        aggregate(windows(samples, windowMs, cfg), windowMs)

    private fun usable(s: StationarySample) = s.ectC != null && s.speedKmh == 0.0
}
