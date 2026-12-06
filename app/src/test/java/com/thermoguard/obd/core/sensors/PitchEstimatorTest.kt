package com.thermoguard.obd.core.sensors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class PitchEstimatorTest {

    private val g = 9.81

    /**
     * Telefono montado chueco: sus ejes son los del carro rotados. Aqui el carro tiene frente F, izquierda L y
     * arriba U (unitarios, en ejes del telefono). El acelerometro lee g * "arriba del mundo" + aceleracion.
     */
    private val u = unit(0.3, 0.8, 0.52)
    private val f = unit(cross(u, doubleArrayOf(1.0, 0.0, 0.0)))
    private val l = cross(u, f)

    /** Lectura con el carro inclinado [pitchDeg] (nariz arriba) y [rollDeg], mas [fwdAccel] m/s2 hacia adelante. */
    private fun reading(pitchDeg: Double, rollDeg: Double = 0.0, fwdAccel: Double = 0.0): DoubleArray {
        val p = Math.toRadians(pitchDeg)
        val r = Math.toRadians(rollDeg)
        // "Arriba" del mundo visto desde el carro: hacia el frente si sube, hacia un lado si alabea.
        return DoubleArray(3) { g * (cos(p) * cos(r) * u[it] + sin(p) * f[it] + cos(p) * sin(r) * l[it]) + fwdAccel * f[it] }
    }

    private fun PitchEstimator.feed(v: DoubleArray, from: Long, seconds: Int, straight: Boolean = false, noise: Random? = null): Long {
        var t = from
        repeat(seconds * 50) { // 50 Hz
            val n = { noise?.let { (it.nextDouble() - 0.5) * 1.0 } ?: 0.0 } // +-0,5 m/s2 de vibracion
            onAccel(v[0] + n(), v[1] + n(), v[2] + n(), t, straight)
            t += 20
        }
        return t
    }

    /** Calibra en plano y aprende el eje de avance con 2 m/s2 en recta. */
    private fun calibrated(): Pair<PitchEstimator, Long> {
        val e = PitchEstimator()
        var t = e.feed(reading(0.0), 0, 5)
        assertTrue(e.calibrateLevel())
        t = e.feed(reading(0.0, fwdAccel = 2.0), t, 2, straight = true)
        return e to e.feed(reading(0.0), t, 20)
    }

    @Test fun nullBeforeCalibration() {
        val e = PitchEstimator()
        assertNull(e.pitch())
        assertFalse(e.calibrateLevel())
        e.feed(reading(3.0), 0, 1)
        assertNull(e.pitch())
    }

    @Test fun zeroAfterCalibratingAndFiveAfterTiltingFive() {
        val (e, t) = calibrated()
        assertEquals(0.0, e.pitch()!!.degrees, 0.01)
        assertTrue(e.pitch()!!.signed)
        val end = e.feed(reading(5.0), t, 20)
        assertEquals(5.0, e.pitch()!!.degrees, 0.01)
        assertEquals(end - 20, e.pitch()!!.timeMs)
        e.feed(reading(-5.0), end, 20)
        assertEquals(-5.0, e.pitch()!!.degrees, 0.01)
    }

    @Test fun rollDoesNotLeakIntoSignedPitch() {
        val (e, t) = calibrated()
        e.feed(reading(5.0, rollDeg = 4.0), t, 20)
        assertEquals(5.0, e.pitch()!!.degrees, 0.1)
    }

    @Test fun unsignedTotalAngleUntilForwardIsKnown() {
        val e = PitchEstimator()
        val t = e.feed(reading(0.0), 0, 5)
        e.calibrateLevel()
        e.feed(reading(-5.0), t, 20)
        val p = e.pitch()!!
        assertFalse(p.signed)
        assertEquals(5.0, p.degrees, 0.01)
    }

    @Test fun robustToNoiseWithFixedSeed() {
        val rnd = Random(1234)
        val e = PitchEstimator()
        var t = e.feed(reading(0.0), 0, 5, noise = rnd)
        e.calibrateLevel()
        t = e.feed(reading(0.0, fwdAccel = 2.0), t, 2, straight = true, noise = rnd)
        t = e.feed(reading(0.0), t, 20, noise = rnd)
        assertEquals(0.0, e.pitch()!!.degrees, 0.5)
        e.feed(reading(5.0), t, 20, noise = rnd)
        assertEquals(5.0, e.pitch()!!.degrees, 0.5)
    }

    @Test fun calibrationSurvivesSerialization() {
        val (e, t) = calibrated()
        val text = e.calibration!!.encode()
        val restored = PitchEstimator()
        restored.restore(PitchCalibration.decode(text)!!)
        restored.feed(reading(5.0), t, 20)
        assertTrue(restored.pitch()!!.signed)
        assertEquals(5.0, restored.pitch()!!.degrees, 0.01)
        assertNull(PitchCalibration.decode("basura"))
        assertNull(PitchCalibration.decode("1,2"))
        assertFalse(PitchCalibration.decode(PitchCalibration(listOf(0.0, 0.0, 1.0), null).encode())!!.forward != null)
    }

    private fun unit(x: Double, y: Double, z: Double) = unit(doubleArrayOf(x, y, z))
    private fun unit(v: DoubleArray): DoubleArray { val n = Math.sqrt(v.sumOf { it * it }); return DoubleArray(3) { v[it] / n } }
    private fun cross(a: DoubleArray, b: DoubleArray) =
        doubleArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])
}
