package com.thermoguard.obd.core.acoustic

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class FftTest {

    @Test fun impulseIsFlat() {
        val re = DoubleArray(16).also { it[0] = 1.0 }
        val im = DoubleArray(16)
        Fft.transform(re, im)
        for (k in 0 until 16) {
            assertEquals(1.0, re[k], 1e-12)
            assertEquals(0.0, im[k], 1e-12)
        }
    }

    @Test fun sineGoesToItsBinWithHalfN() {
        // sin(2 pi 3 n / 16): X[3] = -8i, X[13] = +8i, el resto 0.
        val re = DoubleArray(16) { sin(2 * PI * 3 * it / 16) }
        val im = DoubleArray(16)
        Fft.transform(re, im)
        for (k in 0 until 16) {
            assertEquals("re[$k]", 0.0, re[k], 1e-9)
            assertEquals("im[$k]", if (k == 3) -8.0 else if (k == 13) 8.0 else 0.0, im[k], 1e-9)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonPowerOfTwo() = Fft.transform(DoubleArray(12), DoubleArray(12))

    @Test fun hannEndsAtZeroAndPeaksAtOne() {
        val w = Fft.hann(8)
        assertEquals(0.0, w[0], 1e-12)
        assertEquals(1.0, w[4], 1e-12)
        assertEquals(0.5, w[2], 1e-12)
    }
}
