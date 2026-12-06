package com.thermoguard.obd.core.correlation

import java.util.Locale

/**
 * Tipos de senal que se cruzan en el tiempo. Los textos describen lo que se midio, nunca atribuyen un efecto
 * (misma regla que el monitor electrico).
 */
enum class SignalType(val label: String) {
    FAN_DEMAND_UP("Subió la demanda de la PCM al electroventilador"),
    COMPRESSOR_ON("Compresor del A/C activo"),
    COMPRESSOR_OFF("Compresor del A/C inactivo"),
    GEN_FC_UP("Subió el duty de campo del alternador (GEN_FC)"),
    ECU_VOLTAGE_DROP("Caída de voltaje en ralentí"),
    ECU_VOLTAGE_RECOVERY("El voltaje volvió a su línea base"),
    THERMAL_RECOVERY("Recuperación térmica"),
    THERMAL_RECOVERY_IDLE("Recuperación térmica en ralentí"),
    THERMAL_RECOVERY_MOVING("Recuperación térmica en movimiento"),
    IDLE_TEMP_RISE("Subió el refrigerante en ralentí"),
}

/**
 * Una senal con su hora, sus valores y la trama original. [pid]: clave del candidato del laboratorio
 * (PCM_03B9...) si sale de un PID experimental; null si sale del sondeo estandar o de otro motor.
 */
data class CorrelationSignal(
    val type: SignalType,
    val at: Long,
    val values: Map<String, Double?>,
    val raw: String?,
    val pid: String?,
    val detail: String,
)

/** Senales que cayeron dentro de la misma ventana. Solo con dos o mas es una coincidencia ("ocurrieron juntos"). */
data class CorrelationGroup(val id: Long, val startAt: Long, val signals: List<CorrelationSignal>) {
    val together get() = signals.size >= 2
    val endAt get() = signals.maxOf { it.at }

    /** "Ocurrieron juntos": coincidencia en el tiempo, sin relacion demostrada. */
    val text: String get() {
        val names = signals.map { it.type.label.replaceFirstChar { c -> c.lowercase(Locale.ROOT) } }.distinct()
        val list = if (names.size == 1) names[0] else names.dropLast(1).joinToString(", ") + " y " + names.last()
        val span = (endAt - startAt) / 1000
        return if (!together) "${signals[0].type.label}. Sin otra señal en ${CorrelationDetector.WINDOW_MS / 1000} s."
        else "Ocurrieron juntos en $span s: $list. Solo coinciden en el tiempo: no se atribuye una relación entre ellos."
    }
}

/**
 * Detector puro de coincidencias: recibe muestras, emite senales y las agrupa cuando caen dentro de [WINDOW_MS]
 * desde la primera del grupo. No decide alertas ni cambia el estado termico. La caida de voltaje en ralenti
 * (IDLE_VOLTAGE_DROP) y las recuperaciones termicas vienen de sus motores; aqui no se recalculan.
 */
class CorrelationDetector {

    private var nextId = 1L
    private val groups = mutableListOf<CorrelationGroup>()
    private var lastFan: Double? = null
    private var lastAc: Double? = null
    private val genFc = ArrayDeque<Pair<Long, Double>>()
    /** Caida pendiente de recuperacion: fuente, linea base y su hora. */
    private var pendingDrop: Triple<String, Double, Long>? = null
    /** Minimo del refrigerante desde que empezo el ralenti actual. */
    private var idleLow: Pair<Long, Double>? = null

    /** Todos los grupos de la sesion (los de una sola senal tambien, para no perderlas). */
    val all: List<CorrelationGroup> get() = groups.toList()

    /** Grupo con dos o mas senales cuya ventana contiene [now]: su id va a la fila del CSV. */
    fun activeId(now: Long): Long? = groups.lastOrNull { it.together && now in it.startAt..it.startAt + WINDOW_MS }?.id

    /** FAN_DEMAND_UP: de 0 a mas de 0, o un salto de [FAN_JUMP] puntos o mas. Solo lecturas validas. */
    fun onFanDuty(at: Long, pct: Double, raw: String?): CorrelationGroup? {
        val prev = lastFan
        lastFan = pct
        if (prev == null) return null
        if (!((prev == 0.0 && pct > 0.0) || pct - prev >= FAN_JUMP)) return null
        return add(CorrelationSignal(SignalType.FAN_DEMAND_UP, at, mapOf("fan_duty_prev_pct" to prev, "fan_duty_pct" to pct), raw, "PCM_03B9",
            String.format(Locale.US, "%.1f %% a %.1f %%", prev, pct)))
    }

    /** COMPRESSOR_ON y COMPRESSOR_OFF en cada cambio entre 0 y 1 (la primera lectura no es un cambio). */
    fun onAcState(at: Long, value: Double, raw: String?): CorrelationGroup? {
        if (value != 0.0 && value != 1.0) return null
        val prev = lastAc
        lastAc = value
        if (prev == null || prev == value) return null
        val type = if (value == 1.0) SignalType.COMPRESSOR_ON else SignalType.COMPRESSOR_OFF
        return add(CorrelationSignal(type, at, mapOf("ac_state" to value), raw, "PCM_099B", "AC_STATE ${prev.toInt()} a ${value.toInt()}"))
    }

    /** GEN_FC_UP: sube [GEN_FC_JUMP] puntos o mas respecto del minimo de los ultimos [GEN_FC_WINDOW_MS]. */
    fun onGenFc(at: Long, pct: Double, raw: String?): CorrelationGroup? {
        while (genFc.isNotEmpty() && at - genFc.first().first > GEN_FC_WINDOW_MS) genFc.removeFirst()
        val low = genFc.minByOrNull { it.second }
        genFc.addLast(at to pct)
        if (low == null || pct - low.second < GEN_FC_JUMP) return null
        genFc.clear()
        genFc.addLast(at to pct)
        return add(CorrelationSignal(SignalType.GEN_FC_UP, at, mapOf("gen_fc_from_pct" to low.second, "gen_fc_pct" to pct), raw, "PCM_16E8",
            String.format(Locale.US, "%.1f %% a %.1f %% en %d s", low.second, pct, (at - low.first) / 1000)))
    }

    /** El evento IDLE_VOLTAGE_DROP del monitor electrico, tal cual, con la mediana que uso como linea base. */
    fun onVoltageDrop(at: Long, source: String, valueV: Double?, baselineV: Double?, raw: String?, electricalEventId: Long): CorrelationGroup {
        if (baselineV != null) pendingDrop = Triple(source, baselineV, at)
        return add(CorrelationSignal(SignalType.ECU_VOLTAGE_DROP, at, mapOf("voltage_v" to valueV, "baseline_v" to baselineV), raw, null,
            "Evento eléctrico #$electricalEventId ($source)"))
    }

    /** Cada lectura valida de voltaje: tras una caida, ECU_VOLTAGE_RECOVERY al volver a menos de [RECOVERY_V] de la base. */
    fun onVoltage(at: Long, source: String, valueV: Double, raw: String?): CorrelationGroup? {
        val (src, base, _) = pendingDrop ?: return null
        if (src != source || kotlin.math.abs(valueV - base) >= RECOVERY_V) return null
        pendingDrop = null
        return add(CorrelationSignal(SignalType.ECU_VOLTAGE_RECOVERY, at, mapOf("voltage_v" to valueV, "baseline_v" to base), raw, null,
            String.format(Locale.US, "%.2f V frente a %.2f V de base (%s)", valueV, base, source)))
    }

    /**
     * Cierre de una recuperacion de ThermalIntelligence (en el minimo alcanzado). [idle]: true en ralenti o a muy
     * baja velocidad, false en movimiento, null si fue mixta o indeterminada.
     */
    fun onThermalRecovery(at: Long, typeLabel: String, peakC: Double, minC: Double, idle: Boolean? = null): CorrelationGroup {
        val type = when (idle) { true -> SignalType.THERMAL_RECOVERY_IDLE; false -> SignalType.THERMAL_RECOVERY_MOVING; null -> SignalType.THERMAL_RECOVERY }
        return add(CorrelationSignal(type, at, mapOf("peak_c" to peakC, "min_c" to minC), null, null,
            String.format(Locale.US, "%s: %.0f a %.0f °C", typeLabel, peakC, minC)))
    }

    /**
     * Cada lectura valida del refrigerante. En ralenti ([idle]: detenido con el motor en marcha), IDLE_TEMP_RISE
     * cuando sube [IDLE_RISE_C] o mas sobre el minimo de ese ralenti; luego se mide desde el valor nuevo.
     */
    fun onCoolant(at: Long, coolantC: Double, idle: Boolean): CorrelationGroup? {
        if (!idle) { idleLow = null; return null }
        val low = idleLow
        if (low == null || coolantC < low.second) { idleLow = at to coolantC; return null }
        if (coolantC - low.second < IDLE_RISE_C) return null
        idleLow = at to coolantC
        return add(CorrelationSignal(SignalType.IDLE_TEMP_RISE, at, mapOf("from_c" to low.second, "coolant_c" to coolantC), null, null,
            String.format(Locale.US, "%.0f a %.0f °C en %d s detenido", low.second, coolantC, (at - low.first) / 1000)))
    }

    /** Agrega la senal al grupo abierto si cae en su ventana; si no, abre otro. Devuelve el grupo actualizado. */
    private fun add(s: CorrelationSignal): CorrelationGroup {
        val i = groups.indexOfLast { s.at in it.startAt..it.startAt + WINDOW_MS }
        val g = if (i >= 0) groups[i].copy(signals = (groups[i].signals + s).sortedBy { it.at })
        else CorrelationGroup(nextId++, s.at, listOf(s))
        if (i >= 0) groups[i] = g else groups += g
        while (groups.size > MAX_GROUPS) groups.removeAt(0)
        return g
    }

    companion object {
        const val WINDOW_MS = 30_000L
        const val FAN_JUMP = 20.0
        const val GEN_FC_JUMP = 15.0
        const val GEN_FC_WINDOW_MS = 10_000L
        const val RECOVERY_V = 0.15
        const val IDLE_RISE_C = 2.0
        const val MAX_GROUPS = 500
    }
}
