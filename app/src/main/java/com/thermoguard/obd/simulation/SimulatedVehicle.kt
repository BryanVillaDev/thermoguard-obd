package com.thermoguard.obd.simulation

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Vehiculo simulado. Vive toda la sesion para que la linea de tiempo del escenario siga
 * igual aunque el transporte se reconecte. El tiempo simulado es el real transcurrido por
 * [timeScale]; los eventos de enlace y de datos usan tiempo real para no parpadear al acelerar.
 */
class SimulatedVehicle(
    val scenario: SimScenario,
    val timeScale: Double,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val startedAt = clock()

    fun realElapsedMs(): Long = clock() - startedAt

    fun simMinutes(): Double = realElapsedMs() * timeScale / 60_000.0

    private val realSec get() = realElapsedMs() / 1000.0

    /** Vehiculo detenido al ralenti en este escenario. */
    private val stopped get() = scenario == SimScenario.TRAFFIC_JAM_115 ||
        scenario == SimScenario.FAN_CYCLING_OK || scenario == SimScenario.FAN_FAILURE

    /** Enlace Bluetooth caido: en BT_DISCONNECT cae a los 20 s reales, vuelve a los 8 s y se repite cada 60 s. */
    val isLinkDown: Boolean
        get() = scenario == SimScenario.BT_DISCONNECT && (realSec % 60.0).let { it >= 20 && it < 28 }

    /** La ECU contesta los modos 01/03/07 (el adaptador siempre contesta los AT). */
    val ecuResponds: Boolean get() = scenario != SimScenario.ECU_NO_RESPONSE

    /** En STALE_DATA el refrigerante deja de contestar entre los 25 y 45 s reales de cada ciclo de 70 s. */
    val coolantResponds: Boolean
        get() = scenario != SimScenario.STALE_DATA || (realSec % 70.0).let { it < 25 || it >= 45 }

    val supportedPids: Set<Int> =
        if (scenario == SimScenario.SECONDARY_UNSUPPORTED) setOf(0x04, 0x05, 0x0C, 0x0D, 0x20)
        else setOf(0x04, 0x05, 0x0C, 0x0D, 0x0F, 0x20, 0x31, 0x40, 0x42, 0x5C)

    /** Codigos almacenados (modo 03). */
    val storedDtcs: List<String> = if (scenario == SimScenario.TRAFFIC_JAM_115) listOf("P0217") else emptyList()

    /** Temperatura del modelo, sin considerar si el PID contesta. */
    private fun modelCoolant(): Double {
        val m = simMinutes()
        val base = when (scenario) {
            SimScenario.NORMAL_WARMUP ->
                if (m < 8) 25 + 67 * (m / 8) else 92 + 2 * sin(2 * PI * (m - 8) / 3)
            SimScenario.STABLE_94 -> 94 + 0.3 * sin(2 * PI * m / 2)
            SimScenario.TRAFFIC_JAM_115 -> minOf(92 + 2 * m, 115.0)
            SimScenario.RECOVERY -> 92 + 16 * exp(-m / 2.5)
            SimScenario.RAPID_RISE -> minOf(96 + 5 * m, 112.0)
            SimScenario.SUDDEN_CRITICAL -> if (realSec < 30) 94.0 else 112.0
            // Ciclos del electroventilador en tiempo real: el detector mide ventanas en segundos reales.
            SimScenario.FAN_CYCLING_OK -> fanSawtooth(realSec)
            SimScenario.FAN_FAILURE ->
                if (realSec < 3 * FAN_PERIOD_SEC) fanSawtooth(realSec)
                else minOf(95 + 2.5 * (realSec - 3 * FAN_PERIOD_SEC) / 60, 112.0)
            else -> 93 + 1.5 * sin(2 * PI * m / 3)
        }
        return base + noise(1, 0.3)
    }

    val coolantC: Double? get() = if (coolantResponds) modelCoolant() else null

    val speedKmh: Double?
        get() = if (stopped) 0.0
        else (45 + 30 * sin(2 * PI * simMinutes() / 2) + noise(2, 3.0)).coerceIn(0.0, 90.0)

    val rpm: Double?
        get() = if (stopped) 750 + noise(3, 20.0)
        else (800 + (speedKmh ?: 0.0) * 28 + noise(3, 60.0)).coerceIn(700.0, 3000.0)

    val engineLoadPct: Double?
        get() = if (stopped) 18 + noise(4, 2.0)
        else (20 + (speedKmh ?: 0.0) * 0.4 + noise(4, 4.0)).coerceIn(15.0, 60.0)

    val ecuVoltage: Double?
        get() = if (0x42 in supportedPids) (14.1 + noise(5, 0.15)).coerceIn(13.8, 14.4) else null

    val intakeC: Double?
        get() = if (0x0F in supportedPids) ((if (stopped) 42.0 else 34.0) + noise(6, 1.5)).coerceIn(30.0, 45.0) else null

    val oilC: Double?
        get() = if (0x5C in supportedPids) modelCoolant() + 5 else null

    private var odoKm = 48_210.0
    private var odoAtMs: Long? = null

    /** Contador 0131 (km desde el borrado de codigos): avanza con la velocidad simulada en tiempo real. */
    fun distanceSinceClearKm(): Double {
        val now = realElapsedMs()
        odoAtMs?.let { odoKm += (speedKmh ?: 0.0) * (now - it) / 3_600_000.0 }
        odoAtMs = now
        return odoKm
    }

    /** ATF por el DID 1E1C del TCM: sigue al refrigerante unos grados por debajo. Sin DID en SECONDARY_UNSUPPORTED. */
    val atfC: Double?
        get() = if (scenario != SimScenario.SECONDARY_UNSUPPORTED && coolantResponds) modelCoolant() - 8 + noise(8, 0.5) else null

    /**
     * Demanda del electroventilador (DID 03B9) y compresor del A/C (099B): solo en los escenarios del ventilador.
     * En el resto la PCM los rechaza (7F 22 31), como antes. Valores de demostracion, no de un Mazda real.
     */
    val fanDutyPct: Double?
        get() = when (scenario) {
            SimScenario.FAN_CYCLING_OK -> if (realSec % FAN_PERIOD_SEC >= FAN_RISE_SEC) 64.0 else 0.0
            SimScenario.FAN_FAILURE -> if (realSec < 3 * FAN_PERIOD_SEC && realSec % FAN_PERIOD_SEC >= FAN_RISE_SEC) 64.0 else 0.0
            else -> null
        }

    /** A/C: alterna cada 60 s reales en FAN_CYCLING_OK. */
    val acOn: Boolean? get() = if (scenario == SimScenario.FAN_CYCLING_OK) (realSec / 60).toInt() % 2 == 1 else null

    /** Voltaje en el pin 16 del adaptador (ATRV): con la ECU muda se simula contacto sin motor. */
    val adapterVoltage: Double get() = if (ecuResponds) (14.1 + noise(7, 0.1)) else 12.4

    /** Sube de 95 a 100 °C en 120 s (2,5 °C/min, sin disparar subida rapida) y baja a 95 en 30 s. */
    private fun fanSawtooth(sec: Double): Double {
        val p = sec % FAN_PERIOD_SEC
        return if (p < FAN_RISE_SEC) 95 + 5 * p / FAN_RISE_SEC else 100 - 5 * (p - FAN_RISE_SEC) / (FAN_PERIOD_SEC - FAN_RISE_SEC)
    }

    private companion object {
        const val FAN_RISE_SEC = 120.0
        const val FAN_PERIOD_SEC = 150.0
    }

    /** Ruido determinista: constante dentro de cada segundo real, distinto por canal y escenario. */
    private fun noise(channel: Int, amp: Double): Double =
        Random(scenario.ordinal * 7_919L + channel * 1_000_003L + realElapsedMs() / 1000).nextDouble(-amp, amp)
}
