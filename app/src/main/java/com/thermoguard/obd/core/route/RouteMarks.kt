package com.thermoguard.obd.core.route

/**
 * Marcas de la prueba de ruta. Las de estado (A/C, caja, luces) quedan vigentes hasta que se cambian y van en
 * todas las filas; las de evento son un toque con hora. Una sola fuente: el hub y la pantalla llaman al mismo
 * [RouteMarks.mark] del servicio, asi una marca hecha en uno aparece en el otro.
 */
enum class MarkType(val csv: String, val label: String, val isState: Boolean = false) {
    AC("AC", "A/C", isState = true),
    GEAR("GEAR", "Caja", isState = true),
    LIGHTS("LIGHTS", "Luces y desempañador", isState = true),
    FAN_SPINNING("FAN_SPINNING", "Vi girar el ventilador"),
    FAN_STILL("FAN_STILL", "Ventilador quieto"),
    TEMP_LIGHT("TEMP_LIGHT", "Testigo de temperatura"),
    AC_NOT_COOLING("AC_NOT_COOLING", "A/C dejó de enfriar"),
    SMELL_STEAM("SMELL_STEAM", "Olor o vapor"),
    TRAFFIC_STOP("TRAFFIC_STOP", "Detenido en trancón"),
    STEEP_CLIMB("STEEP_CLIMB", "Subida fuerte"),
    NOTE("NOTE", "Nota"),
}

enum class MarkSource { HUB, SCREEN }

data class Mark(
    val id: Long,
    val at: Long,
    val type: MarkType,
    /** Estado nuevo (ON/OFF, P/N/D/R) en las de estado; null en las de evento. */
    val value: String?,
    val note: String?,
    val source: MarkSource,
    /** Estado anterior, para deshacer. */
    val previous: String? = null,
) {
    val text: String get() = type.label + (value?.let { ": $it" } ?: "") + (note?.let { " ($it)" } ?: "")
}

data class RouteState(
    val ac: String? = null,
    val gear: String? = null,
    val lights: String? = null,
    val marks: List<Mark> = emptyList(),
) {
    fun current(t: MarkType): String? = when (t) {
        MarkType.AC -> ac
        MarkType.GEAR -> gear
        MarkType.LIGHTS -> lights
        else -> null
    }

    /** La marca mas reciente, si todavia se puede deshacer. */
    fun undoable(now: Long): Mark? = marks.lastOrNull()?.takeIf { now - it.at <= RouteMarks.UNDO_MS }

    internal fun withState(t: MarkType, v: String?) = when (t) {
        MarkType.AC -> copy(ac = v)
        MarkType.GEAR -> copy(gear = v)
        MarkType.LIGHTS -> copy(lights = v)
        else -> this
    }
}

object RouteMarks {
    const val UNDO_MS = 30_000L
    const val ON = "ON"
    const val OFF = "OFF"
    val GEARS = listOf("P", "N", "D", "R")
    /** El hub cicla solo las tres que se usan detenido o en ruta normal. */
    val HUB_GEAR_CYCLE = listOf("P", "D", "N")

    fun mark(s: RouteState, id: Long, at: Long, type: MarkType, value: String?, note: String?, source: MarkSource): Pair<RouteState, Mark> {
        if (type.isState) require(value != null) { "Una marca de estado necesita valor" }
        if (type == MarkType.GEAR) require(value in GEARS) { "Caja invalida: $value" }
        if (type == MarkType.AC || type == MarkType.LIGHTS) require(value == ON || value == OFF) { "Valor invalido: $value" }
        val m = Mark(id, at, type, value, note?.trim()?.takeIf { it.isNotEmpty() }, source, previous = s.current(type))
        return s.withState(type, value).copy(marks = s.marks + m) to m
    }

    /** Alterna una marca ON/OFF (A/C, luces). Sin estado previo, la primera pulsacion es ON. */
    fun toggled(s: RouteState, type: MarkType): String = if (s.current(type) == ON) OFF else ON

    /** Siguiente marcha del ciclo del hub (P, D, N). */
    fun nextHubGear(s: RouteState): String {
        val i = HUB_GEAR_CYCLE.indexOf(s.gear)
        return HUB_GEAR_CYCLE[(i + 1) % HUB_GEAR_CYCLE.size]
    }

    /** Deshace la mas reciente dentro de [UNDO_MS]; una de estado vuelve al valor anterior. */
    fun undo(s: RouteState, now: Long): Pair<RouteState, Mark?> {
        val m = s.undoable(now) ?: return s to null
        return s.withState(m.type, m.previous).copy(marks = s.marks.dropLast(1)) to m
    }
}
