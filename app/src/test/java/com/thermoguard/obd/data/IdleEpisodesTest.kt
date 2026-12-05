package com.thermoguard.obd.data

import com.thermoguard.obd.data.database.SampleEntity
import com.thermoguard.obd.data.repository.findIdleHeatEpisodes
import org.junit.Assert.assertEquals
import org.junit.Test

class IdleEpisodesTest {

    private fun s(sec: Int, c: Double?, speed: Double?, rpm: Double? = 750.0) = SampleEntity(
        sessionId = 1, timestamp = sec * 1000L, coolantC = c, rpm = rpm, speedKmh = speed,
        engineLoadPct = null, voltageV = null, trendCPerMin = null, thermalState = "NORMAL", dataQuality = "OK",
    )

    @Test fun detectsRiseWhileStopped() {
        val samples = listOf(s(0, 95.0, 40.0)) + (1..40).map { s(it, 95.0 + it * 0.1, 0.0) } + s(41, 99.0, 30.0)
        val ep = findIdleHeatEpisodes(samples).single()
        assertEquals(1000L, ep.startTs)
        assertEquals(40_000L, ep.endTs)
        assertEquals(95.1, ep.startC, 1e-9)
        assertEquals(99.0, ep.maxC, 1e-9)
    }

    @Test fun ignoresShortStops() {
        val samples = (0..20).map { s(it, 95.0 + it, 0.0) }
        assertEquals(0, findIdleHeatEpisodes(samples).size)
    }

    @Test fun ignoresSmallRise() {
        val samples = (0..60).map { s(it, 95.0 + it * 0.01, 0.0) }
        assertEquals(0, findIdleHeatEpisodes(samples).size)
    }

    @Test fun engineOffOrUnknownSpeedIsNotIdle() {
        assertEquals(0, findIdleHeatEpisodes((0..60).map { s(it, 95.0 + it, 0.0, rpm = 0.0) }).size)
        assertEquals(0, findIdleHeatEpisodes((0..60).map { s(it, 95.0 + it, null) }).size)
    }

    @Test fun missingRpmStillCountsAndNullCoolantIsSkipped() {
        val samples = (0..60).map { s(it, if (it % 2 == 0) 95.0 + it * 0.1 else null, 2.0, rpm = null) }
        val ep = findIdleHeatEpisodes(samples).single()
        assertEquals(95.0, ep.startC, 1e-9)
        assertEquals(101.0, ep.endC, 1e-9)
    }

    @Test fun dataGapSplitsEpisode() {
        val samples = (0..20).map { s(it, 95.0 + it * 0.2, 0.0) } + (60..80).map { s(it, 99.0 + it * 0.2, 0.0) }
        assertEquals(0, findIdleHeatEpisodes(samples).size)
    }
}
