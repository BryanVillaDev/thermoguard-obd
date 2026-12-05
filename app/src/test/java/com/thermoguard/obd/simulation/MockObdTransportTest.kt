package com.thermoguard.obd.simulation

import com.thermoguard.obd.core.obd.DtcDecoder
import com.thermoguard.obd.core.obd.Elm327Client
import com.thermoguard.obd.core.obd.ElmError
import com.thermoguard.obd.core.obd.ElmResponse
import com.thermoguard.obd.core.obd.Metric
import com.thermoguard.obd.core.obd.PidDecoder
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/** Vehiculo, transporte y cliente comparten el reloj virtual de runTest: deterministas y rapidos. */
@OptIn(ExperimentalCoroutinesApi::class)
class MockObdTransportTest {

    private suspend fun TestScope.connect(scenario: SimScenario, timeScale: Double = 1.0): Pair<Elm327Client, SimulatedVehicle> {
        val clock = { testScheduler.currentTime }
        val vehicle = SimulatedVehicle(scenario, timeScale, clock)
        val t = MockObdTransport(vehicle)
        t.open()
        return Elm327Client(t, clock) to vehicle
    }

    @Test fun initThroughClientAndReadCoolant() = runTest {
        val (c, _) = connect(SimScenario.STABLE_94)
        val init = c.initialize()
        assertTrue(init.ecuResponded)
        assertTrue(c.isCan)
        val pids = c.detectSupportedPids(init.firstBitmap)
        assertTrue(pids.containsAll(listOf(0x04, 0x05, 0x0C, 0x0D, 0x0F, 0x20, 0x40, 0x42, 0x5C)))
        val temp = PidDecoder.decodeResponse(Metric.COOLANT, c.command("0105"))
        assertNotNull(temp)
        assertTrue("fuera de rango: $temp", temp!! in 92.0..96.0)
        val rpm = PidDecoder.decodeResponse(Metric.RPM, c.command("010C"))!!
        assertTrue(rpm in 700.0..3000.0)
        val volts = PidDecoder.decodeResponse(Metric.ECU_VOLTAGE, c.command("0142"))!!
        assertTrue(volts in 13.8..14.4)
        val atrv = PidDecoder.decodeResponse(Metric.ADAPTER_VOLTAGE, c.command("ATRV"))!!
        assertTrue(atrv in 13.5..14.5)
        assertTrue(c.command("03").let { it is ElmResponse.Ok && DtcDecoder.parse(it.lines, 3, c.isCan).isEmpty() })
    }

    @Test fun secondaryUnsupportedOmits0x42() = runTest {
        val (c, _) = connect(SimScenario.SECONDARY_UNSUPPORTED)
        val init = c.initialize()
        val pids = c.detectSupportedPids(init.firstBitmap)
        assertTrue(0x05 in pids && 0x0C in pids)
        assertFalse(0x42 in pids || 0x0F in pids || 0x5C in pids)
        val r = c.command("0142")
        assertTrue(r is ElmResponse.Error && r.error == ElmError.NO_DATA)
    }

    @Test fun ecuNoResponse() = runTest {
        val (c, _) = connect(SimScenario.ECU_NO_RESPONSE)
        val init = c.initialize()
        assertFalse(init.ecuResponded)
        assertEquals(ElmError.UNABLE_TO_CONNECT, init.error)
        assertNull(PidDecoder.decodeResponse(Metric.COOLANT, c.command("0105")))
    }

    @Test fun trafficJamStoresP0217AndIdles() = runTest {
        val (c, _) = connect(SimScenario.TRAFFIC_JAM_115)
        c.initialize()
        val r = c.command("03") as ElmResponse.Ok
        assertEquals(listOf("P0217"), DtcDecoder.parse(r.lines, 3, c.isCan))
        assertEquals(0.0, PidDecoder.decodeResponse(Metric.SPEED, c.command("010D"))!!, 0.0)
    }

    @Test fun staleDataOnlyCoolantStops() = runTest {
        val (c, _) = connect(SimScenario.STALE_DATA)
        c.initialize()
        assertNotNull(PidDecoder.decodeResponse(Metric.COOLANT, c.command("0105")))
        delay(30_000 - testScheduler.currentTime)
        assertNull(PidDecoder.decodeResponse(Metric.COOLANT, c.command("0105")))
        assertNotNull(PidDecoder.decodeResponse(Metric.RPM, c.command("010C")))
        delay(50_000 - testScheduler.currentTime)
        assertNotNull(PidDecoder.decodeResponse(Metric.COOLANT, c.command("0105")))
    }

    @Test fun btDisconnectDropsLinkAndComesBack() = runTest {
        val clock = { testScheduler.currentTime }
        val vehicle = SimulatedVehicle(SimScenario.BT_DISCONNECT, 10.0, clock)
        val t = MockObdTransport(vehicle)
        t.open()
        delay(21_000)
        try {
            t.read(100)
            fail("esperaba IOException con el enlace caido")
        } catch (_: IOException) {
        }
        try {
            MockObdTransport(vehicle).open()
            fail("open debe fallar con el enlace caido")
        } catch (_: IOException) {
        }
        delay(8_000)
        val again = MockObdTransport(vehicle)
        again.open()
        assertTrue(Elm327Client(again, clock).initialize().ecuResponded)
    }

    @Test fun vehicleProfiles() {
        var now = 0L
        val jam = SimulatedVehicle(SimScenario.TRAFFIC_JAM_115, 1.0) { now }
        assertEquals(92.0, jam.coolantC!!, 0.5)
        now = 5 * 60_000L
        assertEquals(102.0, jam.coolantC!!, 0.5)
        now = 30 * 60_000L
        assertEquals(115.0, jam.coolantC!!, 0.5)
        assertEquals(0.0, jam.speedKmh!!, 0.0)
        assertTrue(jam.rpm!! in 700.0..800.0)

        now = 0L
        val warm = SimulatedVehicle(SimScenario.NORMAL_WARMUP, 10.0) { now }
        assertEquals(25.0, warm.coolantC!!, 0.5)
        now = 48_000L // 8 min simulados
        assertEquals(92.0, warm.coolantC!!, 0.5)
        now = 120_000L
        assertTrue(warm.coolantC!! in 89.5..94.5)
        assertEquals(warm.coolantC!! + 5, warm.oilC!!, 1e-9)

        now = 0L
        val sudden = SimulatedVehicle(SimScenario.SUDDEN_CRITICAL, 10.0) { now }
        now = 29_000L
        assertTrue(sudden.coolantC!! < 95)
        now = 31_000L
        assertTrue(sudden.coolantC!! > 110)

        // Los escenarios del electroventilador van en tiempo real aunque la escala sea 10x.
        now = 0L
        val fan = SimulatedVehicle(SimScenario.FAN_CYCLING_OK, 10.0) { now }
        assertEquals(95.0, fan.coolantC!!, 0.5)
        now = 120_000L
        assertEquals(100.0, fan.coolantC!!, 0.5)
        now = 150_000L
        assertEquals(95.0, fan.coolantC!!, 0.5)
        assertEquals(0.0, fan.speedKmh!!, 0.0)
        now = 0L
        val failing = SimulatedVehicle(SimScenario.FAN_FAILURE, 10.0) { now }
        now = 30 * 60_000L
        assertEquals(112.0, failing.coolantC!!, 0.5)
    }
}
