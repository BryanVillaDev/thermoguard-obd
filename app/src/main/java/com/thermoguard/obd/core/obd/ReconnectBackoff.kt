package com.thermoguard.obd.core.obd

/** Backoff exponencial de reconexion: 1, 2, 4, 8, 16, 30, 30... segundos. */
object ReconnectBackoff {
    const val MAX_MS = 30_000L

    fun delayFor(attempt: Int): Long = if (attempt <= 0) 0 else minOf(MAX_MS, 1000L shl minOf(attempt - 1, 5))
}
