package com.thermoguard.obd.core.thermal

import com.thermoguard.obd.core.thermal.FanVerdictOutcome.CHAIN_OK
import com.thermoguard.obd.core.thermal.FanVerdictOutcome.CIRCULATION_PURGE_OR_RADIATOR
import com.thermoguard.obd.core.thermal.FanVerdictOutcome.INCONCLUSIVE
import com.thermoguard.obd.core.thermal.FanVerdictOutcome.MODULE_MOTOR_OR_SUPPLY
import com.thermoguard.obd.core.thermal.FanVerdictOutcome.MOTOR_SEIZED_OR_BLADES
import com.thermoguard.obd.core.thermal.FanVerdictOutcome.NO_DEMAND
import com.thermoguard.obd.core.thermal.FanVerdictOutcome.PCM_STRATEGY_OR_ECT_SENSOR
import com.thermoguard.obd.core.thermal.FanVerdictOutcome.SOUND_WITHOUT_STEP
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FanVerdictTest {

    /** Todo normal: demanda pronta y alta, escalon, aspas claras y la pendiente baja con demanda. */
    private val ok = FanTestInput(
        maxDemandAcPct = 45.0, secondsToFirstDemand = 4.0,
        excitationDeltaPct = 12.0, voltageDropV = 0.3,
        acousticPeakDb = 10.0,
        slopeZeroDemandCPerMin = 5.0, slopeWithDemandCPerMin = -2.0,
        ectStartC = 98.0, ectTrendCPerMin = 0.0,
    )

    private fun check(i: FanTestInput, expected: FanVerdictOutcome) = FanVerdictEngine.evaluate(i).also {
        assertEquals(it.rule, expected, it.outcome)
        assertTrue(it.text, it.text.startsWith("Apunta a") || it.text.startsWith("No apunta") || it.text.startsWith("Inconcluso"))
    }

    @Test fun demandNoStepNoBlades() {
        val v = check(ok.copy(excitationDeltaPct = 0.5, voltageDropV = 0.02, acousticPeakDb = 0.0), MODULE_MOTOR_OR_SUPPLY)
        assertEquals("sin_escalon_sin_aspas", v.rule)
        assertEquals(0.5, v.used["excitationDeltaPct"])
        assertEquals(0.02, v.used["voltageDropV"])
        assertEquals(0.0, v.used["acousticPeakDb"])
    }

    @Test fun demandStepNoOrWeakBlades() {
        check(ok.copy(acousticPeakDb = -1.0), MOTOR_SEIZED_OR_BLADES)
        check(ok.copy(acousticPeakDb = 3.0), MOTOR_SEIZED_OR_BLADES)
        // Basta una de las dos senales electricas para el escalon.
        check(ok.copy(excitationDeltaPct = null, acousticPeakDb = 0.0), MOTOR_SEIZED_OR_BLADES)
    }

    @Test fun everythingRespondsButSlopeSame() {
        val v = check(ok.copy(slopeWithDemandCPerMin = 4.5), CIRCULATION_PURGE_OR_RADIATOR)
        assertEquals(5.0, v.used["slopeZeroDemandCPerMin"])
        assertEquals(4.5, v.used["slopeWithDemandCPerMin"])
        check(ok.copy(slopeWithDemandCPerMin = 6.0), CIRCULATION_PURGE_OR_RADIATOR) // peor con demanda
    }

    @Test fun lateOrLowDemandWithEctRising() {
        check(ok.copy(secondsToFirstDemand = 70.0, ectTrendCPerMin = 4.0), PCM_STRATEGY_OR_ECT_SENSOR)
        check(ok.copy(maxDemandAcPct = 9.94, ectTrendCPerMin = 4.0), PCM_STRATEGY_OR_ECT_SENSOR)
        check(ok.copy(maxDemandAcPct = 0.0, secondsToFirstDemand = null, ectTrendCPerMin = 4.0), PCM_STRATEGY_OR_ECT_SENSOR)
        // En frio la ECT sube por calentamiento: no culpa a la PCM.
        check(ok.copy(maxDemandAcPct = 0.0, secondsToFirstDemand = null, ectStartC = 60.0, ectTrendCPerMin = 4.0), NO_DEMAND)
    }

    @Test fun uncoveredCombinations() {
        val v = check(ok, CHAIN_OK)
        assertEquals("pendiente_baja", v.rule)
        assertTrue(v.missing.isEmpty())
        check(ok.copy(maxDemandAcPct = 0.0, secondsToFirstDemand = null), NO_DEMAND)
        check(ok.copy(excitationDeltaPct = 0.0, voltageDropV = 0.0), SOUND_WITHOUT_STEP)
        // Tardia pero sin ECT subiendo: hubo demanda, se evalua la cadena.
        check(ok.copy(secondsToFirstDemand = 70.0), CHAIN_OK)
    }

    @Test fun inconclusiveForEachMissingSignal() {
        fun missing(i: FanTestInput, signal: String) {
            val v = check(i, INCONCLUSIVE)
            assertEquals(listOf(signal), v.missing)
            assertTrue(v.used.containsKey(signal))
        }
        missing(ok.copy(maxDemandAcPct = null), "maxDemandAcPct")
        missing(ok.copy(secondsToFirstDemand = null), "secondsToFirstDemand")
        // Un "no" electrico exige ambas senales.
        missing(ok.copy(excitationDeltaPct = null, voltageDropV = 0.0), "excitationDeltaPct")
        missing(ok.copy(excitationDeltaPct = 0.0, voltageDropV = null), "voltageDropV")
        missing(ok.copy(acousticPeakDb = null), "acousticPeakDb")
        missing(ok.copy(slopeZeroDemandCPerMin = null), "slopeZeroDemandCPerMin")
        missing(ok.copy(slopeWithDemandCPerMin = null), "slopeWithDemandCPerMin")
        missing(ok.copy(maxDemandAcPct = 5.0, ectStartC = null), "ectStartC")
        missing(ok.copy(maxDemandAcPct = 5.0, ectTrendCPerMin = null), "ectTrendCPerMin")
        // Una senal que la regla no usa no vuelve inconcluso el resultado.
        val v = check(ok.copy(ectStartC = null, ectTrendCPerMin = null), CHAIN_OK)
        assertFalse(v.used.containsKey("ectStartC"))
    }
}
