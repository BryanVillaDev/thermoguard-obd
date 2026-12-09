package com.thermoguard.obd.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Deslizar cambia de pagina en el hub y arrastrar la cabecera lo mueve. */
class HubGestureTest {
    private val header = 60f
    private fun g() = HubGesture(slopPx = 10f, swipePx = 60f)

    @Test fun dragFromHeaderMovesTheHub() {
        val g = g()
        g.down(100f, 30f, header)
        assertFalse(g.move(104f, 32f))
        assertTrue("pasado el umbral, arrastra", g.move(180f, 40f))
        assertTrue("tambien en horizontal: desde la cabecera nunca cambia de pagina", g.move(260f, 30f))
        assertEquals(HubGesture.Result.DragEnd, g.up(260f, 30f))
    }

    @Test fun horizontalSwipeOnContentChangesPage() {
        val g = g()
        g.down(200f, 150f, header)
        assertFalse("deslizar no mueve el hub", g.move(120f, 155f))
        assertEquals(HubGesture.Result.Page(1), g.up(100f, 156f))
        g.down(100f, 150f, header)
        g.move(180f, 150f)
        assertEquals(HubGesture.Result.Page(-1), g.up(200f, 150f))
    }

    @Test fun shortSwipeAndVerticalMoveOnContentDoNothing() {
        val g = g()
        g.down(200f, 150f, header)
        g.move(170f, 150f)
        assertEquals(HubGesture.Result.None, g.up(170f, 150f))
        g.down(200f, 150f, header)
        assertFalse(g.move(200f, 220f))
        assertEquals(HubGesture.Result.None, g.up(200f, 260f))
    }

    @Test fun tapIsReportedWithItsPosition() {
        val g = g()
        g.down(200f, 150f, header)
        g.move(203f, 152f)
        assertEquals(HubGesture.Result.Tap(203f, 152f), g.up(203f, 152f))
    }
}
