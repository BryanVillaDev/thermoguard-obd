package com.thermoguard.obd.core.burst

import com.thermoguard.obd.core.obd.Elm327Client
import com.thermoguard.obd.core.obd.FakeTransport
import com.thermoguard.obd.core.obd.Metric
import com.thermoguard.obd.core.obd.PidDecoder
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Rafaga contra un ELM327 simulado con respuestas grabadas de este carro (ATH0, tiempos tipicos del clon por
 * Bluetooth). Recorre el plan igual que el servicio: modo 22 con cabecera 7E0 y vuelta a 7DF, el resto en modo 01.
 * Mide la tasa en tiempo virtual y comprueba que el ECT nunca pase de 2 s sin leerse.
 */
class BurstReplayTest {

    private val metricFor = mapOf(
        BurstPlan.FAN to Metric.FAN_DUTY, BurstPlan.GEN_FC to Metric.GEN_FC, BurstPlan.GEN_V to Metric.GEN_V,
        BurstPlan.ECU_V to Metric.ECU_VOLTAGE, BurstPlan.RPM to Metric.RPM, BurstPlan.LOAD to Metric.ENGINE_LOAD, BurstPlan.ECT to Metric.COOLANT,
    )

    private fun recordedCar(t: FakeTransport, latencyMs: Long) {
        listOf("ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATSP0", "ATAT2", "ATAT1", "ATSH7E0", "ATSH7DF").forEach { t.reply(it, "OK\r\r>", delayMs = 20) }
        t.reply("ATDPN", "A6\r\r>", delayMs = 20)
        t.reply("0100", "4100BE3FA813\r\r>", delayMs = latencyMs)
        t.reply("0105", "41056A\r\r>", delayMs = latencyMs)          // 66 °C
        t.reply("010C", "410C0BB8\r\r>", delayMs = latencyMs)        // 750 rpm
        t.reply("0104", "410459\r\r>", delayMs = latencyMs)          // 34.9 %
        t.reply("0142", "41423138\r\r>", delayMs = latencyMs)        // 12.6 V
        t.reply("2203B9", "6203B937E0\r\r>", delayMs = latencyMs)    // 43.65 %
        t.reply("2216E8", "6216E85311\r\r>", delayMs = latencyMs)    // 64.90 %
        t.reply("2216E9", "6216E90065\r\r>", delayMs = latencyMs)    // 12.625 V
    }

    private data class Run(val samples: List<BurstSample>, val maxEctGapMs: Long, val rate: Double)

    private suspend fun run(latencyMs: Long): Run {
        val t = FakeTransport()
        recordedCar(t, latencyMs)
        val c = Elm327Client(t) { t.now }
        assertTrue(c.initialize().ecuResponded)
        assertTrue(c.is11BitCan)
        c.command("ATAT2", 1000)
        val start = t.now
        val plan = BurstPlan(start)
        val meter = BurstRateMeter()
        val samples = mutableListOf<BurstSample>()
        var lastEct: Long? = start
        var maxGap = 0L
        while (true) {
            val cmd = plan.next(t.now, lastEct) ?: break
            val m = metricFor.getValue(cmd)
            val r = if (m.experimentalDid != null) c.readDid("7E0", m.command) else c.command(m.command)
            val v = PidDecoder.decodeResponse(m, r)
            samples += BurstSample(t.now, cmd, v, c.lastRaw.trim(), 0)
            meter.onResponse(cmd, t.now)
            if (m == Metric.COOLANT && v != null) { lastEct?.let { maxGap = maxOf(maxGap, t.now - it) }; lastEct = t.now }
        }
        c.command("ATAT1", 1000)
        println("latencia $latencyMs ms: tasa %.2f muestras/s, ECT max %d ms, %s".format(meter.total(), maxGap, meter.perCommand().mapValues { "%.2f".format(it.value) }))
        return Run(samples, maxGap, meter.total()!!)
    }

    @Test fun burstKeepsEctUnder2sAndDecodesRecordedFrames() = runTest {
        val r = run(latencyMs = 120)
        assertTrue("ECT cada <= 2 s: ${r.maxEctGapMs}", r.maxEctGapMs <= 2_000)
        val byCmd = r.samples.groupBy { it.command }
        assertEquals(BurstPlan.COMMANDS.toSet() + BurstPlan.ECT, byCmd.keys)
        assertEquals(43.65, byCmd.getValue(BurstPlan.FAN).first().value!!, 0.01)
        assertEquals(64.90, byCmd.getValue(BurstPlan.GEN_FC).first().value!!, 0.01)
        assertEquals(12.625, byCmd.getValue(BurstPlan.GEN_V).first().value!!, 1e-9)
        assertEquals(12.6, byCmd.getValue(BurstPlan.ECU_V).first().value!!, 1e-9)
        assertEquals(750.0, byCmd.getValue(BurstPlan.RPM).first().value!!, 1e-9)
        // Con 120 ms por respuesta y 3 comandos por lectura de modo 22: unas 4 a 5 muestras/s en total.
        assertTrue("tasa ${r.rate}", r.rate in 3.0..8.0)
        assertNotNull(BurstStatsCalc.compute(r.samples.first().atMs + 2_000, r.samples).rpmDelta)
    }

    /** Un clon lento (400 ms por respuesta) aun respeta el ECT: el plan lo intercala antes. */
    @Test fun slowAdapterStillKeepsEct() = runTest {
        val r = run(latencyMs = 400)
        assertTrue("ECT cada <= 2 s con adaptador lento: ${r.maxEctGapMs}", r.maxEctGapMs <= 2_000)
        assertTrue(r.rate in 1.0..3.0)
    }
}
