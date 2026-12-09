package com.thermoguard.obd.core.acoustic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin
import kotlin.random.Random

class AcousticSpectrumTest {

    private val rate = 44100
    private val binHz = rate / 4096.0

    /** 10 s de ruido gaussiano (semilla fija) mas senoidales (Hz a amplitud, 1.0 = escala completa). */
    private fun capture(vararg tones: Pair<Double, Double>, seed: Int = 7, noise: Double = 0.01): ShortArray {
        val r = Random(seed)
        return ShortArray(rate * 10) { n ->
            var x = noise * gauss(r)
            for ((hz, amp) in tones) x += amp * sin(2 * PI * hz * n / rate)
            (x * 32767).toInt().coerceIn(-32768, 32767).toShort()
        }
    }

    private fun gauss(r: Random): Double {
        var s = 0.0
        repeat(12) { s += r.nextDouble() }
        return s - 6
    }

    @Test fun reducedSpectrumStopsAt2kHz() {
        val s = AcousticSpectrum.fromPcm(capture())
        assertEquals(binHz, s.binHz, 0.0)
        assertTrue((s.db.size - 1) * binHz <= 2000.0)
        assertTrue(s.db.size * binHz > 2000.0)
    }

    @Test fun sineIsDetectedAtItsFrequencyAndLevel() {
        val s = AcousticSpectrum.fromPcm(capture(250.0 to 0.1))
        val p = s.peaks.maxByOrNull { it.dbOverFloor }
        assertNotNull(p)
        assertEquals(250.0, p!!.hz, binHz)
        assertTrue("altura ${p.dbOverFloor}", p.dbOverFloor > 20)
        // Normalizacion: amplitud 0.1 da cerca de 20 log10(0.05) = -26 dB (el bin puede no caer justo en 250 Hz).
        assertEquals(20 * log10(0.05), s.db[s.binOf(p.hz)], 1.5)
    }

    @Test fun pureNoiseHasNoPeaks() {
        assertEquals(emptyList<AcousticPeak>(), AcousticSpectrum.fromPcm(capture()).peaks)
    }

    @Test fun serializedFormRoundTrips() {
        val s = AcousticSpectrum.fromPcm(capture(120.0 to 0.05, 410.0 to 0.02))
        assertTrue(s.peaks.size >= 2)
        val text = s.serialize()
        assertEquals(s, AcousticSpectrum.parse(text))
        assertEquals(text, AcousticSpectrum.parse(text).serialize())
    }

    @Test fun roundTripWithoutPeaks() {
        val s = AcousticSpectrum.of(10.0, listOf(-80.0, -80.0, -80.0))
        assertEquals(s, AcousticSpectrum.parse(s.serialize()))
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseRejectsGarbage() { AcousticSpectrum.parse("v1;10.0;-80,abc;") }

    @Test(expected = IllegalArgumentException::class)
    fun tooShortCaptureIsRejected() { AcousticSpectrum.fromPcm(ShortArray(1000)) }

    @Test fun newFanPeakIsFoundWithItsLevel() {
        // Base: armonico del motor en 60 Hz. Activa: el mismo mas el paso de aspas en 175 Hz.
        val base = AcousticSpectrum.fromPcm(capture(60.0 to 0.05, seed = 1))
        val active = AcousticSpectrum.fromPcm(capture(60.0 to 0.05, 175.0 to 0.03, seed = 2))
        val sig = FanAcoustics.compare(base, active)
        assertNotNull(sig)
        assertEquals(175.0, sig!!.hz, binHz)
        val i = active.binOf(sig.hz)
        assertEquals(active.db[i] - base.floor[i], sig.dbOverBaselineFloor, 1e-9)
        assertTrue("dB ${sig.dbOverBaselineFloor}", sig.dbOverBaselineFloor > 20)
        assertNull(sig.rpm)
    }

    @Test fun identicalCapturesHaveNoNewPeak() {
        val s = AcousticSpectrum.fromPcm(capture(60.0 to 0.05, 175.0 to 0.03))
        assertNull(FanAcoustics.compare(s, s))
    }

    @Test fun peakOutsideBandOrBelowThresholdIsIgnored() {
        val base = AcousticSpectrum.fromPcm(capture(seed = 1))
        assertNull(FanAcoustics.compare(base, AcousticSpectrum.fromPcm(capture(900.0 to 0.05, seed = 2))))
        val weak = AcousticSpectrum.fromPcm(capture(175.0 to 0.0004, seed = 2))
        assertNotNull(FanAcoustics.compare(base, weak, thresholdDb = 1.0))
        assertNull(FanAcoustics.compare(base, weak, thresholdDb = 40.0))
    }

    @Test fun rpmOnlyWithBlades() {
        val base = AcousticSpectrum.of(10.0, List(80) { -80.0 })
        val active = AcousticSpectrum.of(10.0, List(80) { if (it == 14) -40.0 else -80.0 })
        val sig = FanAcoustics.compare(base, active, blades = 7)!!
        assertEquals(140.0, sig.hz, 0.0)
        assertEquals(40.0, sig.dbOverBaselineFloor, 1e-9)
        assertEquals(1200.0, sig.rpm!!, 1e-9)
        assertNull(FanAcoustics.compare(base, active)!!.rpm)
    }
}
