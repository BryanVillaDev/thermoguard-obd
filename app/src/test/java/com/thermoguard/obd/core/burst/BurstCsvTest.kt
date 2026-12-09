package com.thermoguard.obd.core.burst

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Locale

class BurstCsvTest {

    @Test fun fixedHeaderAndDotDecimalWhateverTheLocale() {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.GERMANY)
        try {
            val at = OffsetDateTime.parse("2026-12-05T23:50:58.381-05:00").toInstant().toEpochMilli()
            val text = BurstCsv.text(listOf(
                BurstSample(at + 1_000, BurstPlan.ECU_V, 13.74, "41 42 35 AE", 120),
                BurstSample(at, BurstPlan.FAN, 9.94, "62 03 B9 0C 2D", null),
                BurstSample(at + 2_000, BurstPlan.ECT, null, "NO DATA", 0),
            ), ZoneOffset.ofHours(-5))
            assertEquals(
                "timestamp,command,value,raw_hex,age_ms\n" +
                    "2026-12-05T23:50:58.381-05:00,2203B9,9.94,62 03 B9 0C 2D,\n" +
                    "2026-12-05T23:50:59.381-05:00,0142,13.74,41 42 35 AE,120\n" +
                    "2026-12-05T23:51:00.381-05:00,0105,,NO DATA,0\n",
                text,
            )
            assertEquals("burst_7.csv", BurstCsv.fileName(TransitionEvent(7, TransitionType.SUBE, at, 0.0, 9.94)))
        } finally {
            Locale.setDefault(before)
        }
    }
}
