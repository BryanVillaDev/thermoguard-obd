package com.thermoguard.obd.data.repository

import com.thermoguard.obd.core.alerts.AlertDecision
import com.thermoguard.obd.core.telemetry.TelemetrySnapshot
import com.thermoguard.obd.core.thermal.ThermalInsight
import com.thermoguard.obd.core.thermal.VehicleThermalProfile
import com.thermoguard.obd.core.thermal.ThermalStatus
import com.thermoguard.obd.simulation.SimScenario
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class ConnectionPhase(val label: String) {
    IDLE("Detenido"),
    CONNECTING("Conectando Bluetooth"),
    INITIALIZING("Inicializando ELM327"),
    ECU_ONLINE("ECU respondiendo"),
    ECU_NO_RESPONSE("Adaptador conectado, ECU sin respuesta"),
    RECONNECTING("Reconectando"),
    ERROR("Error"),
}

/** Punto de la grafica de 5 minutos. [rawC] es la lectura real; [smoothC] solo para el trazo. */
data class ChartPoint(
    val t: Long,
    val rawC: Double,
    val smoothC: Double,
    val speedKmh: Double?,
    val loadPct: Double? = null,
    val rpm: Double? = null,
    val idle: Boolean = false,
    val recovering: Boolean = false,
    /** Nivel de alerta >= advertencia en ese instante. */
    val alert: Boolean = false,
)

data class DtcReport(
    val readAt: Long,
    val stored: List<String>,
    val pending: List<String>,
    val error: String? = null,
)

data class MonitorState(
    val running: Boolean = false,
    val simulated: Boolean = false,
    val scenario: SimScenario? = null,
    val deviceName: String? = null,
    val deviceAddress: String? = null,
    val phase: ConnectionPhase = ConnectionPhase.IDLE,
    val phaseDetail: String = "",
    val reconnectAttempt: Int = 0,
    val nextRetryAt: Long? = null,
    /** null = aun no detectados. */
    val supportedPids: Set<Int>? = null,
    /** Cabecera del modulo que contesto el DID del ATF (7E1 TCM, 7E0 PCM); null = no disponible o sin sondear. */
    val atfHeader: String? = null,
    /** Km del viaje en curso (velocidad integrada, acotada por el contador 0131). */
    val tripKm: Double = 0.0,
    val telemetry: TelemetrySnapshot = TelemetrySnapshot(),
    val thermal: ThermalStatus = ThermalStatus(),
    val alert: AlertDecision = AlertDecision(),
    val chart: List<ChartPoint> = emptyList(),
    val sessionId: Long? = null,
    val sessionStartedAt: Long? = null,
    val overlayVisible: Boolean = false,
    /** El overlay se pidio pero falta el permiso (revocado o nunca concedido). */
    val overlayPermissionMissing: Boolean = false,
    val dtcInProgress: Boolean = false,
    /** La Activity esta al frente (el overlay se oculta para no tapar la app). */
    val appVisible: Boolean = false,
    val dtc: DtcReport? = null,
    val now: Long = 0,
    /** Contexto de conduccion, recuperaciones, ciclos probables del ventilador, ralenti y prediccion. */
    val insight: ThermalInsight = ThermalInsight(),
    /** Comportamiento termico aprendido de sesiones reales anteriores (persistente). */
    val profile: VehicleThermalProfile = VehicleThermalProfile(),
    /** Por que se detuvo solo el ultimo monitoreo (Bluetooth apagado, vehiculo apagado); null = lo detuvo el usuario. */
    val autoStopReason: String? = null,
    /** Voltaje por fuente, su discrepancia y el estado electrico combinado; null = sin lecturas aun. */
    val electrical: com.thermoguard.obd.core.electrical.ElectricalRow? = null,
    /** Alerta electrica vigente: el mismo evento inmutable que queda en el historial. */
    val electricalAlert: com.thermoguard.obd.core.electrical.ElectricalEvent? = null,
    /** Demanda de la PCM al electroventilador y compresor A/C (experimentales, sin validar; nunca deciden alertas). */
    val experimental: com.thermoguard.obd.core.fan.ExperimentalSnapshot = com.thermoguard.obd.core.fan.ExperimentalSnapshot(),
    /** Llegada detectada (velocidad 0 sostenida tras rodar): se ofrece seguir grabando. */
    val arrivalOffer: Boolean = false,
    /** El usuario pidio seguir grabando: con contacto puesto (la ECU contesta) la sesion no se cierra sola. */
    val extendedRecording: Boolean = false,
    /** Marcas de la prueba de ruta: viven en el servicio, el hub y la pantalla solo las muestran y las piden. */
    val route: com.thermoguard.obd.core.route.RouteState = com.thermoguard.obd.core.route.RouteState(),
    /** Rafaga por transicion del ventilador o cambio de A/C: la vigente o la ultima cerrada. */
    val burst: BurstInfo? = null,
    val guided: GuidedInfo = GuidedInfo(),
    val acoustic: AcousticInfo = AcousticInfo(),
    val sensors: PhoneSensorsInfo = PhoneSensorsInfo(),
) {
    val btConnected get() = phase == ConnectionPhase.INITIALIZING || phase == ConnectionPhase.ECU_ONLINE || phase == ConnectionPhase.ECU_NO_RESPONSE
    val ecuOnline get() = phase == ConnectionPhase.ECU_ONLINE
}

/** Fuente unica de verdad entre el servicio (escribe) y la UI y el overlay (leen). */
object MonitorRepository {
    private val _state = MutableStateFlow(MonitorState())
    val state: StateFlow<MonitorState> = _state.asStateFlow()

    fun update(transform: (MonitorState) -> MonitorState) = _state.update(transform)
}
