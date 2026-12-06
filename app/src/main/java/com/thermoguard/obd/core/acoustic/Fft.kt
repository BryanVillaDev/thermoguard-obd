package com.thermoguard.obd.core.acoustic

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** FFT radix-2 propia (el proyecto no trae libreria y no se agregan dependencias). */
object Fft {

    /** Transformada directa en el lugar, sin normalizar: X[k] = suma x[n] e^(-2 pi i k n / N). N potencia de 2. */
    fun transform(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        require(n == im.size) { "re e im deben medir lo mismo" }
        require(n > 0 && n and (n - 1) == 0) { "El tamano debe ser potencia de 2: $n" }
        // Reordenamiento por inversion de bits.
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                re[i] = re[j].also { re[j] = re[i] }
                im[i] = im[j].also { im[j] = im[i] }
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            for (start in 0 until n step len) {
                for (k in 0 until len / 2) {
                    val wr = cos(ang * k)
                    val wi = sin(ang * k)
                    val a = start + k
                    val b = a + len / 2
                    val tr = re[b] * wr - im[b] * wi
                    val ti = re[b] * wi + im[b] * wr
                    re[b] = re[a] - tr; im[b] = im[a] - ti
                    re[a] += tr; im[a] += ti
                }
            }
            len = len shl 1
        }
    }

    /** Ventana Hann periodica (la de Welch): w[n] = 0.5 (1 - cos(2 pi n / N)). */
    fun hann(n: Int): DoubleArray = DoubleArray(n) { 0.5 * (1 - cos(2 * PI * it / n)) }
}
