package com.thermoguard.obd.core.thermal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.OffsetDateTime

class StationarySlopeTest {

    /** Una lectura cada [stepMs] durante [sec] s, ECT = [fromC] + [rate] °C/min, sin redondear. */
    private fun ramp(
        sec: Int, fromC: Double, rate: Double, stepMs: Long = 1_000, t0: Long = 0,
        speed: (Long) -> Double? = { 0.0 }, iat: Double? = null, fan: Double? = 0.0,
    ) = (0..sec * 1000L / stepMs).map { k ->
        val t = t0 + k * stepMs
        StationarySample(t, fromC + rate * (t - t0) / 60_000.0, speed(t - t0), iat, fan)
    }

    @Test fun knownSlopeOnSyntheticData() {
        val w30 = StationarySlope.windows(ramp(120, 90.0, 5.0), StationarySlope.WINDOW_30S)
        assertEquals(4, w30.size)
        w30.forEach { assertEquals(5.0, it.slopeCPerMin, 1e-9) }
        val w60 = StationarySlope.windows(ramp(120, 90.0, -2.0, stepMs = 2_000), StationarySlope.WINDOW_60S)
        assertEquals(2, w60.size)
        w60.forEach { assertEquals(-2.0, it.slopeCPerMin, 1e-9) }
        // Timestamps irregulares: la regresion usa el tiempo real, no el indice.
        val ts = listOf(0L, 700, 3_100, 4_000, 9_500, 12_000, 17_200, 21_000, 26_300, 30_000)
        assertEquals(3.0, StationarySlope.leastSquares(ts.map { it to 80.0 + 3.0 * it / 60_000.0 })!!, 1e-9)
    }

    @Test fun notComputedWhileMoving() {
        assertTrue(StationarySlope.windows(ramp(120, 90.0, 5.0, speed = { 20.0 }), StationarySlope.WINDOW_30S).isEmpty())
        // Una sola lectura en movimiento descarta la ventana que la contiene.
        val w = StationarySlope.windows(ramp(60, 90.0, 5.0, speed = { if (it == 45_000L) 3.0 else 0.0 }), StationarySlope.WINDOW_30S)
        assertEquals(1, w.size)
        assertEquals(0L, w[0].startMs)
        // Sin velocidad: no se sabe si estaba detenido, no se usa.
        assertTrue(StationarySlope.windows(ramp(120, 90.0, 5.0, speed = { null }), StationarySlope.WINDOW_30S).isEmpty())
    }

    @Test fun coverageCriterion() {
        // Hueco de 8 s (> 5 s) dentro de la ventana: no hay pendiente.
        val gap = ramp(30, 90.0, 5.0).filter { it.t !in 10_000L..17_000L }
        assertTrue(StationarySlope.windows(gap, StationarySlope.WINDOW_30S).isEmpty())
        // Solo 20 s de datos (< 80 % de 30 s).
        assertTrue(StationarySlope.windows(ramp(20, 90.0, 5.0), StationarySlope.WINDOW_30S).isEmpty())
        // 24 s alcanza el 80 %.
        assertEquals(1, StationarySlope.windows(ramp(24, 90.0, 5.0), StationarySlope.WINDOW_30S).size)
    }

    @Test fun normalization() {
        val w = StationarySlope.windows(ramp(30, 90.0, 6.0, iat = 30.0), StationarySlope.WINDOW_30S).single()
        assertEquals(91.5, w.meanEctC, 1e-9)
        assertEquals(6.0 / (91.5 - 30.0), w.normalizedPerMin!!, 1e-9)
        assertNull(StationarySlope.windows(ramp(30, 90.0, 6.0, iat = null), StationarySlope.WINDOW_30S).single().normalizedPerMin)
        assertNull(StationarySlope.normalized(6.0, 30.0, 30.0))
        assertNull(StationarySlope.normalized(6.0, 25.0, 30.0))
    }

    @Test fun aggregateByDemandGroup() {
        val zero = ramp(60, 90.0, 4.0, iat = 30.0, fan = 0.0) + ramp(60, 95.0, 6.0, t0 = 100_000, iat = 30.0, fan = 0.0)
        val active = ramp(90, 100.0, -1.0, t0 = 200_000, iat = null, fan = 40.0)
        val mixed = ramp(30, 98.0, 2.0, t0 = 400_000, fan = 0.0).map { if (it.t > 415_000) it.copy(fanDemandPct = 10.0) else it }
        val s = StationarySlope.session(zero + active + mixed, StationarySlope.WINDOW_30S)
        assertEquals(8, s.windows.size)
        assertEquals(4, s.zeroDemand.count)
        assertEquals(5.0, s.zeroDemand.meanCPerMin!!, 1e-9)
        assertEquals(5.0, s.zeroDemand.medianCPerMin!!, 1e-9)
        assertEquals(4, s.zeroDemand.normalizedCount)
        assertNotNull(s.zeroDemand.meanNormalizedPerMin)
        assertNotNull(s.zeroDemand.medianNormalizedPerMin)
        assertEquals(3, s.activeDemand.count)
        assertEquals(-1.0, s.activeDemand.medianCPerMin!!, 1e-9)
        assertEquals(0, s.activeDemand.normalizedCount)
        assertNull(s.activeDemand.meanNormalizedPerMin)
        // La ventana mezclada queda fuera de ambos grupos.
        assertNull(s.windows.last().fanGroup)
    }

    @Test fun realTrip3() {
        val path = listOf("src/test/resources/trips/3.csv", "app/src/test/resources/trips/3.csv").first { File(it).exists() }
        val lines = File(path).readLines()
        val h = lines.first().split(',')
        fun col(r: List<String>, n: String) = r.getOrNull(h.indexOf(n))?.toDoubleOrNull()
        val samples = lines.drop(1).map { l ->
            val r = l.split(',')
            StationarySample(OffsetDateTime.parse(r[0]).toInstant().toEpochMilli(), col(r, "coolant_temp_c"), col(r, "speed_kmh"),
                fanDemandPct = col(r, "fan_requested_duty_pct"))
        }
        for (ms in listOf(StationarySlope.WINDOW_30S, StationarySlope.WINDOW_60S)) {
            val s = StationarySlope.session(samples, ms)
            s.windows.forEach { println("VIAJE3 ${ms / 1000}s ${java.time.Instant.ofEpochMilli(it.startMs)} " +
                "n=${it.points} ECT=${"%.1f".format(it.meanEctC)} pendiente=${"%.2f".format(it.slopeCPerMin)} °C/min grupo=${it.fanGroup}") }
            println("VIAJE3 ${ms / 1000}s demanda0=${s.zeroDemand} demanda>0=${s.activeDemand}")
        }
        val w30 = StationarySlope.session(samples, StationarySlope.WINDOW_30S)
        val hotZero = w30.windows.filter { it.fanGroup == FanDemandGroup.ZERO && it.slopeCPerMin > 0 }
        assertTrue(hotZero.isNotEmpty())
        // En parado y caliente con demanda 0 la ECT subio 4 a 6 °C/min; tolerancia de 1 °C/min porque el PID 0105 es
        // entero y en 30 s sube solo 2 o 3 escalones. Valores encontrados: 4.37 (89.8 °C), 1.60 (91.1 °C), 5.57 (99.1 °C).
        val hot = hotZero.filter { it.meanEctC >= 95.0 }
        assertTrue(hot.isNotEmpty())
        hot.forEach { assertTrue("${it.slopeCPerMin}", it.slopeCPerMin in 3.0..7.0) }
        assertTrue("${w30.zeroDemand.medianCPerMin}", w30.zeroDemand.medianCPerMin!! in 3.0..7.0)
    }
}
