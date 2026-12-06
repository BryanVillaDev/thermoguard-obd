package com.thermoguard.obd.core.obd.lab

/** Fases que marca el usuario; el climatizador lo maneja el con sus manos: la app nunca ejecuta actuadores. */
enum class AcPhase(val label: String) {
    AC_OFF("A/C apagado"),
    AC_ON("A/C encendido"),
    DEFROST("Desempañado"),
}

data class PhaseRecord(val phase: AcPhase, val startedAt: Long, val endedAt: Long? = null)

/** Lo que se comprobo al empezar. Caja en P y freno de estacionamiento no se pueden leer: los confirma el usuario. */
data class GuidedPreconditions(val parkConfirmed: Boolean, val brakeConfirmed: Boolean, val speedKmh: Double?, val rpm: Double?)

/** Una consulta durante la prueba: fase, hora, trama original y el sondeo normal de ese momento (con sus horas). */
data class GuidedSample(
    val at: Long,
    val phase: AcPhase?,
    val key: String,
    val command: String,
    val raw: String,
    val payloadHex: String?,
    val status: ValidationStatus,
    val values: Map<String, Double?>,
    val base: BaseSample,
)

data class GuidedTest(
    val startedAt: Long,
    val preconditions: GuidedPreconditions,
    /** Candidatos que se consultan en ciclo (solo los que ya respondieron). */
    val keys: List<String>,
    val phases: List<PhaseRecord> = emptyList(),
    val samples: List<GuidedSample> = emptyList(),
    val endedAt: Long? = null,
    val endReason: String? = null,
    val cursor: Int = 0,
) {
    val current: PhaseRecord? get() = phases.lastOrNull()?.takeIf { it.endedAt == null }

    fun startPhase(p: AcPhase, now: Long) = closePhase(now).let { it.copy(phases = it.phases + PhaseRecord(p, now)) }

    fun closePhase(now: Long) = current?.let { c -> copy(phases = phases.dropLast(1) + c.copy(endedAt = now)) } ?: this

    fun finish(reason: String, now: Long) = if (endedAt != null) this else closePhase(now).copy(endedAt = now, endReason = reason)
}

data class Stats(val n: Int, val mean: Double, val min: Double, val max: Double)

data class PhaseSummary(val record: PhaseRecord, val stats: Map<String, Stats>)

object GuidedTests {
    /** Cada fase sugiere 60 s (cuenta regresiva); el usuario puede cerrarla antes. */
    const val PHASE_SUGGESTED_MS = 60_000L
    /** Una consulta experimental por segundo como maximo. */
    const val QUERY_GAP_MS = 1_000L
    const val MIN_RPM = 400.0
    const val MAX_SAMPLES = 3_600
    const val WARNING = "No provoque un sobrecalentamiento para esta prueba."

    /** AC_STATE, FAN_DUTY, GEN_V, GEN_FC y TFT; 221104 nunca (es solo de descubrimiento). ECT, VPWR, ATRV, RPM y carga salen del sondeo normal. */
    val SIGNAL_KEYS = listOf("PCM_099B", "PCM_03B9", "PCM_16E9", "PCM_16E8", "TCM_1E1C")

    /** Senales del resumen: del sondeo normal y "candidato.senal" de las consultas experimentales. */
    val SUMMARY_SIGNALS: List<Pair<String, (GuidedSample) -> Double?>> = listOf(
        "AC_STATE" to { s: GuidedSample -> s.values["AC_STATE"].takeIf { s.key == "PCM_099B" } },
        "FAN_DUTY_%" to { s: GuidedSample -> s.values["FAN_DUTY"].takeIf { s.key == "PCM_03B9" } },
        "ECT_C" to { s: GuidedSample -> s.base.coolantC },
        "GEN_V" to { s: GuidedSample -> s.values["GEN_V"].takeIf { s.key == "PCM_16E9" } },
        "GEN_FC_%" to { s: GuidedSample -> s.values["GEN_FC"].takeIf { s.key == "PCM_16E8" } },
        "VPWR_0142_V" to { s: GuidedSample -> s.base.ecuV },
        "ATRV_V" to { s: GuidedSample -> s.base.atrvV },
        "RPM" to { s: GuidedSample -> s.base.rpm },
        "LOAD_%" to { s: GuidedSample -> s.base.loadPct },
        "TFT_C" to { s: GuidedSample -> s.values["TFT"].takeIf { s.key == "TCM_1E1C" } },
    )

    /** [block] es LabSafety.blockReason (velocidad 0 reciente, ECU respondiendo, sin advertencia termica). */
    fun blockReason(block: String?, rpm: Double?, parkConfirmed: Boolean, brakeConfirmed: Boolean): String? = when {
        block != null -> block
        rpm == null || rpm <= MIN_RPM -> "Motor en marcha sin confirmar: se necesitan más de ${MIN_RPM.toInt()} RPM"
        !parkConfirmed -> "Confirme que la caja está en P"
        !brakeConfirmed -> "Confirme que el freno de estacionamiento está aplicado"
        else -> null
    }

    /** Media, minimo y maximo de cada senal por fase (las muestras dentro de su inicio y fin). */
    fun summary(t: GuidedTest, now: Long = t.endedAt ?: Long.MAX_VALUE): List<PhaseSummary> = t.phases.map { p ->
        val end = p.endedAt ?: now
        val inPhase = t.samples.filter { it.at in p.startedAt..end }
        PhaseSummary(p, SUMMARY_SIGNALS.mapNotNull { (name, pick) ->
            val v = inPhase.mapNotNull(pick)
            if (v.isEmpty()) null else name to Stats(v.size, v.average(), v.min(), v.max())
        }.toMap())
    }
}
