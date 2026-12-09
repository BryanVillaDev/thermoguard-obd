package com.thermoguard.obd.core.burst

import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Texto de burst_<evento>.csv. Solo arma el texto: guardarlo lo hace la integracion. */
object BurstCsv {
    const val HEADER = "timestamp,command,value,raw_hex,age_ms"

    fun fileName(event: TransitionEvent) = "burst_${event.id}.csv"

    fun text(samples: List<BurstSample>, zone: ZoneId = ZoneId.systemDefault()): String = buildString {
        append(HEADER).append('\n')
        for (s in samples.sortedBy { it.atMs }) {
            append(Instant.ofEpochMilli(s.atMs).atZone(zone).toOffsetDateTime().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)).append(',')
            append(cell(s.command)).append(',')
            // BigDecimal: punto decimal siempre y sin notacion cientifica, sin depender del Locale.
            append(s.value?.takeIf { it.isFinite() }?.let { BigDecimal.valueOf(it).toPlainString() } ?: "").append(',')
            append(cell(s.rawHex ?: "")).append(',')
            append(s.ageMs?.toString() ?: "").append('\n')
        }
    }

    private fun cell(v: String) = if (v.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + v.replace("\"", "\"\"") + "\"" else v
}
