package com.thermoguard.obd.core.burst

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.OffsetDateTime

class TransitionDetectorTest {

    @Test fun upAndDownWithIdsAndValues() {
        val d = TransitionDetector()
        assertNull(d.onFanDemand(0, 0.0))
        val up = d.onFanDemand(1_000, 12.5)!!
        assertEquals(TransitionEvent(1, TransitionType.SUBE, 1_000, 0.0, 12.5), up)
        assertNull(d.onFanDemand(30_000, 40.0))
        val down = d.onFanDemand(31_000, 0.0)!!
        assertEquals(TransitionEvent(2, TransitionType.BAJA, 31_000, 40.0, 0.0), down)
    }

    @Test fun emptyCellsAreNotZero() {
        val d = TransitionDetector()
        d.onFanDemand(0, 30.0)
        assertNull(d.onFanDemand(1_000, null))
        assertNull(d.onFanDemand(2_000, Double.NaN))
        assertNull(d.onFanDemand(3_000, 25.0))
        // Primera lectura sin anterior valida: no hay cruce.
        assertNull(TransitionDetector().onFanDemand(0, 10.0))
    }

    @Test fun manualTrigger() {
        val d = TransitionDetector()
        d.onFanDemand(0, 0.0)
        assertEquals(TransitionEvent(1, TransitionType.MANUAL, 5_000, 0.0, 0.0), d.onManual(5_000))
        assertEquals(TransitionType.MANUAL, TransitionDetector().onManual(0)!!.type)
    }

    @Test fun noNewEventDuringBurst() {
        val d = TransitionDetector()
        d.onFanDemand(0, 0.0)
        assertNotNull(d.onFanDemand(1_000, 10.0))
        assertNull(d.onFanDemand(5_000, 0.0))
        assertNull(d.onManual(20_999))
        assertNull(d.onFanDemand(20_999, 10.0))
        // La rafaga dura 20 s: a los 21 s ya se puede abrir otro, y el id sigue la secuencia.
        assertEquals(2, d.onFanDemand(21_000, 0.0)!!.id)
    }

    @Test fun realTrip3FindsZeroTo994() {
        val d = TransitionDetector()
        val events = javaClass.getResource("/trips/3.csv")!!.readText().lines().drop(1).filter { it.isNotBlank() }.mapNotNull { line ->
            val c = line.split(',')
            d.onFanDemand(OffsetDateTime.parse(c[0]).toInstant().toEpochMilli(), c[6].toDoubleOrNull())
        }
        val at = OffsetDateTime.parse("2026-12-05T23:50:58.381-05:00").toInstant().toEpochMilli()
        val e = events.single { it.atMs == at }
        assertEquals(TransitionType.SUBE, e.type)
        assertEquals(0.0, e.before!!, 0.0)
        assertEquals(9.94, e.after!!, 1e-9)
    }
}
