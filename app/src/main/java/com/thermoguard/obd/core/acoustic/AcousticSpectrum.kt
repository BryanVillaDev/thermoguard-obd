package com.thermoguard.obd.core.acoustic

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Pico local del espectro: frecuencia en Hz y altura en dB sobre el piso de ruido de la misma captura. */
data class AcousticPeak(val hz: Double, val dbOverFloor: Double)

/**
 * Espectro promedio reducido de una captura (normalmente 10 s del microfono). Nunca guarda el audio:
 * solo [db] (potencia en dB relativa a escala completa, bin k = k * [binHz], de 0 Hz hasta [MAX_HZ]) y sus picos.
 * Los valores quedan redondeados a 0.01 dB para que [serialize] y [parse] sean una ida y vuelta exacta.
 */
data class AcousticSpectrum(val binHz: Double, val db: List<Double>, val peaks: List<AcousticPeak>) {

    /** Piso de ruido por bin: mediana movil de [FLOOR_WINDOW] bins (un pico angosto no la mueve). */
    val floor: List<Double> by lazy { movingMedian(db, FLOOR_WINDOW / 2) }

    fun binOf(hz: Double): Int = (hz / binHz).roundToInt()

    /** Texto compacto: `v1;binHz;db,db,...;hz:dB,hz:dB` (el ultimo campo vacio si no hay picos). */
    fun serialize(): String =
        "v1;$binHz;${db.joinToString(",")};${peaks.joinToString(",") { "${it.hz}:${it.dbOverFloor}" }}"

    companion object {
        const val BLOCK = 4096
        const val MAX_HZ = 2000.0
        /** Ancho de la mediana movil del piso, en bins (unos 160 Hz a 44100 Hz). */
        const val FLOOR_WINDOW = 15
        /** Altura minima sobre el piso para guardar un pico. */
        const val MIN_PEAK_DB = 6.0
        /** Potencia minima para el logaritmo (silencio digital = -200 dB). */
        private const val MIN_POWER = 1e-20

        /**
         * Welch: bloques de [BLOCK] muestras con 50 % de solapamiento, ventana Hann, promedio de potencia.
         * Normalizado para que una senoidal de amplitud A (1.0 = escala completa) de 20 log10(A / 2) dB en su bin.
         */
        fun fromPcm(pcm: ShortArray, sampleRate: Int = 44100): AcousticSpectrum {
            require(sampleRate > 0) { "Tasa de muestreo invalida: $sampleRate" }
            require(pcm.size >= BLOCK) { "Captura muy corta: ${pcm.size} muestras, minimo $BLOCK" }
            val binHz = sampleRate.toDouble() / BLOCK
            val bins = min(BLOCK / 2, (MAX_HZ / binHz).toInt()) + 1
            val window = Fft.hann(BLOCK)
            val norm = window.sum().let { it * it }
            val power = DoubleArray(bins)
            val re = DoubleArray(BLOCK)
            val im = DoubleArray(BLOCK)
            var blocks = 0
            var start = 0
            while (start + BLOCK <= pcm.size) {
                for (i in 0 until BLOCK) { re[i] = pcm[start + i] / 32768.0 * window[i]; im[i] = 0.0 }
                Fft.transform(re, im)
                for (k in 0 until bins) power[k] += (re[k] * re[k] + im[k] * im[k]) / norm
                blocks++
                start += BLOCK / 2
            }
            val db = power.map { round2(10 * log10(max(it / blocks, MIN_POWER))) }
            return of(binHz, db)
        }

        /** Arma el espectro desde dB ya calculados, detectando los picos. */
        fun of(binHz: Double, db: List<Double>): AcousticSpectrum {
            val floor = movingMedian(db, FLOOR_WINDOW / 2)
            val peaks = db.indices.filter { isLocalMax(db, it) && db[it] - floor[it] >= MIN_PEAK_DB }
                .map { AcousticPeak(round2(it * binHz), round2(db[it] - floor[it])) }
            return AcousticSpectrum(binHz, db, peaks)
        }

        /** Inversa de [serialize]. Lanza IllegalArgumentException si el texto no tiene el formato. */
        fun parse(text: String): AcousticSpectrum {
            val parts = text.split(";")
            require(parts.size == 4 && parts[0] == "v1") { "Formato de espectro desconocido" }
            val binHz = requireNotNull(parts[1].toDoubleOrNull()?.takeIf { it > 0 }) { "binHz invalido" }
            val db = parts[2].split(",").map { requireNotNull(it.toDoubleOrNull()) { "dB invalido: $it" } }
            val peaks = if (parts[3].isEmpty()) emptyList() else parts[3].split(",").map {
                val (hz, h) = it.split(":").also { p -> require(p.size == 2) { "Pico invalido: $it" } }
                AcousticPeak(requireNotNull(hz.toDoubleOrNull()) { "Pico invalido: $it" }, requireNotNull(h.toDoubleOrNull()) { "Pico invalido: $it" })
            }
            return AcousticSpectrum(binHz, db, peaks)
        }

        internal fun isLocalMax(db: List<Double>, i: Int): Boolean =
            i > 0 && i < db.size - 1 && db[i] > db[i - 1] && db[i] >= db[i + 1]

        private fun movingMedian(v: List<Double>, half: Int): List<Double> = v.indices.map { i ->
            val w = v.subList(max(0, i - half), min(v.size, i + half + 1)).sorted()
            if (w.size % 2 == 1) w[w.size / 2] else (w[w.size / 2 - 1] + w[w.size / 2]) / 2
        }

        private fun round2(x: Double) = Math.round(x * 100) / 100.0
    }
}
