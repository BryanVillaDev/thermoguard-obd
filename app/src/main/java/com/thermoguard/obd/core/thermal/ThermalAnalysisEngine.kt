package com.thermoguard.obd.core.thermal

enum class ThermalState(val severity: Int) {
    WARMING_UP(0), STABLE(1), ELEVATED(2), WARNING(3), CRITICAL(4),
    SENSOR_UNAVAILABLE(5), CONNECTION_LOST(6);

    val isTemperatureLevel get() = severity <= 4
}

/** Resultado del analisis. Los campos de temperatura son null si no hay lecturas validas. */
data class ThermalStatus(
    val state: ThermalState = ThermalState.SENSOR_UNAVAILABLE,
    /** Ultimo nivel por temperatura, aunque el dato se haya perdido (para mostrar contexto). */
    val lastLevel: ThermalState? = null,
    val currentC: Double? = null,
    val maxC: Double? = null,
    val minC: Double? = null,
    val avgC: Double? = null,
    /** Valor suavizado: solo para graficar. */
    val smoothedC: Double? = null,
    val trendCPerMin: Double? = null,
    val lastValidAt: Long? = null,
    val ageMs: Long? = null,
    /** El dato tiene mas de staleAfterMs: nunca se muestra como normal. */
    val isStale: Boolean = true,
    val secondsAboveElevated: Double = 0.0,
    val secondsAboveWarning: Double = 0.0,
    val secondsAboveCritical: Double = 0.0,
    val secondsIdleEngineOn: Double = 0.0,
    /** Detencion actual con motor encendido: duracion y cuanto subio el refrigerante desde que empezo. */
    val idleStreakSec: Double = 0.0,
    val idleStreakRiseC: Double? = null,
    val idleAvgC: Double? = null,
    val movingAvgC: Double? = null,
    val rapidRise: Boolean = false,
    val idleAnomaly: Boolean = false,
) {
    val idleVsMovingDeltaC: Double? get() = if (idleAvgC != null && movingAvgC != null) idleAvgC - movingAvgC else null
}

/**
 * Motor de analisis termico puro (sin Android): se alimenta con lecturas y un reloj.
 * Las alertas por umbral usan la lectura cruda; el suavizado solo afecta a la grafica.
 */
class ThermalAnalysisEngine(var config: ThermalConfig = ThermalConfig()) {

    private data class Point(val t: Long, val c: Double)

    private val window = ArrayDeque<Point>()
    private var level: ThermalState? = null
    private var max: Double? = null
    private var min: Double? = null
    private var sum = 0.0
    private var count = 0
    private var smoothed: Double? = null
    private var lastValid: Point? = null
    private var aboveElevated = 0.0
    private var aboveWarning = 0.0
    private var aboveCritical = 0.0
    private var idleSeconds = 0.0
    private var idleSum = 0.0
    private var idleN = 0
    private var movingSum = 0.0
    private var movingN = 0
    private var idleSince: Long? = null
    private var idleStartC: Double? = null
    private var reachedWarm = false

    private var connected = true
    private var speedKmh: Double? = null
    private var rpm: Double? = null

    var status: ThermalStatus = ThermalStatus()
        private set

    fun reset() {
        window.clear(); level = null; max = null; min = null; sum = 0.0; count = 0; smoothed = null
        lastValid = null; aboveElevated = 0.0; aboveWarning = 0.0; aboveCritical = 0.0
        idleSeconds = 0.0; idleSum = 0.0; idleN = 0; movingSum = 0.0; movingN = 0; idleSince = null; idleStartC = null
        reachedWarm = false; connected = true; speedKmh = null; rpm = null; status = ThermalStatus()
    }

    fun onConnectionChanged(isConnected: Boolean, now: Long): ThermalStatus {
        connected = isConnected
        return evaluate(now)
    }

    /** Velocidad y RPM recientes (null si no hay dato fresco). */
    fun onVehicleContext(speedKmh: Double?, rpm: Double?, now: Long) {
        this.speedKmh = speedKmh
        this.rpm = rpm
        val wasIdle = idleSince != null
        idleSince = if (isIdle()) (idleSince ?: now) else null
        // Referencia de la subida: la ultima lectura fresca al detenerse (o la primera si no habia).
        if (idleSince == null) idleStartC = null
        else if (!wasIdle) idleStartC = lastValid?.takeIf { now - it.t <= config.staleAfterMs }?.c
    }

    /** Lectura de refrigerante. [celsius] null = lectura fallida (NO DATA, error...). */
    fun onCoolant(celsius: Double?, now: Long): ThermalStatus {
        if (celsius == null || celsius < -40 || celsius > 215) return evaluate(now)
        accumulate(now)
        val p = Point(now, celsius)
        lastValid = p
        window.addLast(p)
        while (window.isNotEmpty() && now - window.first().t > config.trendWindowSec * 1000L) window.removeFirst()
        max = maxOf(max ?: celsius, celsius)
        min = minOf(min ?: celsius, celsius)
        sum += celsius; count++
        smoothed = smoothed?.let { it * 0.7 + celsius * 0.3 } ?: celsius
        if (celsius >= config.stableFromC) reachedWarm = true
        if (idleSince != null && idleStartC == null) idleStartC = celsius
        if (isIdle()) {
            idleSum += celsius; idleN++
        } else if ((speedKmh ?: 0.0) > config.idleMaxSpeedKmh) {
            movingSum += celsius; movingN++
        }
        level = nextLevel(level, celsius)
        return evaluate(now)
    }

    /** Reevalua edad del dato y estados sin lectura nueva (llamar ~1 vez por segundo). */
    fun tick(now: Long): ThermalStatus = evaluate(now)

    /** Escala con histeresis: subir es inmediato, bajar exige estar [ThermalConfig.hysteresisC] bajo el umbral. */
    internal fun nextLevel(current: ThermalState?, c: Double): ThermalState {
        val raw = rawLevel(c)
        if (current == null || !current.isTemperatureLevel || raw.severity >= current.severity) return raw
        var lvl: ThermalState = current
        while (lvl.severity > raw.severity && c < thresholdOf(lvl) - config.hysteresisC) {
            val below = lvl.severity - 1
            lvl = ThermalState.entries.first { it.severity == below }
        }
        return lvl
    }

    private fun rawLevel(c: Double): ThermalState = when {
        c >= config.criticalFromC -> ThermalState.CRITICAL
        c >= config.warningFromC -> ThermalState.WARNING
        c >= config.elevatedFromC -> ThermalState.ELEVATED
        c >= config.stableFromC -> ThermalState.STABLE
        else -> ThermalState.WARMING_UP
    }

    private fun thresholdOf(s: ThermalState): Double = when (s) {
        ThermalState.CRITICAL -> config.criticalFromC
        ThermalState.WARNING -> config.warningFromC
        ThermalState.ELEVATED -> config.elevatedFromC
        ThermalState.STABLE -> config.stableFromC
        else -> Double.NEGATIVE_INFINITY
    }

    private fun isIdle(): Boolean {
        val s = speedKmh ?: return false
        val r = rpm ?: return false
        return s <= config.idleMaxSpeedKmh && r > 300
    }

    /** Suma tiempos por encima de umbrales entre la lectura anterior y esta (maximo 5 s por hueco). */
    private fun accumulate(now: Long) {
        val prev = lastValid ?: return
        val dt = ((now - prev.t) / 1000.0).coerceIn(0.0, 5.0)
        if (prev.c >= config.elevatedFromC) aboveElevated += dt
        if (prev.c >= config.warningFromC) aboveWarning += dt
        if (prev.c >= config.criticalFromC) aboveCritical += dt
        if (isIdle()) idleSeconds += dt
    }

    /** Pendiente por minimos cuadrados en °C/min. Null si la ventana no cubre minTrendSpanSec. */
    internal fun trend(): Double? {
        if (window.size < 5) return null
        val span = window.last().t - window.first().t
        if (span < config.minTrendSpanSec * 1000L) return null
        val t0 = window.first().t
        val xs = window.map { (it.t - t0) / 60_000.0 }
        val ys = window.map { it.c }
        val mx = xs.average()
        val my = ys.average()
        var num = 0.0
        var den = 0.0
        for (i in xs.indices) {
            num += (xs[i] - mx) * (ys[i] - my)
            den += (xs[i] - mx) * (xs[i] - mx)
        }
        return if (den == 0.0) null else num / den
    }

    private fun evaluate(now: Long): ThermalStatus {
        val lv = lastValid
        val age = lv?.let { now - it.t }
        val stale = age == null || age > config.staleAfterMs
        val tr = if (!stale) trend() else null
        val current = lv?.c

        val state = when {
            !connected -> ThermalState.CONNECTION_LOST
            age == null || age > config.lostAfterMs -> ThermalState.SENSOR_UNAVAILABLE
            else -> level ?: ThermalState.SENSOR_UNAVAILABLE
        }

        val rapid = !stale && current != null && tr != null && reachedWarm &&
            current > config.rapidRiseMinTempC && tr > config.rapidRiseRateCPerMin
        val idleFor = idleSince?.let { now - it } ?: 0L
        val idleAnom = !stale && current != null && tr != null && isIdle() &&
            idleFor >= config.minTrendSpanSec * 1000L &&
            current > config.idleAnomalyTempC && tr > config.idleAnomalyRateCPerMin

        status = ThermalStatus(
            state = state,
            lastLevel = level,
            currentC = current,
            maxC = max,
            minC = min,
            avgC = if (count > 0) sum / count else null,
            smoothedC = smoothed,
            trendCPerMin = tr,
            lastValidAt = lv?.t,
            ageMs = age,
            isStale = stale,
            secondsAboveElevated = aboveElevated,
            secondsAboveWarning = aboveWarning,
            secondsAboveCritical = aboveCritical,
            secondsIdleEngineOn = idleSeconds,
            idleStreakSec = idleFor / 1000.0,
            idleStreakRiseC = if (idleSince != null && !stale && current != null) idleStartC?.let { current - it } else null,
            idleAvgC = if (idleN > 0) idleSum / idleN else null,
            movingAvgC = if (movingN > 0) movingSum / movingN else null,
            rapidRise = rapid,
            idleAnomaly = idleAnom,
        )
        return status
    }
}
