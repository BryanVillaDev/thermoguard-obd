package com.thermoguard.obd.simulation

import com.thermoguard.obd.core.obd.Elm327Client
import com.thermoguard.obd.core.obd.ExperimentalDid
import com.thermoguard.obd.core.obd.Metric
import com.thermoguard.obd.core.obd.PidDecoder
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/** El sondeo del tablero lee FAN_DUTY y AC_STATE con readDid (ATH0, 7E0 y vuelta a 7DF) por la misma cola. */
class MockExperimentalTest {

    @Test fun fanScenarioAnswersAndOthersReject() = runTest {
        val clock = { testScheduler.currentTime }
        for ((scenario, expected) in listOf(SimScenario.FAN_CYCLING_OK to ExperimentalDid.Outcome.POSITIVE, SimScenario.STABLE_94 to ExperimentalDid.Outcome.NEGATIVE)) {
            val t = MockObdTransport(SimulatedVehicle(scenario, 1.0, clock)).apply { open() }
            val c = Elm327Client(t, clock)
            c.initialize()
            for (m in listOf(Metric.FAN_DUTY, Metric.AC_STATE)) {
                val r = c.readDid("7E0", m.command)
                assertEquals("$scenario $m", expected, ExperimentalDid.read(m, r).outcome)
            }
            if (expected == ExperimentalDid.Outcome.POSITIVE) {
                assertEquals(0.0, PidDecoder.decodeResponse(Metric.FAN_DUTY, c.readDid("7E0", Metric.FAN_DUTY.command))!!, 0.01)
            }
            // La cabecera funcional quedo restaurada: el refrigerante sigue respondiendo.
            assertNotNull(PidDecoder.decodeResponse(Metric.COOLANT, c.command("0105")))
        }
    }
}
