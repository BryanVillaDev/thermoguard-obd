package com.thermoguard.obd.core.route

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RouteMarksTest {

    @Test fun hubAndScreenMarksShareOneLog() {
        var s = RouteState()
        s = RouteMarks.mark(s, 1, 1_000, MarkType.AC, RouteMarks.toggled(s, MarkType.AC), null, MarkSource.HUB).first
        s = RouteMarks.mark(s, 2, 2_000, MarkType.GEAR, "N", null, MarkSource.SCREEN).first
        s = RouteMarks.mark(s, 3, 3_000, MarkType.FAN_STILL, null, null, MarkSource.HUB).first
        assertEquals(listOf(MarkSource.HUB, MarkSource.SCREEN, MarkSource.HUB), s.marks.map { it.source })
        assertEquals("ON", s.ac)
        assertEquals("N", s.gear)
        assertNull("las de evento no cambian el estado", s.lights)
    }

    @Test fun hubGearCyclesPdn() {
        var s = RouteState()
        val seen = (1..4).map { i -> RouteMarks.nextHubGear(s).also { s = RouteMarks.mark(s, i.toLong(), i * 1000L, MarkType.GEAR, it, null, MarkSource.HUB).first } }
        assertEquals(listOf("P", "D", "N", "P"), seen)
        // Desde R (marcada en pantalla) el hub vuelve al inicio del ciclo.
        s = RouteMarks.mark(s, 9, 9_000, MarkType.GEAR, "R", null, MarkSource.SCREEN).first
        assertEquals("P", RouteMarks.nextHubGear(s))
    }

    @Test fun undoOnlyTheLatestWithin30s() {
        var s = RouteState()
        s = RouteMarks.mark(s, 1, 0, MarkType.AC, "ON", null, MarkSource.SCREEN).first
        s = RouteMarks.mark(s, 2, 10_000, MarkType.AC, "OFF", null, MarkSource.HUB).first
        val (after, undone) = RouteMarks.undo(s, 39_000)
        assertEquals(2L, undone!!.id)
        assertEquals("ON", after.ac)
        assertEquals(1, after.marks.size)
        assertNull("pasados 30 s ya no se deshace", RouteMarks.undo(after, 31_000).second)
        assertEquals(s, RouteMarks.undo(s, 40_001).first)
    }

    @Test fun noteIsTrimmedAndEmptyIsNull() {
        val (_, m) = RouteMarks.mark(RouteState(), 1, 0, MarkType.NOTE, null, "  huele a dulce  ", MarkSource.SCREEN)
        assertEquals("huele a dulce", m.note)
        assertNull(RouteMarks.mark(RouteState(), 1, 0, MarkType.NOTE, null, "  ", MarkSource.HUB).second.note)
    }

    @Test(expected = IllegalArgumentException::class) fun invalidGearRejected() {
        RouteMarks.mark(RouteState(), 1, 0, MarkType.GEAR, "L", null, MarkSource.SCREEN)
    }
}
