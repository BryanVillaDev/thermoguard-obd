package com.thermoguard.obd.core.telemetry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingClassifierTest {
    private val s = 1000L

    @Test fun singleSpikeIsDiscardedAsGlitch() {
        val c = ReadingClassifier.voltage()
        assertTrue(c.onReading(13.9, 0).accepted)
        val spike = c.onReading(16.4, 5 * s)
        assertFalse(spike.accepted)
        assertEquals(ReadingFlag.ISOLATED_GLITCH, spike.flag)
        assertNull(spike.escalatedTo)
        val back = c.onReading(13.9, 10 * s)
        assertEquals(ReadingFlag.OK, back.flag)
        assertNull(back.escalatedTo)
    }

    /** Caso real del 5-dic: lecturas sueltas de 16,1 a 16,5 V cada pocos minutos entre 13,6 y 14 V. */
    @Test fun recurringSpikesBecomeIntermittent() {
        val c = ReadingClassifier.voltage()
        var t = 0L
        val escalations = mutableListOf<ReadingFlag>()
        repeat(4) {
            c.onReading(13.9, t); t += 5 * s
            c.onReading(16.3, t); t += 5 * s
            c.onReading(13.9, t).escalatedTo?.let(escalations::add); t += 120 * s
        }
        assertEquals(ReadingFlag.INTERMITTENT, c.flag)
        assertEquals(listOf(ReadingFlag.INTERMITTENT), escalations) // un solo evento
    }

    @Test fun intermittentExpiresAfterWindow() {
        val c = ReadingClassifier.voltage()
        var t = 0L
        repeat(3) { c.onReading(16.3, t); c.onReading(13.9, t + 5 * s); t += 60 * s }
        assertEquals(ReadingFlag.INTERMITTENT, c.flag)
        assertEquals(ReadingFlag.OK, c.onReading(13.9, t + 11 * 60 * s).flag)
    }

    @Test fun consecutiveOutOfRangeIsSustainedAndAccepted() {
        val c = ReadingClassifier.voltage()
        c.onReading(14.0, 0)
        assertFalse(c.onReading(15.6, 5 * s).accepted)
        val second = c.onReading(15.7, 10 * s)
        assertTrue(second.accepted)
        assertEquals(ReadingFlag.SUSTAINED, second.flag)
        assertEquals(ReadingFlag.SUSTAINED, second.escalatedTo)
        assertNull(c.onReading(15.8, 15 * s).escalatedTo)
        assertEquals(ReadingFlag.OK, c.onReading(14.0, 20 * s).flag) // un sostenido no cuenta como mala lectura
    }

    @Test fun lowVoltageSustained() {
        val c = ReadingClassifier.voltage()
        c.onReading(11.2, 0)
        assertEquals(ReadingFlag.SUSTAINED, c.onReading(11.1, 5 * s).flag)
    }
}
