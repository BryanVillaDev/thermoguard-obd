package com.thermoguard.obd.core.alerts

import com.thermoguard.obd.core.thermal.ThermalState
import com.thermoguard.obd.core.thermal.ThermalStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertPolicyTest {

    private val policy = AlertPolicy(cooldownMs = 60_000, ackSilenceMs = 120_000)

    /** Estado con lectura fresca en [state]. */
    private fun st(state: ThermalState, now: Long) =
        ThermalStatus(state = state, lastLevel = state, currentC = 100.0, lastValidAt = now, ageMs = 0, isStale = false)

    @Test fun warningFiresOnceThenRespectsCooldown() {
        assertTrue(policy.evaluate(st(ThermalState.WARNING, 0), 0).fireNow)
        assertFalse(policy.evaluate(st(ThermalState.WARNING, 1_000), 1_000).fireNow)
        assertFalse(policy.evaluate(st(ThermalState.WARNING, 59_999), 59_999).fireNow)
        assertTrue(policy.evaluate(st(ThermalState.WARNING, 60_000), 60_000).fireNow)
    }

    @Test fun escalationFiresInsideCooldown() {
        policy.evaluate(st(ThermalState.WARNING, 0), 0)
        val d = policy.evaluate(st(ThermalState.CRITICAL, 5_000), 5_000)
        assertEquals(AlertLevel.CRITICAL, d.level)
        assertTrue(d.fireNow)
        assertTrue(d.continuousSound)
    }

    @Test fun acknowledgeSilencesButKeepsCritical() {
        policy.evaluate(st(ThermalState.CRITICAL, 0), 0)
        policy.acknowledge(1_000)
        val d = policy.evaluate(st(ThermalState.CRITICAL, 2_000), 2_000)
        assertEquals(AlertLevel.CRITICAL, d.level)
        assertTrue(d.acknowledged)
        assertFalse(d.continuousSound)
        assertFalse(d.fireNow)
        // Pasado el cooldown pero dentro del silencio: sigue callada.
        assertFalse(policy.evaluate(st(ThermalState.CRITICAL, 70_000), 70_000).fireNow)
        // Vencido el silencio vuelve a sonar.
        val after = policy.evaluate(st(ThermalState.CRITICAL, 121_000), 121_000)
        assertTrue(after.fireNow)
        assertTrue(after.continuousSound)
    }

    @Test fun ackAtWarningDoesNotBlockCritical() {
        policy.evaluate(st(ThermalState.WARNING, 0), 0)
        policy.acknowledge(1_000)
        val d = policy.evaluate(st(ThermalState.CRITICAL, 2_000), 2_000)
        assertTrue(d.fireNow)
        assertTrue(d.continuousSound)
        assertFalse(d.acknowledged)
    }

    @Test fun monitoringLostOnlyAfterValidReadingAndTenSeconds() {
        val never = ThermalStatus(state = ThermalState.SENSOR_UNAVAILABLE)
        assertEquals(AlertLevel.NONE, policy.evaluate(never, 30_000).level)

        val nine = ThermalStatus(state = ThermalState.STABLE, lastLevel = ThermalState.STABLE, currentC = 92.0, lastValidAt = 0, ageMs = 9_000)
        assertEquals(AlertLevel.NONE, policy.evaluate(nine, 9_000).level)

        val lost = ThermalStatus(state = ThermalState.SENSOR_UNAVAILABLE, lastLevel = ThermalState.STABLE, currentC = 92.0, lastValidAt = 0, ageMs = 10_001)
        val d = policy.evaluate(lost, 10_001)
        assertEquals(AlertLevel.MONITORING_LOST, d.level)
        assertTrue(d.fireNow)
        assertTrue(d.continuousSound)
    }

    @Test fun criticalKeptDuringShortGap() {
        val gap = ThermalStatus(state = ThermalState.CONNECTION_LOST, lastLevel = ThermalState.CRITICAL, currentC = 111.0, lastValidAt = 0, ageMs = 3_000)
        assertEquals(AlertLevel.CRITICAL, policy.evaluate(gap, 3_000).level)
    }

    @Test fun dropThenRiseFiresAgain() {
        assertTrue(policy.evaluate(st(ThermalState.WARNING, 0), 0).fireNow)
        assertFalse(policy.evaluate(st(ThermalState.STABLE, 1_000), 1_000).fireNow)
        assertTrue(policy.evaluate(st(ThermalState.WARNING, 2_000), 2_000).fireNow)
    }

    @Test fun monitoringLostAfterAcknowledgedCriticalStillSounds() {
        policy.evaluate(st(ThermalState.CRITICAL, 0), 0)
        policy.acknowledge(1_000)
        val lost = ThermalStatus(state = ThermalState.SENSOR_UNAVAILABLE, lastLevel = ThermalState.CRITICAL, currentC = 111.0, lastValidAt = 0, ageMs = 10_001)
        val d = policy.evaluate(lost, 10_001)
        assertEquals(AlertLevel.MONITORING_LOST, d.level)
        assertFalse(d.acknowledged)
        assertTrue(d.continuousSound)
    }

    @Test fun fanMissIsAudibleWarningWithItsMessage() {
        val d = policy.evaluate(st(ThermalState.STABLE, 0), 0, fanMiss = true)
        assertEquals(AlertLevel.WARNING, d.level)
        assertEquals(AlertReason.FAN_MISSED, d.reason)
        assertEquals(AlertMessages.FAN_MISSED, d.message)
        assertTrue(d.fireNow)
        assertFalse(d.continuousSound)
    }

    @Test fun fanMissSoundsInsideAnotherWarningCooldownThenRespectsCooldown() {
        val idle = st(ThermalState.ELEVATED, 0).copy(idleAnomaly = true)
        assertTrue(policy.evaluate(idle, 0).fireNow)
        val d = policy.evaluate(idle, 10_000, fanMiss = true)
        assertEquals(AlertReason.FAN_MISSED, d.reason)
        assertTrue(d.fireNow)
        assertFalse(policy.evaluate(idle, 20_000, fanMiss = true).fireNow)
        assertFalse(policy.evaluate(idle, 69_999, fanMiss = true).fireNow)
        assertTrue(policy.evaluate(idle, 70_000, fanMiss = true).fireNow)
    }

    @Test fun criticalLostAndTemperatureWarningOutrankFanMiss() {
        assertEquals(AlertReason.CRITICAL_TEMP, policy.classify(st(ThermalState.CRITICAL, 0), fanMiss = true).second)
        val lost = ThermalStatus(state = ThermalState.SENSOR_UNAVAILABLE, lastLevel = ThermalState.WARNING, currentC = 104.0, lastValidAt = 0, ageMs = 10_001)
        assertEquals(AlertReason.MONITORING_LOST, policy.classify(lost, fanMiss = true).second)
        assertEquals(AlertReason.WARNING_TEMP, policy.classify(st(ThermalState.WARNING, 0), fanMiss = true).second)
        assertEquals(AlertReason.FAN_MISSED, policy.classify(st(ThermalState.ELEVATED, 0).copy(rapidRise = true, idleAnomaly = true), fanMiss = true).second)
        // Escalar a critico con la sospecha activa suena y es continuo.
        policy.evaluate(st(ThermalState.ELEVATED, 0), 0, fanMiss = true)
        val c = policy.evaluate(st(ThermalState.CRITICAL, 1_000), 1_000, fanMiss = true)
        assertEquals(AlertLevel.CRITICAL, c.level)
        assertTrue(c.fireNow)
        assertTrue(c.continuousSound)
    }
}
