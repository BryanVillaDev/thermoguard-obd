package com.thermoguard.obd.core.obd

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchingPrefixTest {
    @Test
    fun dataOnSameLineAsSearchingIsKept() {
        val r = Elm327Parser.parse("SEARCHING...41 05 82\r\r", "0105")
        assertEquals(ElmResponse.Ok(listOf("41 05 82")), r)
        assertEquals(90.0, PidDecoder.decodeResponse(Metric.COOLANT, r)!!, 0.0)
    }
}
