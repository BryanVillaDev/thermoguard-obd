package com.thermoguard.obd.core.thermal

/**
 * Lo medido en la prueba guiada (60 s sin A/C, 90 s con A/C, 60 s sin A/C). Todo nulable: null = no se midio.
 * Solo tipos primitivos para no depender de otras ramas.
 */
data class FanTestInput(
    /** Demanda maxima de la PCM al ventilador durante la fase con A/C (%). */
    val maxDemandAcPct: Double? = null,
    /** Segundos desde que se encendio el A/C hasta la primera demanda > 0. Null si no hubo demanda o no se midio. */
    val secondsToFirstDemand: Double? = null,
    /** Cambio de la excitacion del alternador (GEN_FC, %) al subir la demanda. */
    val excitationDeltaPct: Double? = null,
    /** Cuanto bajo el voltaje al subir la demanda (V, positivo = bajo): referencia previa menos el minimo. */
    val voltageDropV: Double? = null,
    /** dB del pico acustico nuevo sobre el fondo. 0 o negativo: no aparecio. */
    val acousticPeakDb: Double? = null,
    /** Pendiente de ECT en parado (°C/min) con demanda 0 y con demanda > 0 (ver [StationarySlope]). */
    val slopeZeroDemandCPerMin: Double? = null,
    val slopeWithDemandCPerMin: Double? = null,
    /** ECT al inicio de la fase y su tendencia durante la fase (°C/min). */
    val ectStartC: Double? = null,
    val ectTrendCPerMin: Double? = null,
)

/**
 * Umbrales iniciales. Ninguno es dato de Mazda: son puntos de partida a calibrar con pruebas reales.
 */
data class FanVerdictConfig(
    /** Hay demanda si la maxima supera esto. */
    val demandAbovePct: Double = 0.0,
    /** Demanda baja: maxima por debajo de esto (en el viaje 3 la primera demanda fue 9.94 %). */
    val lowDemandPct: Double = 10.0,
    /** Demanda tardia: la primera llega despues de esto (la fase con A/C dura 90 s). */
    val lateDemandSec: Double = 30.0,
    /** Escalon electrico: la excitacion sube al menos esto, o el voltaje cae al menos [stepVoltageDropV]. */
    val stepExcitationPct: Double = 5.0,
    val stepVoltageDropV: Double = 0.15,
    /** Aspas: pico de al menos esto es claro; entre 0 y esto, debil; 0 o menos, no aparecio. */
    val acousticClearDb: Double = 6.0,
    /** ECT subiendo: tendencia mayor que esto. */
    val ectRisingCPerMin: Double = 1.0,
    /** Bajo esta ECT de inicio el motor aun calienta y la subida no culpa a la PCM (igual que ThermalIntelConfig.warmFromC). */
    val warmFromC: Double = 80.0,
    /** "Pendiente igual": con demanda no queda al menos esto por debajo de la pendiente sin demanda. */
    val slopeSameToleranceCPerMin: Double = 1.0,
)

enum class FanVerdictOutcome(val text: String) {
    MODULE_MOTOR_OR_SUPPLY("Apunta a módulo, motor o alimentación del ventilador: hay demanda pero no hubo escalón eléctrico ni sonido de aspas."),
    MOTOR_SEIZED_OR_BLADES("Apunta a motor trabado o aspas: hubo demanda y escalón eléctrico, pero el sonido de aspas no apareció o fue débil."),
    CIRCULATION_PURGE_OR_RADIATOR("Apunta a circulación, purga o radiador: el ventilador responde, pero la pendiente de ECT no baja con demanda."),
    PCM_STRATEGY_OR_ECT_SENSOR("Apunta a la estrategia de la PCM o al sensor ECT: la demanda llegó tarde o baja mientras la ECT subía."),
    /** No cubierta por la tabla: todo normal y la pendiente baja con demanda. */
    CHAIN_OK("No apunta a la cadena del ventilador: hubo demanda, escalón, aspas y la pendiente bajó con demanda."),
    /** No cubierta: sin demanda y sin ECT caliente subiendo; la prueba no ejercito el ventilador. */
    NO_DEMAND("No apunta a nada: la PCM no pidió ventilador y la ECT no subía en caliente; repetir la prueba."),
    /** No cubierta: suena el ventilador sin escalon electrico; apunta a revisar la medicion (o ya giraba antes). */
    SOUND_WITHOUT_STEP("Apunta a revisar la medición: sonido de aspas sin escalón eléctrico (quizá ya giraba antes)."),
    INCONCLUSIVE("Inconcluso: falta una señal que la regla necesita."),
}

/**
 * Resultado: [rule] identifica la regla aplicada; [used] tiene los valores crudos consultados (en orden);
 * [missing] las señales que faltaron (solo con INCONCLUSIVE).
 */
data class FanVerdict(
    val outcome: FanVerdictOutcome,
    val rule: String,
    val used: Map<String, Double?>,
    val missing: List<String>,
    val input: FanTestInput,
    val config: FanVerdictConfig,
) {
    val text: String get() = outcome.text
}

object FanVerdictEngine {

    fun evaluate(input: FanTestInput, cfg: FanVerdictConfig = FanVerdictConfig()): FanVerdict {
        val used = LinkedHashMap<String, Double?>()
        fun read(name: String, v: Double?) = v.also { used[name] = it }
        fun done(o: FanVerdictOutcome, rule: String) =
            FanVerdict(o, rule, used, if (o == FanVerdictOutcome.INCONCLUSIVE) used.filterValues { it == null }.keys.toList() else emptyList(), input, cfg)

        val maxDemand = read("maxDemandAcPct", input.maxDemandAcPct) ?: return done(FanVerdictOutcome.INCONCLUSIVE, "demanda")
        val demanded = maxDemand > cfg.demandAbovePct

        // Demanda ausente, tardia o baja: solo culpa a la PCM o al ECT si la ECT subia ya en caliente.
        val late: Boolean
        if (demanded) {
            val sec = read("secondsToFirstDemand", input.secondsToFirstDemand) ?: return done(FanVerdictOutcome.INCONCLUSIVE, "demanda")
            late = sec > cfg.lateDemandSec
        } else late = false
        if (!demanded || late || maxDemand < cfg.lowDemandPct) {
            val start = read("ectStartC", input.ectStartC)
            val trend = read("ectTrendCPerMin", input.ectTrendCPerMin)
            if (start == null || trend == null) return done(FanVerdictOutcome.INCONCLUSIVE, "demanda_tardia_o_baja")
            if (start >= cfg.warmFromC && trend > cfg.ectRisingCPerMin) return done(FanVerdictOutcome.PCM_STRATEGY_OR_ECT_SENSOR, "demanda_tardia_o_baja")
            if (!demanded) return done(FanVerdictOutcome.NO_DEMAND, "sin_demanda")
            // Tardia o baja pero sin ECT subiendo en caliente: hubo demanda, se sigue con la cadena electrica.
        }

        val exc = read("excitationDeltaPct", input.excitationDeltaPct)
        val drop = read("voltageDropV", input.voltageDropV)
        val step = when {
            (exc != null && exc >= cfg.stepExcitationPct) || (drop != null && drop >= cfg.stepVoltageDropV) -> true
            exc != null && drop != null -> false
            else -> return done(FanVerdictOutcome.INCONCLUSIVE, "escalon_electrico") // un "no" exige ambas senales
        }
        val db = read("acousticPeakDb", input.acousticPeakDb) ?: return done(FanVerdictOutcome.INCONCLUSIVE, "aspas")
        val bladesClear = db >= cfg.acousticClearDb
        val bladesAny = db > 0.0

        if (!step) return if (bladesAny) done(FanVerdictOutcome.SOUND_WITHOUT_STEP, "sonido_sin_escalon")
        else done(FanVerdictOutcome.MODULE_MOTOR_OR_SUPPLY, "sin_escalon_sin_aspas")
        if (!bladesClear) return done(FanVerdictOutcome.MOTOR_SEIZED_OR_BLADES, "escalon_aspas_no_o_debil")

        val s0 = read("slopeZeroDemandCPerMin", input.slopeZeroDemandCPerMin)
        val s1 = read("slopeWithDemandCPerMin", input.slopeWithDemandCPerMin)
        if (s0 == null || s1 == null) return done(FanVerdictOutcome.INCONCLUSIVE, "pendiente")
        // "Igual" incluye "peor con demanda": lo que importa es que la demanda no la baja.
        return if (s1 > s0 - cfg.slopeSameToleranceCPerMin) done(FanVerdictOutcome.CIRCULATION_PURGE_OR_RADIATOR, "pendiente_igual")
        else done(FanVerdictOutcome.CHAIN_OK, "pendiente_baja")
    }
}
