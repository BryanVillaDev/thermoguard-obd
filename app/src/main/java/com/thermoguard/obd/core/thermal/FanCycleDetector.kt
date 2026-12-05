package com.thermoguard.obd.core.thermal

import kotlin.math.roundToInt

/**
 * Parametros de la inferencia de ciclos del electroventilador. Ninguno es dato del fabricante:
 * el punto de encendido se aprende de los picos observados en el propio auto.
 */
data class FanCycleConfig(
    /** Bajada minima desde el pico para contar un ciclo. Con resolucion de 1 °C, 1 °C es ruido. */
    val minDropC: Double = 2.0,
    /** La bajada debe llegar dentro de esta ventana desde el pico. */
    val maxDropWindowSec: Int = 120,
    /** Solo cuenta detenido o lento: el aire de la marcha enfria y hace ambigua la bajada. */
    val maxSpeedKmh: Double = 10.0,
    val minRpm: Double = 300.0,
    /** Punto de encendido supuesto mientras no haya [minCyclesToLearn] ciclos aprendidos. */
    val defaultBaselineC: Double = 100.0,
    val minCyclesToLearn: Int = 3,
    /** La linea base es la mediana de los picos de los ultimos N ciclos. */
    val baselineCycles: Int = 10,
    val missMarginC: Double = 3.0,
    val missHoldSec: Int = 45,
    /** Picos mas bajos no cuentan: el termostato al abrir en el calentamiento tambien hace pico y bajada. */
    val minPeakC: Double = 92.0,
    /** Un hueco mayor entre lecturas validas descarta el seguimiento en curso. */
    val maxGapSec: Int = 10,
)

/** Ciclo inferido: pico (encendido supuesto) y valle (apagado supuesto). Tiempos en ms epoch. */
data class FanCycle(
    val peakC: Double,
    val troughC: Double,
    val peakAt: Long,
    val troughAt: Long,
    /** Del pico al valle. */
    val dropSec: Double,
    /** Del valle anterior a este pico; null si no hubo ciclo anterior seguido. */
    val riseSec: Double?,
    /** Del pico anterior a este pico; null si no hubo ciclo anterior seguido. */
    val periodSec: Double?,
)

data class FanCycleStatus(
    val cycles: Int = 0,
    val lastCycle: FanCycle? = null,
    val baselineC: Double = FanCycleConfig().defaultBaselineC,
    val baselineLearned: Boolean = false,
    val secondsSinceLastDrop: Long? = null,
    val suspectedFanMiss: Boolean = false,
    val text: String = "Sin ciclos detectados todavía",
)

/**
 * Infiere los ciclos del electroventilador a partir de la temperatura del refrigerante (PID 0105,
 * entero). Con el motor caliente y el auto detenido, un sistema sano hace diente de sierra: sube
 * hasta el punto de encendido, el ventilador arranca, baja 2 a 5 °C y vuelve a subir. Si pasa
 * claramente el punto habitual y sigue sin bajar, es compatible con que el ventilador no arranco.
 * Es una inferencia: OBD-II generico no informa el estado real del ventilador.
 *
 * Puro Kotlin. [storedPeaks] son los picos aprendidos en sesiones reales anteriores; en una
 * sesion [simulated] se aprende en memoria pero [peaksToStore] devuelve null.
 */
class FanCycleDetector(
    val config: FanCycleConfig = FanCycleConfig(),
    storedPeaks: List<Double> = emptyList(),
    private val simulated: Boolean = false,
) {
    private val peaks = ArrayDeque(storedPeaks.takeLast(config.baselineCycles))

    // Seguimiento: subiendo se guarda el maximo; bajando tras un pico confirmado, el minimo.
    private var falling = false
    private var extremeC: Double? = null
    private var extremeAt = 0L
    private var peakC = 0.0
    private var peakAt = 0L
    private var lastValidAt: Long? = null
    private var prevTroughAt: Long? = null
    private var prevPeakAt: Long? = null
    private var lastDropAt: Long? = null
    private var cycles = 0
    private var lastCycle: FanCycle? = null

    // Sospecha de ciclo perdido.
    private var aboveSince: Long? = null
    private var maxSinceAbove = 0.0
    private var suspected = false

    var status: FanCycleStatus = build(null)
        private set

    val baselineLearned get() = peaks.size >= config.minCyclesToLearn

    val baselineC: Double
        get() = if (!baselineLearned) config.defaultBaselineC else peaks.sorted().let { s ->
            if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
        }

    /** Picos para guardar entre sesiones; null en simulacion (no debe contaminar lo aprendido del auto). */
    fun peaksToStore(): List<Double>? = if (simulated) null else peaks.toList()

    /**
     * Una lectura de refrigerante. [coolantC] null = lectura fallida. [speedKmh] y [rpm] deben ser
     * datos frescos (null si no hay): sin ellos no se puede saber si el auto esta detenido.
     */
    fun onSample(now: Long, coolantC: Double?, speedKmh: Double?, rpm: Double?): FanCycleStatus {
        val c = coolantC?.takeIf { it in -40.0..215.0 } ?: return tick(now)
        val gap = lastValidAt?.let { now - it > config.maxGapSec * 1000L } ?: false
        lastValidAt = now
        val eligible = speedKmh != null && speedKmh <= config.maxSpeedKmh && rpm != null && rpm > config.minRpm

        if (gap || !eligible) breakTracking()
        if (eligible) track(now, c)
        checkMiss(now, c, eligible && !gap)
        return tick(now)
    }

    /** Recalcula el estado sin lectura nueva (tiempo desde la ultima bajada). */
    fun tick(now: Long): FanCycleStatus {
        status = build(now)
        return status
    }

    private fun track(now: Long, c: Double) {
        val e = extremeC
        if (!falling) {
            when {
                // Con meseta se toma el ultimo instante en el maximo: el ventilador arranca al final.
                e == null || c >= e -> { extremeC = c; extremeAt = now }
                c <= e - config.minDropC -> {
                    if (now - extremeAt <= config.maxDropWindowSec * 1000L && e >= config.minPeakC) {
                        falling = true
                        peakC = e; peakAt = extremeAt
                        lastDropAt = now
                    }
                    // Bajada lenta (fuera de ventana) o pico frio: no es ciclo, se sigue desde aqui.
                    extremeC = c; extremeAt = now
                }
            }
        } else {
            when {
                // Primer instante en el minimo: la bajada dura lo que tarda en llegar al valle.
                e == null || c < e -> { extremeC = c; extremeAt = now }
                // Valle confirmado con la misma histeresis que el pico, o valle plano demasiado largo.
                c >= e + config.minDropC || now - extremeAt > config.maxDropWindowSec * 1000L -> {
                    closeCycle()
                    extremeC = c; extremeAt = now
                }
            }
        }
    }

    /** Lectura fuera de condiciones o tras un hueco: se cierra el ciclo en curso y se olvida el resto. */
    private fun breakTracking() {
        if (falling) closeCycle()
        extremeC = null
        prevTroughAt = null
        prevPeakAt = null
    }

    private fun closeCycle() {
        val troughC = extremeC ?: return
        falling = false
        val cycle = FanCycle(
            peakC = peakC,
            troughC = troughC,
            peakAt = peakAt,
            troughAt = extremeAt,
            dropSec = (extremeAt - peakAt) / 1000.0,
            riseSec = prevTroughAt?.let { (peakAt - it) / 1000.0 },
            periodSec = prevPeakAt?.let { (peakAt - it) / 1000.0 },
        )
        cycles++
        lastCycle = cycle
        peaks.addLast(peakC)
        while (peaks.size > config.baselineCycles) peaks.removeFirst()
        prevTroughAt = extremeAt
        prevPeakAt = peakAt
    }

    private fun checkMiss(now: Long, c: Double, eligible: Boolean) {
        val base = baselineC
        if (suspected) {
            maxSinceAbove = maxOf(maxSinceAbove, c)
            // Se limpia con histeresis: una bajada real o volver bajo la linea base (no bajo la base + margen).
            if (c <= maxSinceAbove - config.minDropC || c < base) {
                suspected = false
                aboveSince = null
                if (c <= maxSinceAbove - config.minDropC) lastDropAt = now
            }
            return
        }
        if (!eligible) { aboveSince = null; return }
        val since = aboveSince
        when {
            c >= base + config.missMarginC -> when {
                since == null -> { aboveSince = now; maxSinceAbove = c }
                c <= maxOf(maxSinceAbove, c) - config.minDropC -> { aboveSince = now; maxSinceAbove = c }
                else -> {
                    maxSinceAbove = maxOf(maxSinceAbove, c)
                    if (now - since >= config.missHoldSec * 1000L) suspected = true
                }
            }
            // 1 °C de tolerancia para que el ruido en el umbral no reinicie la cuenta.
            c < base + config.missMarginC - 1 -> aboveSince = null
            since != null && c <= maxSinceAbove - config.minDropC -> aboveSince = null
        }
    }

    private fun build(now: Long?): FanCycleStatus {
        val base = baselineC
        val learned = baselineLearned
        val last = lastCycle
        val text = when {
            suspected -> "Sin la bajada habitual: posible fallo del electroventilador"
            last != null -> "$cycles ciclo${if (cycles == 1) "" else "s"}: último ${last.peakC.roundToInt()} → ${last.troughC.roundToInt()} °C"
            else -> "Sin ciclos aún (motor caliente y auto detenido)"
        }
        return FanCycleStatus(
            cycles = cycles,
            lastCycle = last,
            baselineC = base,
            baselineLearned = learned,
            secondsSinceLastDrop = if (now != null) lastDropAt?.let { (now - it) / 1000 } else null,
            suspectedFanMiss = suspected,
            text = text,
        )
    }
}
