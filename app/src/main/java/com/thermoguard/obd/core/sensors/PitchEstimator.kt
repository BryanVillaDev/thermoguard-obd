package com.thermoguard.obd.core.sensors

import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Referencia guardada en preferencias: la gravedad con el carro en plano y, si ya se aprendio, el eje de
 * avance, ambos unitarios en ejes del telefono. Sin eje de avance el pitch sale sin signo.
 */
data class PitchCalibration(val up: List<Double>, val forward: List<Double>?) {
    /** "x,y,z" o "x,y,z;x,y,z" con el eje de avance. */
    fun encode(): String = (listOfNotNull(up, forward)).joinToString(";") { it.joinToString(",") }

    companion object {
        /** Null si el texto no es una calibracion valida (preferencia vieja o corrupta). */
        fun decode(text: String): PitchCalibration? {
            val parts = text.split(";").map { p -> p.split(",").mapNotNull { it.toDoubleOrNull() } }
            if (parts.size !in 1..2 || parts.any { it.size != 3 || norm(it) !in 0.9..1.1 }) return null
            return PitchCalibration(parts[0], parts.getOrNull(1))
        }
    }
}

/** Pitch en grados (positivo nariz arriba si [signed]); sin signo es el angulo total respecto del plano calibrado. */
data class PitchReading(val degrees: Double, val signed: Boolean, val timeMs: Long)

/**
 * Inclinacion longitudinal del carro desde el acelerometro del telefono (m/s2, ejes del telefono, sin quitar la
 * gravedad: TYPE_ACCELEROMETER). Un paso bajo con constante [tauMs] deja la gravedad; [calibrateLevel] la toma
 * como "arriba" con el carro en plano, asi el resultado no depende de como este montado el telefono.
 *
 * Eje de avance: tras calibrar, el integrador llama [onAccel] con `acceleratingStraight = true` mientras el carro
 * acelera en linea recta (velocidad subiendo y sin girar, segun OBD o GPS). En ese momento el acelerometro lee
 * gravedad mas la aceleracion hacia adelante; la parte perpendicular a "arriba" apunta al frente del carro. Se
 * promedian las muestras con esa parte por encima de [minLearnAccel] y, al juntar [learnSamples], queda el eje.
 * Hasta entonces se reporta el angulo total (incluye el alabeo) y se marca sin signo.
 *
 * shortcut: una aceleracion sostenida tambien inclina la gravedad filtrada (se ve como pitch); para pendientes
 * finas usar la de [GpsTrack] o esperar velocidad constante.
 */
class PitchEstimator(
    private val tauMs: Double = 2_000.0,
    private val minLearnAccel: Double = 1.0,
    private val learnSamples: Int = 50,
) {
    private var gravity: DoubleArray? = null
    private var lastTimeMs = 0L
    private var up: DoubleArray? = null
    private var forward: DoubleArray? = null
    private val learnSum = DoubleArray(3)
    private var learnCount = 0

    /** Estado para guardar; null si nunca se calibro. */
    val calibration: PitchCalibration?
        get() = up?.let { u -> PitchCalibration(u.toList(), forward?.toList()) }

    /** Restaura lo guardado en preferencias. */
    fun restore(c: PitchCalibration) {
        up = normalized(c.up.toDoubleArray())
        forward = c.forward?.let { normalized(it.toDoubleArray()) }
        resetLearning()
    }

    /** El carro esta en plano: la gravedad actual pasa a ser la referencia y el eje de avance se vuelve a aprender. */
    fun calibrateLevel(): Boolean {
        val g = gravity ?: return false
        up = normalized(g)
        forward = null
        resetLearning()
        return true
    }

    fun onAccel(x: Double, y: Double, z: Double, timeMs: Long, acceleratingStraight: Boolean = false) {
        val a = doubleArrayOf(x, y, z)
        val g = gravity
        if (g == null || timeMs <= lastTimeMs) {
            if (g == null) gravity = a
        } else {
            val dt = (timeMs - lastTimeMs).toDouble()
            val alpha = dt / (tauMs + dt)
            for (i in 0..2) g[i] += alpha * (a[i] - g[i])
        }
        lastTimeMs = maxOf(lastTimeMs, timeMs)
        val u = up ?: return
        if (acceleratingStraight && forward == null) {
            // Parte de la lectura cruda perpendicular a "arriba": la aceleracion hacia adelante.
            val along = dot(a, u)
            val h = DoubleArray(3) { a[it] - along * u[it] }
            if (norm(h.toList()) >= minLearnAccel) {
                val n = normalized(h)
                for (i in 0..2) learnSum[i] += n[i]
                if (++learnCount >= learnSamples) forward = normalized(learnSum.copyOf())
            }
        }
    }

    /** Null antes de calibrar o sin lecturas. */
    fun pitch(): PitchReading? {
        val u = up ?: return null
        val g = gravity?.let { normalized(it.copyOf()) } ?: return null
        val f = forward
        return if (f == null) {
            PitchReading(Math.toDegrees(acos(dot(g, u).coerceIn(-1.0, 1.0))), signed = false, timeMs = lastTimeMs)
        } else {
            // Subiendo, el "arriba" del mundo se inclina hacia el frente del carro: componente positiva en f.
            PitchReading(Math.toDegrees(atan2(dot(g, f), dot(g, u))), signed = true, timeMs = lastTimeMs)
        }
    }

    private fun resetLearning() {
        learnSum.fill(0.0)
        learnCount = 0
    }
}

private fun dot(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]

private fun norm(v: List<Double>) = sqrt(v.sumOf { it * it })

private fun normalized(v: DoubleArray): DoubleArray {
    val n = norm(v.toList())
    return DoubleArray(3) { v[it] / n }
}
