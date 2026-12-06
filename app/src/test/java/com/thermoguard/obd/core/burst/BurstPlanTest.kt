package com.thermoguard.obd.core.burst

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class BurstPlanTest {

    /** Simula la rafaga con cada consulta tardando entre 50 y [maxLatency] ms; devuelve (comando, hora de respuesta). */
    private fun run(maxLatency: Long, seed: Int): List<Pair<String, Long>> {
        val plan = BurstPlan(startMs = 0)
        val rnd = Random(seed)
        var now = 0L
        var lastEct: Long? = null
        val out = mutableListOf<Pair<String, Long>>()
        while (true) {
            val cmd = plan.next(now, lastEct) ?: break
            now += rnd.nextLong(50, maxLatency + 1)
            if (cmd == BurstPlan.ECT) lastEct = now
            out += cmd to now
        }
        return out
    }

    @Test fun ectEveryTwoSecondsAtMost() {
        for (seed in 0 until 50) {
            val r = run(BurstPlan.DEFAULT_COMMAND_BUDGET_MS, seed)
            val ect = listOf(0L) + r.filter { it.first == BurstPlan.ECT }.map { it.second }
            ect.zipWithNext().forEach { (a, b) -> assertTrue("seed $seed: ${b - a} ms", b - a <= BurstPlan.ECT_MAX_GAP_MS) }
            assertTrue(r.last().second - ect.last() <= BurstPlan.ECT_MAX_GAP_MS)
        }
    }

    @Test fun onlyBurstCommandsAndAllOfThem() {
        val cmds = run(300, 1).map { it.first }.toSet()
        assertEquals((BurstPlan.COMMANDS + BurstPlan.ECT).toSet(), cmds)
    }

    @Test fun firstIsEctAndEndsAfterTwentySeconds() {
        val plan = BurstPlan(startMs = 1_000)
        assertEquals(BurstPlan.ECT, plan.next(1_000, null))
        assertEquals(BurstPlan.FAN, plan.next(1_100, 1_050))
        assertEquals(BurstPlan.GEN_FC, plan.next(2_050, 1_050))
        assertEquals(BurstPlan.ECT, plan.next(2_051, 1_050))
        assertNull(plan.next(21_000, 20_900))
    }

    @Test fun rateMeter() {
        val m = BurstRateMeter()
        assertNull(m.total())
        m.onResponse("0105", 0)
        assertNull(m.total())
        assertTrue(m.perCommand().isEmpty())
        m.onResponse("010C", 500)
        m.onResponse("0105", 1_000)
        m.onResponse("010C", 2_000)
        assertEquals(2.0, m.total()!!, 1e-9)
        assertEquals(1.0, m.perCommand()["0105"]!!, 1e-9)
        assertEquals(1.0, m.perCommand()["010C"]!!, 1e-9)
    }
}
