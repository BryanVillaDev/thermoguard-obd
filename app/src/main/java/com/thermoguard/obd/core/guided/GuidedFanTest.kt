package com.thermoguard.obd.core.guided

/** Fases de la prueba del ventilador con A/C. El A/C lo maneja el usuario: la app solo lee. */
enum class FanTestPhase(val label: String, val durationMs: Long?) {
    IDLE("Sin iniciar", null),
    BASELINE_AC_OFF("Sin A/C", 60_000L),
    WAITING_AC_ON("Encienda el A/C y confirme", null),
    AC_ON("Con A/C", 90_000L),
    RECOVERY_AC_OFF("Apague el A/C: sin A/C", 60_000L),
    DONE("Terminada", null),
    ABORTED("Abortada", null),
    CANCELLED("Cancelada", null);

    /** Fases en las que se vigila la temperatura y la llegada de ECT. */
    val active: Boolean get() = this in ACTIVE

    companion object {
        private val ACTIVE = setOf(BASELINE_AC_OFF, WAITING_AC_ON, AC_ON, RECOVERY_AC_OFF)
    }
}

enum class Precondition(val label: String) {
    SPEED_NOT_ZERO("La velocidad debe ser 0 km/h"),
    ENGINE_NOT_RUNNING("El motor debe estar encendido (RPM mayor que 300)"),
    ECT_OUT_OF_RANGE("El refrigerante debe estar entre 85 y 92 °C"),
}

enum class AbortReason(val label: String) {
    ECT_TOO_HIGH("Refrigerante en el limite de la prueba"),
    ECT_LOST("Sin lectura del refrigerante por mas de 6 s"),
}

data class FanTestAbort(val reason: AbortReason, val atMs: Long, val ectC: Double?) {
    val instruction: String get() = GuidedFanTest.ABORT_INSTRUCTION
}

/**
 * Maquina de estados pura de la prueba: 60 s sin A/C, 90 s con A/C (desde que el usuario confirma que lo
 * encendio) y 60 s sin A/C. Aborta sola si ECT llega a [abortEctC] o si no llega ECT valida por mas de 6 s.
 *
 * [abortEctC] solo puede bajar: un valor mayor que 100 °C (o NaN) se recorta a 100.
 */
class GuidedFanTest(abortEctC: Double = MAX_ABORT_ECT_C) {
    val abortEctC: Double = if (abortEctC.isNaN()) MAX_ABORT_ECT_C else abortEctC.coerceAtMost(MAX_ABORT_ECT_C)

    var phase = FanTestPhase.IDLE
        private set
    var abort: FanTestAbort? = null
        private set
    private var phaseStartMs = 0L
    private var lastEctMs: Long? = null
    private var ectC: Double? = null
    private var speedKmh: Double? = null
    private var rpm: Double? = null

    /** Lo que falla con la ultima lectura de cada dato. Sin dato cuenta como falla. */
    fun preconditionFailures(): List<Precondition> = buildList {
        if (speedKmh != 0.0) add(Precondition.SPEED_NOT_ZERO)
        if ((rpm ?: 0.0) <= MIN_RPM) add(Precondition.ENGINE_NOT_RUNNING)
        if (ectC?.let { it in ECT_START_RANGE } != true) add(Precondition.ECT_OUT_OF_RANGE)
    }

    /** Empieza si se cumplen las precondiciones; si no, devuelve las que fallan y sigue en IDLE. */
    fun start(nowMs: Long): List<Precondition> {
        if (phase != FanTestPhase.IDLE) return emptyList()
        val failures = preconditionFailures()
        if (failures.isEmpty()) enter(FanTestPhase.BASELINE_AC_OFF, nowMs)
        return failures
    }

    /** Solo pruebas: entra a una fase activa sin precondiciones. La perdida de ECT se cuenta desde aqui. */
    internal fun forcePhase(p: FanTestPhase, nowMs: Long) {
        require(p.active)
        enter(p, nowMs)
    }

    fun onSample(nowMs: Long, ectC: Double?, speedKmh: Double?, rpm: Double?) {
        speedKmh?.let { this.speedKmh = it }
        rpm?.let { this.rpm = it }
        val validEct = ectC?.takeIf { it in ECT_PLAUSIBLE }
        if (validEct != null) {
            this.ectC = validEct
            lastEctMs = nowMs
            if (phase.active && validEct >= abortEctC) return doAbort(AbortReason.ECT_TOO_HIGH, nowMs)
        }
        tick(nowMs)
    }

    fun onUserConfirmedAcOn(nowMs: Long) {
        if (phase == FanTestPhase.WAITING_AC_ON) enter(FanTestPhase.AC_ON, nowMs)
    }

    fun tick(nowMs: Long) {
        if (!phase.active) return
        if (nowMs - (lastEctMs ?: phaseStartMs) > ECT_LOSS_MS) return doAbort(AbortReason.ECT_LOST, nowMs)
        if (remainingMs(nowMs) != 0L) return
        when (phase) {
            FanTestPhase.BASELINE_AC_OFF -> enter(FanTestPhase.WAITING_AC_ON, nowMs)
            FanTestPhase.AC_ON -> enter(FanTestPhase.RECOVERY_AC_OFF, nowMs)
            FanTestPhase.RECOVERY_AC_OFF -> phase = FanTestPhase.DONE
            else -> Unit
        }
    }

    fun cancel() {
        if (phase.active || phase == FanTestPhase.IDLE) phase = FanTestPhase.CANCELLED
    }

    /** Cuenta regresiva de la fase en curso; null si la fase no tiene duracion. */
    fun remainingMs(nowMs: Long): Long? = phase.durationMs?.let { (phaseStartMs + it - nowMs).coerceAtLeast(0) }

    private fun enter(p: FanTestPhase, nowMs: Long) {
        phase = p
        phaseStartMs = nowMs
        // Con ECT vieja no hay margen: la perdida se cuenta desde la ultima lectura o desde el inicio de la prueba.
        if (lastEctMs == null) lastEctMs = nowMs
    }

    private fun doAbort(reason: AbortReason, nowMs: Long) {
        phase = FanTestPhase.ABORTED
        abort = FanTestAbort(reason, nowMs, ectC)
    }

    companion object {
        const val MAX_ABORT_ECT_C = 100.0
        const val ECT_LOSS_MS = 6_000L
        const val MIN_RPM = 300.0
        val ECT_START_RANGE = 85.0..92.0
        /** Rango del PID 0105 (A - 40). */
        val ECT_PLAUSIBLE = -40.0..215.0
        const val ABORT_INSTRUCTION = "Apague el A/C y ponga el carro en marcha, o apague el motor en un sitio seguro."
    }
}
