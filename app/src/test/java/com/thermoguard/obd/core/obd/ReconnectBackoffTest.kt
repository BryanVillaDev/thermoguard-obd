package com.thermoguard.obd.core.obd

import org.junit.Assert.assertEquals
import org.junit.Test

class ReconnectBackoffTest {

    @Test fun exponentialCappedAt30s() {
        assertEquals(listOf(1000L, 2000L, 4000L, 8000L, 16000L, 30000L, 30000L), (1..7).map { ReconnectBackoff.delayFor(it) })
        assertEquals(0L, ReconnectBackoff.delayFor(0))
        assertEquals(30_000L, ReconnectBackoff.delayFor(100))
    }
}
