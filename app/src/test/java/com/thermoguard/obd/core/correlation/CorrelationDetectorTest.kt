package com.thermoguard.obd.core.correlation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CorrelationDetectorTest {

    @Test fun signalsWithinThirtySecondsAreGrouped() {
        val d = CorrelationDetector()
        assertNull(d.onFanDuty(0, 0.0, "6203B90000")) // primera lectura: no es un cambio
        assertNull(d.onAcState(0, 0.0, "62099B00"))
        val g1 = d.onAcState(1_000, 1.0, "62099B01")!!
        assertEquals(SignalType.COMPRESSOR_ON, g1.signals.single().type)
        assertFalse(g1.together)
        assertNull(d.activeId(1_500))
        val g2 = d.onFanDuty(8_000, 42.0, "6203B9...")!!
        assertEquals(g1.id, g2.id)
        assertTrue(g2.together)
        d.onVoltageDrop(12_000, "ECU_0142", 13.2, 13.7, "41 42 33 90", electricalEventId = 4)
        d.onGenFc(13_000, 40.0, null)
        val g3 = d.onGenFc(20_000, 58.0, "62 16 E8 94 7A")!!
        assertEquals(g1.id, g3.id)
        assertEquals(listOf(SignalType.COMPRESSOR_ON, SignalType.FAN_DEMAND_UP, SignalType.ECU_VOLTAGE_DROP, SignalType.GEN_FC_UP), g3.signals.map { it.type })
        assertEquals(g1.id, d.activeId(25_000))
        assertTrue(g3.text.startsWith("Ocurrieron juntos"))
        assertEquals("62 16 E8 94 7A", g3.signals.last().raw)
        assertEquals("PCM_16E8", g3.signals.last().pid)
    }

    @Test fun signalsApartStaySeparate() {
        val d = CorrelationDetector()
        d.onAcState(0, 0.0, null)
        val a = d.onAcState(1_000, 1.0, null)!!
        val b = d.onAcState(45_000, 0.0, null)!!
        assertTrue(a.id != b.id)
        assertEquals(SignalType.COMPRESSOR_OFF, b.signals.single().type)
        assertFalse(a.together)
        assertFalse(b.together)
        assertNull(d.activeId(46_000))
        // La ventana se cuenta desde la primera senal del grupo: no se encadena indefinidamente.
        d.onFanDuty(100_000, 0.0, null)
        val c1 = d.onFanDuty(110_000, 10.0, null)!!
        val c2 = d.onFanDuty(135_000, 35.0, null)!!
        val c3 = d.onFanDuty(145_000, 60.0, null)!!
        assertEquals(c1.id, c2.id)
        assertTrue(c3.id != c1.id)
    }

    @Test fun thresholds() {
        val d = CorrelationDetector()
        d.onFanDuty(0, 10.0, null)
        assertNull(d.onFanDuty(1_000, 29.0, null)) // 19 puntos: no
        assertTrue(d.onFanDuty(2_000, 49.0, null) != null) // 20 puntos
        assertNull(d.onFanDuty(3_000, 0.0, null)) // bajar no es subir
        d.onGenFc(0, 30.0, null)
        assertNull(d.onGenFc(5_000, 44.0, null))
        assertNull(d.onGenFc(20_000, 46.0, null)) // 16 puntos pero en mas de 10 s
        assertTrue(d.onGenFc(25_000, 61.0, null) != null) // 15 puntos en 5 s
        // Recuperacion de voltaje: a menos de 0,15 V de la linea base y de la misma fuente.
        d.onVoltageDrop(0, "ECU_0142", 13.2, 13.7, null, 1)
        assertNull(d.onVoltage(1_000, "ATRV", 13.7, null))
        assertNull(d.onVoltage(2_000, "ECU_0142", 13.5, null))
        assertEquals(SignalType.ECU_VOLTAGE_RECOVERY, d.onVoltage(3_000, "ECU_0142", 13.6, null)!!.signals.last().type)
        assertNull(d.onVoltage(4_000, "ECU_0142", 13.7, null)) // ya se recupero
    }

    @Test fun textsNeverAttributeCause() {
        val d = CorrelationDetector()
        d.onAcState(0, 0.0, null)
        d.onAcState(1_000, 1.0, null)
        d.onFanDuty(1_500, 0.0, null)
        d.onFanDuty(2_000, 50.0, null)
        d.onThermalRecovery(3_000, "Probable ventilador", 101.0, 96.0)
        d.onVoltageDrop(4_000, "ECU_0142", 13.0, 13.6, null, 2)
        d.onVoltage(5_000, "ECU_0142", 13.6, null)
        d.onAcState(60_000, 0.0, null)
        val texts = d.all.map { it.text } + d.all.flatMap { g -> g.signals.map { it.detail + " " + it.type.label } } + SignalType.entries.map { it.label }
        for (t in texts) {
            val low = t.lowercase()
            assertFalse(t, low.contains("causa"))
            assertFalse(t, low.contains("causó"))
            assertFalse(t, low.contains("provoc"))
            assertFalse(t, t.contains('\u2014'))
        }
        assertTrue(d.all.first().text.contains("ocurrieron juntos", ignoreCase = true))
    }

    /** Subida en ralenti desde el minimo de ese ralenti; en movimiento no cuenta. Recuperaciones por contexto. */
    @Test fun idleRiseAndRecoveriesBySetting() {
        val d = CorrelationDetector()
        assertNull(d.onCoolant(0, 95.0, idle = true))
        assertNull(d.onCoolant(2_000, 94.0, idle = true)) // nuevo minimo
        assertNull(d.onCoolant(4_000, 95.5, idle = true))
        val rise = d.onCoolant(6_000, 96.0, idle = true)!!.signals.last()
        assertEquals(SignalType.IDLE_TEMP_RISE, rise.type)
        assertEquals(94.0, rise.values["from_c"]!!, 0.0)
        assertNull(d.onCoolant(8_000, 97.0, idle = true)) // se mide desde 96 ahora
        assertNull(d.onCoolant(10_000, 99.0, idle = false)) // en movimiento: nada
        assertNull(d.onCoolant(12_000, 101.0, idle = true)) // ralenti nuevo: arranca en 101
        assertEquals(SignalType.THERMAL_RECOVERY_IDLE, d.onThermalRecovery(60_000, "x", 101.0, 97.0, idle = true).signals.last().type)
        assertEquals(SignalType.THERMAL_RECOVERY_MOVING, d.onThermalRecovery(200_000, "x", 99.0, 94.0, idle = false).signals.last().type)
        assertEquals(SignalType.THERMAL_RECOVERY, d.onThermalRecovery(400_000, "x", 99.0, 94.0).signals.last().type)
    }
}
