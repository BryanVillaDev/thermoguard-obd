package com.thermoguard.obd.core.fan

import com.thermoguard.obd.core.obd.ExperimentalGate
import kotlin.math.max
import kotlin.math.min

/**
 * Lecturas experimentales del tablero (demanda de la PCM al electroventilador y compresor del A/C), con su
 * trama original. Nada de esto decide alertas ni el estado termico. Null = sin dato (nunca un 0 inventado).
 */
data class ExperimentalSnapshot(
    val fanStatus: ExperimentalGate.Status = ExperimentalGate.Status.NOT_PROBED,
    val acStatus: ExperimentalGate.Status = ExperimentalGate.Status.NOT_PROBED,
    /** Valor original de la PCM, sin tope (puede pasar de 100 %). */
    val fanPct: Double? = null,
    val fanAt: Long? = null,
    /** Respuesta original del adaptador a 2203B9, sin saltos de linea. */
    val fanRaw: String? = null,
    val fanActiveMs: Long = 0,
    val fanMaxPct: Double? = null,
    /** Byte A de 099B: 0 apagado, 1 encendido; otro valor se conserva pero no se interpreta. */
    val acValue: Double? = null,
    val acAt: Long? = null,
    val acRaw: String? = null,
    /** GEN_V (16E9) y GEN_FC (16E8): sondeo del tablero (o laboratorio), con su trama original. Experimentales. */
    val genV: Double? = null,
    val genVAt: Long? = null,
    val genVRaw: String? = null,
    val genFcPct: Double? = null,
    val genFcAt: Long? = null,
    val genFcRaw: String? = null,
    /** La CALID de la PCM leida al conectar (0904): clave de los DID recordados. */
    val calibration: String? = null,
)

/** Tiempo con demanda mayor que 0 y maximo de la sesion. */
class FanSession {
    var activeMs = 0L
        private set
    var maxPct: Double? = null
        private set
    private var last: Pair<Long, Double>? = null

    /** Cada lectura valida. El intervalo hasta la siguiente cuenta como activo si la anterior era mayor que 0. */
    fun onReading(at: Long, pct: Double) {
        last?.let { (t, v) -> if (v > 0 && at > t) activeMs += min(at - t, FanDemand.STALE_MS) }
        last = at to pct
        maxPct = max(maxPct ?: pct, pct)
    }

    /** Perdida de comunicacion: no se suma el hueco. */
    fun onGap() { last = null }
}

enum class FanLook(val label: String) {
    ACTIVE("Demanda activa"),
    IDLE("Sin demanda"),
    STALE("Dato desactualizado"),
    UNKNOWN("Desconocido"),
    NO_READING("Sin lectura de la PCM"),
}

enum class AcLook(val label: String) {
    ON("Compresor activo"),
    OFF("Compresor inactivo"),
    UNKNOWN("Sin lectura"),
}

/** Lo que dibujan la tarjeta y el flotante. [spin]: fraccion 0..1 de la velocidad maxima (limitada a 100 %). */
data class FanView(val look: FanLook, val pct: Double?, val spin: Float, val outOfRange: Boolean) {
    /** El numero nunca se limita: 123 % se muestra 123 %. */
    val valueText: String get() = when (look) {
        FanLook.UNKNOWN, FanLook.NO_READING -> "--"
        else -> pct?.let { "${Math.round(it)} %" } ?: "--"
    }
}

object FanDemand {
    /** Mas viejo que esto: amarillo, desactualizado. */
    const val STALE_MS = 10_000L
    /** Mas viejo que esto (o sin comunicacion): desconocido, nunca "apagado". */
    const val LOST_MS = 30_000L

    fun outOfRange(pct: Double) = pct > 100.0

    /** Solo la representacion grafica se limita a 100 %. */
    fun spinFraction(pct: Double?): Float = ((pct ?: 0.0) / 100.0).coerceIn(0.0, 1.0).toFloat()

    fun view(s: ExperimentalSnapshot, now: Long, ecuOnline: Boolean): FanView {
        val pct = s.fanPct
        val age = s.fanAt?.let { now - it }
        val look = when {
            s.fanStatus == ExperimentalGate.Status.NO_READING -> FanLook.NO_READING
            !ecuOnline || pct == null || age == null || age > LOST_MS -> FanLook.UNKNOWN
            age > STALE_MS -> FanLook.STALE
            pct > 0.0 -> FanLook.ACTIVE
            else -> FanLook.IDLE
        }
        // Solo gira con demanda y dato fresco: con 0, desactualizado o desconocido las aspas quedan quietas.
        val spin = if (look == FanLook.ACTIVE) spinFraction(pct) else 0f
        return FanView(look, pct.takeIf { look != FanLook.UNKNOWN && look != FanLook.NO_READING }, spin, pct != null && outOfRange(pct))
    }

    fun ac(s: ExperimentalSnapshot, now: Long, ecuOnline: Boolean): AcLook {
        val fresh = ecuOnline && s.acStatus == ExperimentalGate.Status.ACTIVE && s.acAt?.let { now - it <= STALE_MS } == true
        return when {
            !fresh -> AcLook.UNKNOWN
            s.acValue == 1.0 -> AcLook.ON
            s.acValue == 0.0 -> AcLook.OFF
            else -> AcLook.UNKNOWN
        }
    }
}
