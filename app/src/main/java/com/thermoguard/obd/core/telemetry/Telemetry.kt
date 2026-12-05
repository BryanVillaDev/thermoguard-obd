package com.thermoguard.obd.core.telemetry

import com.thermoguard.obd.core.obd.Metric

enum class DataQuality { GOOD, STALE, NO_DATA, ERROR }

enum class Availability { UNKNOWN, SUPPORTED, UNSUPPORTED }

/** Una lectura. [value] es null cuando no hay dato: nunca se inventa un valor. */
data class Sample(
    val metric: Metric,
    val value: Double?,
    val timestamp: Long,
    val quality: DataQuality,
    val availability: Availability,
)

/** Ultima muestra por metrica. */
data class TelemetrySnapshot(val samples: Map<Metric, Sample> = emptyMap()) {
    operator fun get(m: Metric): Sample? = samples[m]

    /** Valor solo si es reciente y bueno. */
    fun fresh(m: Metric, now: Long, maxAgeMs: Long = 5000): Double? =
        samples[m]?.takeIf { it.quality == DataQuality.GOOD && it.value != null && now - it.timestamp <= maxAgeMs }?.value

    fun with(s: Sample) = copy(samples = samples + (s.metric to s))
}
