package com.thermoguard.obd.core.telemetry

/** Calidad de una lectura cruda, para el CSV y el analisis posterior (tambien con IA). */
enum class ReadingFlag {
    /** Dentro del rango normal. */
    OK,
    /** Fuera de rango y sin confirmar por la lectura siguiente: se trata como mala lectura y se descarta. */
    ISOLATED_GLITCH,
    /** Malas lecturas aisladas que se repiten en la ventana: adaptador, contacto o modulo que contesta raro. */
    INTERMITTENT,
    /** Varias lecturas seguidas fuera de rango: condicion real (por ejemplo sobrevoltaje del regulador). */
    SUSTAINED,
}

/**
 * Separa una mala lectura de una condicion real mirando si se repite. Trabaja sobre lecturas crudas,
 * no sobre filas del CSV (que repiten la ultima lectura cada 2 s).
 */
class ReadingClassifier(
    private val normal: ClosedFloatingPointRange<Double>,
    private val confirmReadings: Int = 2,
    private val intermittentGlitches: Int = 3,
    private val windowMs: Long = 10 * 60 * 1000L,
) {
    data class Result(
        /** false = descartada: no se muestra ni se registra como valor. */
        val accepted: Boolean,
        /** Categoria vigente tras esta lectura. */
        val flag: ReadingFlag,
        /** Categoria que empieza con esta lectura (para registrar un evento una sola vez); null = sin cambio. */
        val escalatedTo: ReadingFlag? = null,
    )

    private var consecutiveOut = 0
    private val glitches = ArrayDeque<Long>()
    private var lastStateFlag = ReadingFlag.OK

    var flag = ReadingFlag.OK
        private set

    fun onReading(v: Double, ts: Long): Result {
        while (glitches.isNotEmpty() && ts - glitches.first() > windowMs) glitches.removeFirst()
        val accepted: Boolean
        if (v in normal) {
            // La lectura previa fuera de rango no se repitio: era una mala lectura aislada.
            if (consecutiveOut in 1 until confirmReadings) glitches.addLast(ts)
            consecutiveOut = 0
            accepted = true
            flag = if (glitches.size >= intermittentGlitches) ReadingFlag.INTERMITTENT else ReadingFlag.OK
        } else {
            consecutiveOut++
            accepted = consecutiveOut >= confirmReadings
            flag = if (accepted) ReadingFlag.SUSTAINED else ReadingFlag.ISOLATED_GLITCH
        }
        // ISOLATED_GLITCH es provisional (puede pasar a SUSTAINED): no abre evento por si solo.
        val state = if (flag == ReadingFlag.ISOLATED_GLITCH) lastStateFlag else flag
        val escalated = state.takeIf { it != lastStateFlag && it != ReadingFlag.OK }
        lastStateFlag = state
        return Result(accepted, flag, escalated)
    }

    companion object {
        /** 0142 o ATRV: 11,5 V es bateria baja sin carga; mas de 15,2 V un regulador no deberia darlo. */
        fun voltage() = ReadingClassifier(11.5..15.2)
    }
}
