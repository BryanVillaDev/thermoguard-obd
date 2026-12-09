package com.thermoguard.obd.service

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.thermoguard.obd.alerts.AlertNotifier
import com.thermoguard.obd.alerts.Notifications
import com.thermoguard.obd.core.alerts.AlertLevel
import com.thermoguard.obd.core.alerts.AlertMessages
import com.thermoguard.obd.core.alerts.AlertPolicy
import com.thermoguard.obd.core.alerts.AlertReason
import com.thermoguard.obd.core.bluetooth.BluetoothObdTransport
import com.thermoguard.obd.core.electrical.ElectricalMonitoringEngine
import com.thermoguard.obd.core.electrical.ElectricalSeverity
import com.thermoguard.obd.core.electrical.VehicleSnapshot
import com.thermoguard.obd.core.electrical.VoltageSource
import com.thermoguard.obd.core.bluetooth.BluetoothOffException
import com.thermoguard.obd.core.obd.DtcDecoder
import com.thermoguard.obd.core.obd.Elm327Client
import com.thermoguard.obd.core.obd.Elm327Parser
import com.thermoguard.obd.core.obd.ElmError
import com.thermoguard.obd.core.obd.ElmResponse
import com.thermoguard.obd.core.obd.Metric
import com.thermoguard.obd.core.obd.ObdTransport
import com.thermoguard.obd.core.obd.PidDecoder
import com.thermoguard.obd.core.obd.RawExchange
import com.thermoguard.obd.core.obd.ReconnectBackoff
import com.thermoguard.obd.core.correlation.CorrelationDetector
import com.thermoguard.obd.core.correlation.CorrelationGroup
import com.thermoguard.obd.core.fan.FanSession
import com.thermoguard.obd.core.obd.ExperimentalDid
import com.thermoguard.obd.core.obd.ExperimentalGate
import com.thermoguard.obd.core.obd.ExperimentalMemory
import com.thermoguard.obd.core.obd.lab.IdContext
import com.thermoguard.obd.core.obd.lab.IdDecoder
import com.thermoguard.obd.core.obd.lab.LabEcu
import com.thermoguard.obd.core.obd.lab.LabSafety
import com.thermoguard.obd.core.obd.lab.LabTask
import com.thermoguard.obd.core.obd.lab.MazdaLabCatalog
import com.thermoguard.obd.core.obd.lab.queryWithRetry
import com.thermoguard.obd.core.telemetry.Availability
import com.thermoguard.obd.core.telemetry.DataQuality
import com.thermoguard.obd.core.telemetry.PollingScheduler
import com.thermoguard.obd.core.telemetry.TripDistance
import com.thermoguard.obd.core.telemetry.VehicleOffDetector
import com.thermoguard.obd.core.telemetry.ArrivalDetector
import com.thermoguard.obd.core.route.Mark
import com.thermoguard.obd.core.route.MarkSource
import com.thermoguard.obd.core.route.MarkType
import com.thermoguard.obd.core.route.RouteMarks
import com.thermoguard.obd.core.burst.BurstCsv
import com.thermoguard.obd.core.burst.BurstPlan
import com.thermoguard.obd.core.burst.BurstRateMeter
import com.thermoguard.obd.core.burst.BurstSample
import com.thermoguard.obd.core.burst.BurstStatsCalc
import com.thermoguard.obd.core.burst.TransitionDetector
import com.thermoguard.obd.core.burst.TransitionEvent
import com.thermoguard.obd.core.guided.FanTestPhase
import com.thermoguard.obd.core.guided.GuidedFanTest
import com.thermoguard.obd.core.acoustic.AcousticSpectrum
import com.thermoguard.obd.core.acoustic.FanAcoustics
import com.thermoguard.obd.core.thermal.FanTestInput
import com.thermoguard.obd.core.thermal.FanVerdictEngine
import com.thermoguard.obd.core.thermal.StationarySample
import com.thermoguard.obd.core.thermal.StationarySlope
import com.thermoguard.obd.core.obd.DtcReader
import com.thermoguard.obd.core.obd.FreezeFrame
import com.thermoguard.obd.core.obd.MilStatus
import com.thermoguard.obd.data.repository.AcousticInfo
import com.thermoguard.obd.data.repository.BurstInfo
import com.thermoguard.obd.data.repository.GuidedInfo
import com.thermoguard.obd.data.repository.withSensors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import com.thermoguard.obd.core.telemetry.Sample
import com.thermoguard.obd.core.telemetry.TelemetrySnapshot
import com.thermoguard.obd.core.thermal.DrivingContext
import com.thermoguard.obd.core.thermal.ProfileBlockCollector
import com.thermoguard.obd.core.thermal.RecoveryEvent
import com.thermoguard.obd.core.thermal.RecoveryType
import com.thermoguard.obd.core.thermal.ThermalIntelConfig
import com.thermoguard.obd.core.thermal.ThermalIntelligence
import com.thermoguard.obd.core.thermal.ThermalObservation
import com.thermoguard.obd.core.thermal.VehicleInput
import com.thermoguard.obd.core.thermal.VehicleThermalProfile
import com.thermoguard.obd.data.database.ThermalEventEntity
import com.thermoguard.obd.data.database.ThermalObservationEntity
import com.thermoguard.obd.core.thermal.ThermalAnalysisEngine
import com.thermoguard.obd.data.database.SampleEntity
import com.thermoguard.obd.data.database.ThermoGuardDatabase
import com.thermoguard.obd.data.preferences.AppPreferences
import com.thermoguard.obd.data.preferences.AppSettings
import com.thermoguard.obd.data.repository.ChartPoint
import com.thermoguard.obd.data.repository.ConnectionPhase
import com.thermoguard.obd.data.repository.MazdaLabRepository
import com.thermoguard.obd.data.repository.DtcReport
import com.thermoguard.obd.data.repository.MonitorRepository
import com.thermoguard.obd.data.repository.MonitorState
import com.thermoguard.obd.data.repository.SessionRecorder
import com.thermoguard.obd.data.repository.toEntity
import com.thermoguard.obd.data.repository.withElectrical
import com.thermoguard.obd.data.repository.withExperimental
import com.thermoguard.obd.data.repository.withRoute
import com.thermoguard.obd.overlay.FloatingTemperatureOverlay
import com.thermoguard.obd.simulation.MockObdTransport
import com.thermoguard.obd.simulation.SimScenario
import com.thermoguard.obd.simulation.SimulatedVehicle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt

/**
 * Dueno de la conexion, el sondeo, el motor termico, las alertas, el registro y el overlay.
 * La UI solo observa [MonitorRepository] y le manda intents.
 */
class MonitoringService : Service() {

    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))

    private lateinit var prefs: AppPreferences
    private lateinit var notifier: AlertNotifier
    private lateinit var overlay: FloatingTemperatureOverlay
    private lateinit var voice: VoiceNote
    private var settings = AppSettings()

    private val engine = ThermalAnalysisEngine()
    private val policy = AlertPolicy()
    private var intel = ThermalIntelligence()
    /** Solo sesiones reales aprenden: el simulador no contamina el perfil del vehiculo. */
    private var collector: ProfileBlockCollector? = null
    private val observations = mutableListOf<ThermalObservation>()
    private var anomalyStartedAt: Long? = null
    private var anomalyPeakC: Double? = null
    private var lastContext = DrivingContext.UNKNOWN
    private var trip = TripDistance()
    /** Solo en sesiones reales: el simulador no se apaga solo. */
    private var offDetector: VehicleOffDetector? = null
    private var arrival = ArrivalDetector()
    /** 0142 y ATRV por separado, su comparacion y los eventos electricos de la sesion. */
    private var electrical = ElectricalMonitoringEngine()
    private var recorder: SessionRecorder? = null
    /** DIDs experimentales del tablero: entran tras una respuesta positiva y salen con 3 fallos seguidos (por conexion). */
    private var gate = ExperimentalGate()
    /** Claves del perfil de la PCM conectada (CALID y "CVN:..."): con ellas se recuerdan los DID experimentales. */
    private var profileKeys: List<String> = emptyList()
    /** Tiempo con demanda y maximo de la sesion. */
    private var fanSession = FanSession()
    /** Coincidencias en el tiempo (sin causalidad) de la sesion; los grupos cerrados van a Room una vez. */
    private var correlation = CorrelationDetector()
    private val persistedCorrelations = mutableSetOf<Long>()
    /** El de la conexion actual: el laboratorio y el reintento agregan o quitan metricas experimentales. */
    private var scheduler: PollingScheduler? = null
    private var experimentalRetryRequested = false
    private var monitorJob: Job? = null
    private var tickerJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var client: Elm327Client? = null
    private var dtcRequested = false
    private var lastAlertLevel = AlertLevel.NONE
    private var lastReason = AlertReason.NONE
    private var lastNotificationKey = ""
    private var lastSampleAt = 0L
    private var nextMarkId = 1L
    /** Cambio de A/C marcado: el sondeo lee ya el 22099B completo y entonces graba la fila de la marca. */
    private var acMarkPending: Mark? = null

    // --- Rafaga (punto 3) ---
    private var transitions = TransitionDetector()
    private class ActiveBurst(val event: TransitionEvent, val plan: BurstPlan, val samples: MutableList<BurstSample>, val meter: BurstRateMeter, val atat: String?)
    private var activeBurst: ActiveBurst? = null
    private var burstRequested: TransitionEvent? = null
    /** Ultimos 10 s de lecturas de los comandos de la rafaga en el sondeo normal: dan los 5 s previos al evento. */
    private val burstHistory = ArrayDeque<BurstSample>()
    private var lastEctOkAt: Long? = null

    // --- Prueba guiada (punto 4) y acustica (punto 5) ---
    private var guided: GuidedFanTest? = null
    private var guidedRec = GuidedRecord()
    private var acousticBaseline: AcousticSpectrum? = null
    private var acousticJob: Job? = null
    private var alarmTone: android.media.ToneGenerator? = null

    // --- Sensores del telefono (punto 7) y fotos de DTC al inicio y al final (punto 6) ---
    private var sensors: PhoneSensors? = null
    private val diagQueue = ArrayDeque<String>()
    private val diagResults = mutableListOf<Pair<String, ElmResponse>>()
    private var diagLabel = ""
    private var diagDone: CompletableDeferred<Unit>? = null
    private var startSnapshotTaken = false
    private var fileSeq = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = AppPreferences(this)
        Notifications.createChannels(this)
        notifier = AlertNotifier(this)
        overlay = FloatingTemperatureOverlay(this, prefs, scope) { a -> onHubAction(a) }
        voice = VoiceNote(this)
        prefs.settings.onEach { s ->
            settings = s
            engine.config = s.thermal
            policy.config = s.thermal
            policy.cooldownMs = s.warningCooldownSec * 1000L
            if (MonitorRepository.state.value.running) syncOverlay()
        }.launchIn(scope)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Primero a primer plano: Android exige startForeground poco despues de startForegroundService.
        goForeground()
        when (intent?.action) {
            ACTION_START_REAL -> {
                val address = intent.getStringExtra(EXTRA_ADDRESS) ?: return START_NOT_STICKY
                startMonitoring(Source.Real(address, intent.getStringExtra(EXTRA_NAME)))
            }
            ACTION_START_SIM -> {
                val scenario = SimScenario.valueOf(intent.getStringExtra(EXTRA_SCENARIO) ?: SimScenario.NORMAL_WARMUP.name)
                startMonitoring(Source.Sim(scenario))
            }
            ACTION_STOP -> scope.launch { stopMonitoring() }
            ACTION_ACK -> scope.launch {
                policy.acknowledge(System.currentTimeMillis())
                notifier.handle(policy.current, MonitorRepository.state.value.simulated, settings)
                MonitorRepository.update { it.copy(alert = policy.current) }
            }
            ACTION_READ_DTC -> scope.launch {
                if (client != null && MonitorRepository.state.value.ecuOnline) {
                    dtcRequested = true
                    MonitorRepository.update { it.copy(dtcInProgress = true) }
                } else {
                    MonitorRepository.update {
                        it.copy(dtc = DtcReport(System.currentTimeMillis(), emptyList(), emptyList(), "Sin comunicacion con la ECU"))
                    }
                }
            }
            ACTION_SYNC_OVERLAY -> scope.launch { syncOverlay() }
            ACTION_RETRY_EXPERIMENTAL -> scope.launch { experimentalRetryRequested = true }
            ACTION_KEEP_RECORDING -> scope.launch {
                if (!MonitorRepository.state.value.extendedRecording) event("KEEP_RECORDING", "El usuario pidió seguir grabando tras la llegada")
                // Cuenta desde ahora: al menos 5 min aunque el motor ya este apagado.
                offDetector?.onEngineData(System.currentTimeMillis())
                MonitorRepository.update { it.copy(arrivalOffer = false, extendedRecording = true) }
            }
            ACTION_DISMISS_ARRIVAL -> scope.launch { MonitorRepository.update { it.copy(arrivalOffer = false) } }
            ACTION_MARK -> {
                val type = intent.getStringExtra(EXTRA_MARK_TYPE)?.let { t -> MarkType.entries.find { it.csv == t } }
                if (type != null) mark(type, intent.getStringExtra(EXTRA_MARK_VALUE), intent.getStringExtra(EXTRA_MARK_NOTE), MarkSource.SCREEN)
            }
            ACTION_UNDO_MARK -> undoMark()
            ACTION_GUIDED_START -> scope.launch { startGuided() }
            ACTION_GUIDED_AC_ON -> scope.launch {
                val g = guided ?: return@launch
                if (g.phase != FanTestPhase.WAITING_AC_ON) return@launch
                g.onUserConfirmedAcOn(System.currentTimeMillis())
                guidedRec = guidedRec.copy(acOnAt = System.currentTimeMillis(), ectStartC = engine.status.currentC.takeIf { !engine.status.isStale })
                // El cambio de A/C es una marca mas: guarda el 22099B completo y dispara la rafaga.
                mark(MarkType.AC, RouteMarks.ON, "prueba guiada", MarkSource.SCREEN)
                publishGuided()
            }
            ACTION_GUIDED_CANCEL -> scope.launch { guided?.cancel(); stopAlarm(); publishGuided(); event("GUIDED_TEST", "Prueba guiada cancelada por el usuario") }
            ACTION_ACOUSTIC_CAPTURE -> scope.launch { captureAcoustic(manual = true) }
            ACTION_CALIBRATE_PITCH -> scope.launch {
                val ok = sensors?.calibrateLevel() == true
                event("PITCH_CALIBRATION", if (ok) "Inclinación calibrada a cero (carro en plano)" else "Sin lectura del acelerómetro para calibrar")
            }
            else -> if (!MonitorRepository.state.value.running) { stopSelf(); return START_NOT_STICKY }
        }
        return START_NOT_STICKY
    }

    /**
     * Unica entrada de las marcas (hub y pantalla). Corre en el scope del servicio: el estado vive aqui, no en la
     * pantalla. Una marca de A/C pide leer ya el 22099B completo; su fila se graba con esa trama.
     */
    fun mark(type: MarkType, value: String?, note: String?, source: MarkSource) {
        scope.launch {
            if (!MonitorRepository.state.value.running) return@launch
            val now = System.currentTimeMillis()
            val (route, m) = runCatching { RouteMarks.mark(MonitorRepository.state.value.route, nextMarkId++, now, type, value, note, source) }
                .getOrElse { return@launch }
            MonitorRepository.update { it.copy(route = route) }
            event("MARK", "${source.name}: ${m.text}")
            if (type == MarkType.AC && client != null) acMarkPending = m else recordSample(now, m)
        }
    }

    /** Pagina 2 del hub: vibracion corta y aviso de 1 s con lo que se marco. Sin dialogos ni teclado. */
    private fun onHubAction(a: com.thermoguard.obd.overlay.HubAction) {
        val route = MonitorRepository.state.value.route
        if (!MonitorRepository.state.value.running) { overlay.flash("Sin monitoreo"); return }
        buzz()
        when (a) {
            com.thermoguard.obd.overlay.HubAction.AC -> RouteMarks.toggled(route, MarkType.AC).let { mark(MarkType.AC, it, null, MarkSource.HUB); overlay.flash("A/C $it") }
            com.thermoguard.obd.overlay.HubAction.GEAR -> RouteMarks.nextHubGear(route).let { mark(MarkType.GEAR, it, null, MarkSource.HUB); overlay.flash("Caja $it") }
            com.thermoguard.obd.overlay.HubAction.FAN_SPINNING -> { mark(MarkType.FAN_SPINNING, null, null, MarkSource.HUB); overlay.flash("Ventilador gira") }
            com.thermoguard.obd.overlay.HubAction.FAN_STILL -> { mark(MarkType.FAN_STILL, null, null, MarkSource.HUB); overlay.flash("Ventilador quieto") }
            com.thermoguard.obd.overlay.HubAction.TEMP_LIGHT -> { mark(MarkType.TEMP_LIGHT, null, null, MarkSource.HUB); overlay.flash("Testigo") }
            com.thermoguard.obd.overlay.HubAction.VOICE_NOTE -> {
                overlay.flash("Escuchando…")
                voice.listen { text ->
                    mark(MarkType.NOTE, null, text ?: "(dictado sin texto: sin permiso de micrófono o no se entendió)", MarkSource.HUB)
                    overlay.flash(if (text != null) "Nota guardada" else "Nota sin texto")
                }
            }
        }
    }

    private fun buzz() {
        runCatching {
            val v = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) getSystemService(android.os.VibratorManager::class.java).defaultVibrator
            else @Suppress("DEPRECATION") getSystemService(android.os.Vibrator::class.java)
            v.vibrate(android.os.VibrationEffect.createOneShot(40, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    private fun undoMark() {
        scope.launch {
            val s = MonitorRepository.state.value
            val (route, m) = RouteMarks.undo(s.route, System.currentTimeMillis())
            if (m == null) return@launch
            MonitorRepository.update { it.copy(route = route) }
            if (acMarkPending?.id == m.id) acMarkPending = null
            s.sessionId?.let { recorder?.undoMark(it, m.at, m.type.csv) }
            event("MARK_UNDO", "Deshecha: ${m.text}")
        }
    }

    private fun goForeground() {
        val n = Notifications.ongoing(this, MonitorRepository.state.value)
        val base = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        // Ubicacion y microfono solo se pueden pedir con la app al frente (Android 14): se suman al volver a ella
        // (syncOverlay) y se conservan despues. Si el sistema los rechaza, sigue con el tipo base.
        var type = base
        if (MonitorRepository.state.value.appVisible && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED)
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            if (AcousticCapture.granted(this)) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        runCatching { ServiceCompat.startForeground(this, Notifications.ONGOING_ID, n, type) }
            .onFailure { ServiceCompat.startForeground(this, Notifications.ONGOING_ID, n, base) }
    }

    private sealed interface Source {
        data class Real(val address: String, val name: String?) : Source
        data class Sim(val scenario: SimScenario) : Source
    }

    private fun startMonitoring(source: Source) {
        scope.launch {
            stopMonitoring(stopService = false)
            settings = prefs.current()
            engine.config = settings.thermal
            engine.reset()
            trip = TripDistance()
            arrival = ArrivalDetector()
            acMarkPending = null
            nextMarkId = 1
            transitions = TransitionDetector()
            activeBurst = null
            burstRequested = null
            burstHistory.clear()
            lastEctOkAt = null
            guided = null
            guidedRec = GuidedRecord()
            acousticBaseline = null
            diagQueue.clear()
            startSnapshotTaken = false
            fileSeq = 0
            sensors?.stop()
            sensors = PhoneSensors(this@MonitoringService) { cal -> scope.launch { prefs.setPitchCalibration(cal) } }
                .also { s -> prefs.pitchCalibration().let(s::start) }
            electrical = ElectricalMonitoringEngine()
            fanSession = FanSession()
            correlation = CorrelationDetector()
            persistedCorrelations.clear()
            MazdaLabRepository.update { it.copy(correlations = emptyList()) }
            policy.reset()
            intel = ThermalIntelligence(ThermalIntelConfig(idleAnomalyFromC = settings.thermal.idleAnomalyTempC), settings.thermal)
            anomalyStartedAt = null
            lastContext = DrivingContext.UNKNOWN
            lastAlertLevel = AlertLevel.NONE
            lastReason = AlertReason.NONE
            acquireWakeLock()

            val now = System.currentTimeMillis()
            val simulated = source is Source.Sim
            offDetector = if (simulated) null else VehicleOffDetector(now)
            val rec = SessionRecorder(ThermoGuardDatabase.get(this@MonitoringService).sessions(), CoroutineScope(SupervisorJob() + Dispatchers.IO))
            recorder = rec
            val sessionId = rec.start(
                startedAt = now,
                simulated = simulated,
                scenario = (source as? Source.Sim)?.scenario?.name,
                deviceName = (source as? Source.Real)?.name,
            )
            // Perfil aprendido de sesiones reales anteriores (el simulador lo muestra pero no lo alimenta).
            observations.clear()
            observations += withContext(Dispatchers.IO) {
                ThermoGuardDatabase.get(this@MonitoringService).sessions().observations()
                    .map { ThermalObservation(it.sessionId, it.at, it.kind, it.context, it.value) }
            }
            collector = if (simulated) null else ProfileBlockCollector(sessionId, settings.thermal.warningFromC)
            val profile = VehicleThermalProfile.build(observations)
            applyProfile(profile)
            MonitorRepository.update {
                MonitorState(
                    appVisible = it.appVisible,
                    running = true,
                    simulated = simulated,
                    scenario = (source as? Source.Sim)?.scenario,
                    deviceName = (source as? Source.Real)?.name ?: (source as? Source.Sim)?.let { "Simulador" },
                    deviceAddress = (source as? Source.Real)?.address,
                    phase = ConnectionPhase.CONNECTING,
                    sessionId = sessionId,
                    sessionStartedAt = now,
                    now = now,
                    profile = profile,
                )
            }
            syncOverlay()

            val vehicle = (source as? Source.Sim)?.let { SimulatedVehicle(it.scenario, settings.simTimeScale.toDouble()) }
            val factory: () -> ObdTransport = when (source) {
                is Source.Real -> { { BluetoothObdTransport(this@MonitoringService, source.address) } }
                is Source.Sim -> { { MockObdTransport(vehicle!!) } }
            }
            tickerJob = scope.launch { tickerLoop() }
            monitorJob = scope.launch { connectionLoop(factory) }
        }
    }

    /** Conecta, inicializa, sondea; si algo cae, reintenta con backoff exponencial (1 s a 30 s). */
    private suspend fun connectionLoop(factory: () -> ObdTransport) {
        var attempt = 0
        var everConnected = false
        while (coroutineContext.isActive) {
            val transport = factory()
            var opened = false
            var failure: String? = null
            try {
                setPhase(ConnectionPhase.CONNECTING, if (attempt > 0) "Intento ${attempt + 1}" else "")
                transport.open()
                opened = true
                if (everConnected) event("RECONNECT", "Enlace restablecido")
                everConnected = true
                attempt = 0
                engine.onConnectionChanged(true, System.currentTimeMillis())
                setPhase(ConnectionPhase.INITIALIZING, "")
                val c = Elm327Client(transport)
                client = c
                gate = ExperimentalGate()
                var init = c.initialize()
                while (!init.ecuResponded) {
                    setPhase(ConnectionPhase.ECU_NO_RESPONSE, describe(init.error))
                    delay(3000)
                    val r = c.command("0100", 8000)
                    // Mismo criterio que initialize(): solo cuenta una respuesta 41 00 valida.
                    init = if (r is ElmResponse.Ok && Elm327Parser.payload(r.lines, 1, 0) != null) init.copy(ecuResponded = true, firstBitmap = r)
                    else init.copy(error = (r as? ElmResponse.Error)?.error)
                }
                val supported = c.detectSupportedPids(init.firstBitmap)
                val atfHeader = c.probeAtf()
                MonitorRepository.update { it.copy(supportedPids = supported, atfHeader = atfHeader) }
                probeExperimental(c)
                if (!startSnapshotTaken) {
                    startSnapshotTaken = true
                    event("SUPPORTED_PIDS", "Bitmaps 0100/0120/0140/0160: " + supported.sorted().joinToString(" ") { "%02X".format(it) })
                    queueDiag("INICIO")
                }
                setPhase(ConnectionPhase.ECU_ONLINE, "")
                pollLoop(c, supported, atfHeader)
            } catch (e: BluetoothOffException) {
                // Con el Bluetooth del telefono apagado no hay nada que reintentar: se cierra el viaje.
                scope.launch { stopMonitoring(reason = "Bluetooth del teléfono apagado") }
                return
            } catch (e: IOException) {
                // Desconexion fisica o fallo de socket: se reintenta, mostrando el motivo real.
                failure = e.message
            } catch (e: SecurityException) {
                // Se reintenta igual: el permiso puede concederse sin reiniciar el monitoreo.
                failure = "Permiso de Bluetooth denegado (${e.message})"
            } finally {
                client = null
                scheduler = null
                fanSession.onGap()
                MazdaLabRepository.update { it.suspend("pérdida de comunicación con el adaptador") }
                transport.close()
            }
            if (!coroutineContext.isActive) break
            val now = System.currentTimeMillis()
            engine.onConnectionChanged(false, now)
            intel.onInterruption()?.let(::onRecoveryClosed)
            // Perdida inesperada: el motor seguia encendido (distinto de apagar el carro o estacionar).
            if (opened && lastContext != DrivingContext.ENGINE_OFF && lastContext != DrivingContext.UNKNOWN) {
                event("COMM_LOST", "Pérdida inesperada de comunicación con el motor encendido")
            }
            // Solo cuenta la caida de un enlace que llego a abrirse, no cada reintento fallido.
            if (opened) event("DISCONNECT", "Conexion con el adaptador perdida")
            attempt++
            val wait = ReconnectBackoff.delayFor(attempt)
            MonitorRepository.update {
                it.copy(phase = ConnectionPhase.RECONNECTING, reconnectAttempt = attempt, nextRetryAt = now + wait,
                    phaseDetail = "Reintento en ${wait / 1000} s" + (failure?.let { " · $it" } ?: ""))
            }
            delay(wait)
        }
    }

    private suspend fun pollLoop(c: Elm327Client, supported: Set<Int>, initialAtfHeader: String?) {
        var atfHeader = initialAtfHeader
        val metrics = Metric.entries.filter {
            when (it) {
                Metric.COOLANT -> true // siempre se intenta: si no responde, queda sin dato (nunca 0).
                Metric.ADAPTER_VOLTAGE -> true
                Metric.ATF_TEMP -> atfHeader != null
                // Experimentales: solo si respondieron positivo en esta conexion (sondeo al conectar o laboratorio).
                in ExperimentalGate.POLLED -> gate.active(it)
                else -> it.pid in supported
            }
        }
        val scheduler = PollingScheduler(metrics).also { this.scheduler = it }
        var busErrors = 0
        var timeouts = 0
        // Silencio general de la ECU (ACC, arranque, enlace caido sin desconectar): el refrigerante deja de contestar.
        var lastCoolantOk = System.currentTimeMillis()
        var ecuSilent = false
        var snapshot = TelemetrySnapshot(
            Metric.entries.filter { it !in metrics && it.experimentalDid == null }.associateWith {
                Sample(it, null, System.currentTimeMillis(), DataQuality.NO_DATA, Availability.UNSUPPORTED)
            }
        )
        while (coroutineContext.isActive) {
            if (dtcRequested) { dtcRequested = false; readDtc(c) }
            if (experimentalRetryRequested) { experimentalRetryRequested = false; probeExperimental(c, retry = true) }
            acMarkPending?.let { mk ->
                acMarkPending = null
                // Payload completo de 22099B en el momento del cambio, para decodificar el estado del A/C con las marcas.
                if (c.is11BitCan) onExperimental(Metric.AC_STATE, c.readDid(LabEcu.PCM.requestHeader, Metric.AC_STATE.command, 1500),
                    System.currentTimeMillis(), polled = false)
                recordSample(mk.at, mk)
                onAcMarked(mk)
            }
            burstRequested?.let { ev -> burstRequested = null; startBurst(c, ev) }
            if (endOrStartDiagPending()) diagStep(c)
            val now = System.currentTimeMillis()
            val burst = activeBurst
            val m = if (burst != null) {
                // Durante la rafaga manda el plan (solo sus comandos y ECT cada <= 2 s); el planificador se pausa.
                val cmd = burst.plan.next(now, lastEctOkAt)
                if (cmd == null) { finishBurst(c, burst); continue }
                BURST_METRICS.getValue(cmd)
            } else scheduler.next(now, c.avgLatencyMs)
            if (m == null) { delay(scheduler.msUntilNext(now, c.avgLatencyMs).coerceAtLeast(20)); continue }
            scheduler.markPolled(m, now)
            val r = when {
                m == Metric.ATF_TEMP && atfHeader != null -> c.readDid(atfHeader!!, m.command)
                // Misma cola serializada: readDid pone 7E0, consulta y restaura 7DF bajo el mutex del cliente.
                m.experimentalDid != null -> c.readDid(LabEcu.PCM.requestHeader, m.command)
                else -> c.command(m.command, if (m == Metric.COOLANT) 1500 else 2000)
            }
            // Respuesta original de este comando (el sondeo es el unico que usa el cliente y va en serie).
            val raw = c.lastRaw
            val ts = System.currentTimeMillis()
            val v = PidDecoder.decodeResponse(m, r)
            val quality = when {
                v != null -> DataQuality.GOOD
                r is ElmResponse.Error && r.error == ElmError.NO_DATA -> DataQuality.NO_DATA
                else -> DataQuality.ERROR
            }
            val availability = when {
                m == Metric.ADAPTER_VOLTAGE -> if (v != null) Availability.SUPPORTED else Availability.UNKNOWN
                m == Metric.ATF_TEMP || m.experimentalDid != null || m.pid in supported -> Availability.SUPPORTED
                else -> Availability.UNSUPPORTED
            }
            // Ningun voltaje se descarta: el valor alto queda en el panel, el CSV y el evento, con su fuente.
            if (m in VOLTAGE_METRICS) onVoltage(m, r, raw, v, ts, snapshot)
            if (m.experimentalDid != null) onExperimental(m, r, ts, polled = true, ecuAlive = snapshot.fresh(Metric.COOLANT, ts, ECU_SILENT_MS) != null)
            snapshot = snapshot.with(Sample(m, v, ts, quality, availability))
            if (m in BURST_COMMANDS) {
                val hex = ((r as? ElmResponse.Ok)?.lines?.joinToString(" ") ?: (r as ElmResponse.Error).error.name)
                val bs = BurstSample(ts, BURST_COMMANDS.getValue(m), v, hex, 0)
                burstHistory.addLast(bs)
                while (burstHistory.isNotEmpty() && ts - burstHistory.first().atMs > 10_000) burstHistory.removeFirst()
                activeBurst?.let { b -> b.samples += bs; b.meter.onResponse(bs.command, ts); publishBurst(b, active = true) }
            }
            when (m) {
                Metric.COOLANT -> {
                    if (v != null) lastEctOkAt = ts
                    guided?.let { g ->
                        g.onSample(ts, v, snapshot.fresh(Metric.SPEED, ts), snapshot.fresh(Metric.RPM, ts))
                        if (g.phase.active) guidedRec.samples += StationarySample(ts, v, snapshot.fresh(Metric.SPEED, ts),
                            snapshot.fresh(Metric.INTAKE_TEMP, ts, SLOW_PID_MAX_AGE_MS), MonitorRepository.state.value.experimental.fanPct)
                        checkGuided()
                    }
                    engine.onCoolant(v, ts)
                    onThermalSample(VehicleInput(ts, v, snapshot.fresh(Metric.SPEED, ts), snapshot.fresh(Metric.RPM, ts), snapshot.fresh(Metric.ENGINE_LOAD, ts)))
                    if (v != null && Metric.RPM.pid !in supported) offDetector?.onEngineData(ts)
                    if (v != null) {
                        val speed = snapshot.fresh(Metric.SPEED, ts)
                        val rpm = snapshot.fresh(Metric.RPM, ts)
                        onCorrelation(correlation.onCoolant(ts, v, idle = speed != null && speed < 1.0 && rpm != null && rpm > ENGINE_RUNNING_RPM))
                        if (ecuSilent) {
                            ecuSilent = false
                            // La ECU volvio: las experimentales que ya habian respondido vuelven al sondeo, y el ATF se busca de nuevo.
                            gate.onEcuRecovered(remembered()).forEach { scheduler.setActive(it, true) }
                            if (atfHeader == null) c.probeAtf()?.let { h ->
                                atfHeader = h
                                scheduler.setActive(Metric.ATF_TEMP, true)
                                MonitorRepository.update { it.copy(atfHeader = h) }
                            }
                        }
                        lastCoolantOk = ts
                        // Grabacion extendida: con contacto puesto (la ECU contesta) cuenta como vivo aunque las RPM sean 0.
                        if (MonitorRepository.state.value.extendedRecording) offDetector?.onEngineData(ts)
                    } else if (!ecuSilent && ts - lastCoolantOk > ECU_SILENT_MS) {
                        ecuSilent = true
                        fanSession.onGap()
                    }
                }
                Metric.SPEED, Metric.RPM -> {
                    engine.onVehicleContext(snapshot.fresh(Metric.SPEED, ts), snapshot.fresh(Metric.RPM, ts), ts)
                    if (m == Metric.SPEED) {
                        trip.onSpeed(v, ts)
                        if (v != null) sensors?.obdSpeed = ts to v
                        if (arrival.onSpeed(v, ts)) {
                            event("ARRIVAL", "Llegada: velocidad 0 sostenida tras rodar")
                            if (!MonitorRepository.state.value.extendedRecording) MonitorRepository.update { it.copy(arrivalOffer = true) }
                        }
                        if (v != null && v >= ArrivalDetector.MOVING_KMH && MonitorRepository.state.value.arrivalOffer) {
                            MonitorRepository.update { it.copy(arrivalOffer = false) }
                        }
                    } else offDetector?.onRpm(v, ts)
                }
                Metric.DISTANCE_SINCE_CLEAR -> trip.onDistanceSinceClear(v, ts)
                else -> {}
            }

            // Un clon colgado deja el socket abierto pero no contesta: se fuerza la reconexion (ATZ de nuevo).
            timeouts = if (r is ElmResponse.Error && r.error == ElmError.TIMEOUT) timeouts + 1 else 0
            if (timeouts >= MAX_CONSECUTIVE_TIMEOUTS) throw IOException("El adaptador dejo de responder")
            // ATRV lo contesta el adaptador y el ATF un modulo aparte: no cuentan para saber si la ECU responde.
            val busDown = m.isStandardPid && r is ElmResponse.Error &&
                r.error in setOf(ElmError.UNABLE_TO_CONNECT, ElmError.CAN_ERROR, ElmError.BUS_ERROR)
            busErrors = if (busDown) busErrors + 1 else if (v != null && m.isStandardPid) 0 else busErrors
            val phase = if (busErrors >= 3) ConnectionPhase.ECU_NO_RESPONSE else ConnectionPhase.ECU_ONLINE
            val snap = snapshot
            MonitorRepository.update {
                it.copy(telemetry = snap, phase = phase, phaseDetail = if (busDown) describe((r as ElmResponse.Error).error) else "",
                    reconnectAttempt = 0, nextRetryAt = null)
            }
            if (m == Metric.COOLANT) {
                publish(ts)
                labStep(c, snapshot)
            }
        }
    }

    /**
     * Mazda PID Lab: como maximo una consulta experimental justo despues de leer el refrigerante (que conserva
     * la maxima prioridad), y solo con el vehiculo detenido, la ECU respondiendo y sin advertencia termica.
     * La pausa entre consultas la impone LabState.take (1 s al identificar o validar, 2 s en vivo).
     */
    private suspend fun labStep(c: Elm327Client, t: TelemetrySnapshot) {
        if (!MazdaLabRepository.state.value.active) return
        val block = {
            LabSafety.blockReason(t.fresh(Metric.SPEED, System.currentTimeMillis()), MonitorRepository.state.value.ecuOnline, engine.status.state)
        }
        block()?.let { reason -> MazdaLabRepository.update { it.gate(reason) }; return }
        val now = System.currentTimeMillis()
        var task: LabTask? = null
        MazdaLabRepository.update { s -> s.take(now).let { (next, tk) -> task = tk; next } }
        val monitor = MonitorRepository.state.value
        val base = MazdaLabRepository.baseSample(monitor, now)
        val is29 = c.isCan && !c.is11BitCan
        try {
            when (val tk = task) {
                null -> {}
                is LabTask.Identify -> {
                    val x = if (tk.step.withHeaders) c.experimental(tk.step.requestHeader, listOf(tk.step.command)).single()
                    else c.command(tk.step.command).let { RawExchange(tk.step.command, it, c.lastRaw, System.currentTimeMillis()) }
                    val ctx = IdContext(c.is11BitCan, is29, monitor.supportedPids, monitor.atfHeader)
                    MazdaLabRepository.update { it.onIdentify(tk.step, x, base, ctx) }
                }
                is LabTask.Query -> {
                    val cand = MazdaLabCatalog.byKey.getValue(tk.key)
                    val attempts = queryWithRetry(cand, is29, canRetry = { block() == null }) {
                        c.experimental(cand.ecu.requestHeader, listOf(cand.command)).single()
                    }
                    MazdaLabRepository.update { it.onQuery(tk.key, attempts, base) }
                    onLabResult(tk.key, attempts.last().second)
                }
            }
        } catch (e: IllegalArgumentException) {
            // Lista blanca o cabecera rechazada: se detiene el laboratorio, nunca el monitoreo.
            MazdaLabRepository.update { it.stop("Detenido: ${e.message}") }
        } catch (e: IllegalStateException) {
            MazdaLabRepository.update { it.stop("Detenido: ${e.message}") }
        }
    }

    /**
     * Al conectar (o al reintentar desde el laboratorio): lee la CALID de la PCM y sondea una vez FAN_DUTY (siempre)
     * y AC_STATE (si respondio antes con esta misma CALID, o en un reintento). Un solo intento por DID: no se martillea.
     */
    private suspend fun probeExperimental(c: Elm327Client, retry: Boolean = false) {
        if (!c.is11BitCan) return // cabecera fisica 7E0 solo en CAN de 11 bits
        // Al conectar se relee siempre: otra PCM (otro carro) en la misma sesion no hereda los DID recordados.
        // El 0904 a veces no contesta (pasó el 5-dic): el CVN de la PCM (0906) tambien identifica el perfil.
        if (!retry || profileKeys.isEmpty()) profileKeys = listOfNotNull(readCalibration(c), readCvn(c)?.let(ExperimentalMemory::cvnKey))
        val calid = profileKeys.firstOrNull { !it.startsWith("CVN:") }
        MonitorRepository.update { it.copy(experimental = it.experimental.copy(calibration = calid)) }
        val remembered = remembered()
        for (m in ExperimentalGate.connectProbes(remembered, retry || gate.active(Metric.AC_STATE))) {
            val r = c.readDid(LabEcu.PCM.requestHeader, m.command, 1500)
            onExperimental(m, r, System.currentTimeMillis(), polled = false)
        }
    }

    /** DID experimentales recordados para el perfil de esta ECU (CALID o CVN). */
    private suspend fun remembered() = ExperimentalMemory.remembered(prefs.experimentalDids(), profileKeys)

    /** CVN de la PCM (0906, una trama por modulo). Null si no contesta. */
    private suspend fun readCvn(c: Elm327Client): String? {
        val x = c.experimental(null, listOf("0906")).single()
        val lines = (x.response as? ElmResponse.Ok)?.lines ?: return null
        return IdDecoder.mode09(lines, 0x06, false) { b -> IdDecoder.cvn(b) }[LabEcu.PCM.responseHeader]
            ?.split(", ")?.firstOrNull()?.takeIf { it.isNotBlank() }
    }

    /** CALID de la PCM (0904 con ATH1, 7E8). Null si no contesta: entonces no se recuerda nada. */
    private suspend fun readCalibration(c: Elm327Client): String? {
        val x = c.experimental(null, listOf("0904")).single()
        val lines = (x.response as? ElmResponse.Ok)?.lines ?: return null
        return IdDecoder.mode09(lines, 0x04, false) { b -> IdDecoder.ascii(b, 16) }[LabEcu.PCM.responseHeader]
            ?.split(", ")?.firstOrNull()?.takeIf { it.isNotBlank() }
    }

    /**
     * Una lectura de FAN_DUTY, GEN_V, GEN_FC o AC_STATE: sondeo ([polled]) o prueba al conectar. Nunca toca el motor termico ni
     * las alertas. Sin respuesta valida el valor queda en null (nunca 0) y cuenta como fallo.
     */
    private suspend fun onExperimental(m: Metric, r: ElmResponse, ts: Long, polled: Boolean, ecuAlive: Boolean = true) {
        val reading = ExperimentalDid.read(m, r)
        val v = reading.data?.let { PidDecoder.decode(m, it.toIntArray()) }
        val raw = (r as? ElmResponse.Ok)?.lines?.joinToString(" ") ?: (r as ElmResponse.Error).error.name
        if (polled) {
            if (!gate.onPoll(m, v != null, ecuAlive)) scheduler?.setActive(m, false)
        } else {
            gate.onProbe(m, v != null)
            scheduler?.setActive(m, v != null)
        }
        if (v != null) rememberExperimental(m)
        var group: CorrelationGroup? = null
        if (v != null && m == Metric.FAN_DUTY) {
            fanSession.onReading(ts, v); group = correlation.onFanDuty(ts, v, raw)
            transitions.onFanDemand(ts, v)?.let { if (activeBurst == null) burstRequested = it }
            guided?.takeIf { it.phase == FanTestPhase.AC_ON }?.let { onGuidedDemand(ts, v) }
        }
        if (v != null && m == Metric.AC_STATE) group = correlation.onAcState(ts, v, raw)
        if (v != null && m == Metric.GEN_FC) group = correlation.onGenFc(ts, v, raw)
        onCorrelation(group)
        val status = gate.status(m)
        MonitorRepository.update { st ->
            val e = st.experimental
            st.copy(experimental = when (m) {
                Metric.FAN_DUTY -> e.copy(fanStatus = status, fanActiveMs = fanSession.activeMs, fanMaxPct = fanSession.maxPct)
                    .let { if (v != null) it.copy(fanPct = v, fanAt = ts, fanRaw = raw) else it }
                Metric.GEN_V -> if (v != null) e.copy(genV = v, genVAt = ts, genVRaw = raw) else e
                Metric.GEN_FC -> if (v != null) e.copy(genFcPct = v, genFcAt = ts, genFcRaw = raw) else e
                else -> e.copy(acStatus = status).let { if (v != null) it.copy(acValue = v, acAt = ts, acRaw = raw) else it }
            })
        }
    }

    /** Recuerda el DID con el perfil de esta PCM (CALID y CVN): al reconectar se sondea sin pasar por el laboratorio. */
    private suspend fun rememberExperimental(m: Metric) {
        if (profileKeys.isEmpty()) return
        val text = prefs.experimentalDids()
        if (profileKeys.all { m in ExperimentalMemory.remembered(text, it) }) return
        prefs.setExperimentalDids(ExperimentalMemory.remember(text, profileKeys, m))
    }

    /**
     * Respuesta del laboratorio (con ATH1, cabecera de respuesta verificada). FAN_DUTY, GEN_V, GEN_FC o AC_STATE
     * positivos entran al sondeo del tablero en esta conexion y quedan recordados para el perfil de la ECU.
     */
    private suspend fun onLabResult(key: String, r: com.thermoguard.obd.core.obd.lab.LabResult) {
        val now = System.currentTimeMillis()
        val metric = ExperimentalGate.POLLED.find { "PCM_%04X".format(it.experimentalDid!!) == key }
        if (metric != null && r.status.responded && !gate.active(metric)) {
            gate.onProbe(metric, true)
            scheduler?.setActive(metric, true)
            rememberExperimental(metric)
            MonitorRepository.update { st ->
                st.copy(experimental = when (metric) {
                    Metric.FAN_DUTY -> st.experimental.copy(fanStatus = gate.status(metric))
                    Metric.AC_STATE -> st.experimental.copy(acStatus = gate.status(metric))
                    else -> st.experimental
                })
            }
        }
        val raw = r.frames.joinToString(" ") { f -> f.header + f.bytes.joinToString("") { "%02X".format(it) } }
        r.values["GEN_V"]?.takeIf { key == "PCM_16E9" && r.status == com.thermoguard.obd.core.obd.lab.ValidationStatus.CANDIDATE_DECODED }?.let { v ->
            MonitorRepository.update { it.copy(experimental = it.experimental.copy(genV = v, genVAt = now, genVRaw = raw)) }
        }
        r.values["GEN_FC"]?.takeIf { key == "PCM_16E8" && r.status == com.thermoguard.obd.core.obd.lab.ValidationStatus.CANDIDATE_DECODED }?.let { v ->
            MonitorRepository.update { it.copy(experimental = it.experimental.copy(genFcPct = v, genFcAt = now, genFcRaw = raw)) }
            onCorrelation(correlation.onGenFc(now, v, raw))
        }
    }

    /** Un grupo con dos o mas senales pasa al JSON del laboratorio; a Room va al cerrarse su ventana (tickerLoop). */
    private fun onCorrelation(g: CorrelationGroup?) {
        if (g == null || !g.together) return
        val together = correlation.all.filter { it.together }
        MazdaLabRepository.update { it.copy(correlations = together) }
    }

    /** Guarda en el historial los grupos cuya ventana ya cerro (o todos, al detener). Una sola vez cada uno. */
    private fun persistCorrelations(now: Long, all: Boolean = false) {
        for (g in correlation.all) {
            if (!g.together || g.id in persistedCorrelations) continue
            if (!all && now <= g.startAt + CorrelationDetector.WINDOW_MS) continue
            persistedCorrelations += g.id
            event("CORRELATION", "#${g.id}: ${g.text}", at = g.startAt)
        }
    }

    /**
     * Cada consulta de voltaje (exitosa o no) entra una vez al motor electrico. Sus eventos van tal cual a Room,
     * a la alerta del panel y a la notificacion, y su id a las filas del CSV.
     */
    private fun onVoltage(m: Metric, r: ElmResponse, raw: String, v: Double?, ts: Long, t: TelemetrySnapshot) {
        val source = if (m == Metric.ECU_VOLTAGE) VoltageSource.ECU else VoltageSource.ATRV
        val status = engine.status
        val vehicle = VehicleSnapshot(t.fresh(Metric.RPM, ts), t.fresh(Metric.SPEED, ts), status.currentC.takeIf { !status.isStale }, lastContext)
        val error = when {
            v != null -> null
            r is ElmResponse.Error -> describe(r.error)
            else -> "respuesta inválida"
        }
        val u = electrical.onReading(source, raw, v, ts, vehicle, error)
        val state = MonitorRepository.state.value
        // IDLE_VOLTAGE_DROP es del monitor electrico: aqui solo se cruza en el tiempo, sin recalcularla.
        for (e in u.events) if (e.type == com.thermoguard.obd.core.electrical.ElectricalEventType.IDLE_VOLTAGE_DROP) {
            onCorrelation(correlation.onVoltageDrop(e.at, e.source?.csv ?: source.csv, e.valueV, electrical.lastIdleBaselineV, e.raw, e.id))
        }
        if (v != null) onCorrelation(correlation.onVoltage(ts, source.csv, v, raw))
        for (e in u.events) {
            state.sessionId?.let { recorder?.electricalEvent(e.toEntity(it)) }
            if (e.severity >= ElectricalSeverity.ADVISORY) {
                runCatching {
                    getSystemService(NotificationManager::class.java)
                        .notify(Notifications.ELECTRICAL_ID, Notifications.electrical(this, e, state.simulated))
                }
            }
        }
        MonitorRepository.update { it.copy(electrical = electrical.row(ts), electricalAlert = electrical.alert) }
    }

    /** Contexto, recuperaciones, ventilador inferido, ralenti, prediccion y aprendizaje con cada lectura de refrigerante. */
    private fun onThermalSample(input: VehicleInput) {
        val u = intel.onSample(input)
        val ctx = u.insight.context
        if (ctx == DrivingContext.ENGINE_OFF && lastContext != DrivingContext.ENGINE_OFF && lastContext != DrivingContext.UNKNOWN) {
            val stopped = (input.speedKmh ?: 0.0) <= 1.0
            event("ENGINE_STOPPED", if (stopped) "Motor apagado con el vehículo detenido (estacionamiento confirmado)" else "Motor apagado")
        }
        lastContext = ctx
        u.closed?.let(::onRecoveryClosed)
        trackAnomaly(input, u.insight.idle.anomaly)
        collector?.onSample(input, u.insight)?.let { learn(it) }
    }

    private fun onRecoveryClosed(e: RecoveryEvent) {
        val idle = when (e.type) {
            RecoveryType.PROBABLE_FAN_COOLING, RecoveryType.LOW_SPEED_THERMAL_RECOVERY -> true
            RecoveryType.PASSIVE_COOLING -> false
            else -> null
        }
        onCorrelation(correlation.onThermalRecovery(e.minAt, e.type.label, e.peakC, e.minC, idle))
        val id = MonitorRepository.state.value.sessionId ?: return
        recorder?.thermalEvent(
            ThermalEventEntity(
                sessionId = id, startedAt = e.peakAt, endedAt = e.minAt, type = e.type.name,
                startC = e.startC, peakC = e.peakC, minC = e.minC, dropC = e.dropC, durationSec = e.durationSec,
                coolRateCPerMin = e.coolRateCPerMin, avgSpeedKmh = e.avgSpeedKmh, avgRpm = e.avgRpm, avgLoadPct = e.avgLoadPct,
                loadRangePct = e.loadRangePct, context = e.context.name, quality = e.quality.name,
                fanEvidence = e.fan.evidence.name,
            ),
            tagSamples = true, fanInferred = e.fan.inferred,
        )
        if (e.type == RecoveryType.PROBABLE_FAN_COOLING) {
            event("FAN_CYCLE", "Probable ciclo del electroventilador (inferido, no confirmado): ${e.peakC.roundToInt()} → " +
                "${e.minC.roundToInt()} °C en ${e.durationSec.roundToInt()} s, evidencia ${e.fan.evidence.label.lowercase()}", e.peakC)
        }
        // Coincidencia temporal entre caida de voltaje en ralenti y recuperacion: se registra, no se atribuye.
        val drops = electrical.idleDropsBetween(e.peakAt - 30_000, e.minAt)
        if (drops.isNotEmpty()) {
            event("VOLTAGE_DROP_RECOVERY", "${drops.size} caída(s) de voltaje en ralentí durante una recuperación térmica " +
                "(${e.type.label.lowercase()}, ${e.peakC.roundToInt()} → ${e.minC.roundToInt()} °C). Eventos eléctricos " +
                drops.joinToString { "#${it.id}" } + ". Coincidencia en el tiempo: no se atribuye al electroventilador.", e.peakC)
        }
        if (collector != null) learn(VehicleThermalProfile.fanObservations(id, e, settings.thermal.warningFromC))
    }

    private fun learn(o: List<ThermalObservation>) {
        if (o.isEmpty()) return
        recorder?.observations(o.map { ThermalObservationEntity(sessionId = it.sessionId, at = it.at, kind = it.kind, context = it.context, value = it.value) })
        observations += o
        val profile = VehicleThermalProfile.build(observations)
        applyProfile(profile)
        MonitorRepository.update { it.copy(profile = profile) }
    }

    /** El aprendizaje solo puede adelantar el aviso por falta de recuperacion, nunca retrasarlo. */
    private fun applyProfile(p: VehicleThermalProfile) {
        intel.learnedNoRecoveryFromC = if (p.fanReady) p.fanPeak?.let { it.p95 + 2.0 } else null
    }

    /** Anomalia en ralenti como evento termico con inicio y fin. */
    private fun trackAnomaly(input: VehicleInput, anomaly: Boolean) {
        val start = anomalyStartedAt
        if (anomaly) {
            if (start == null) anomalyStartedAt = input.t
            anomalyPeakC = maxOf(anomalyPeakC ?: 0.0, input.coolantC ?: 0.0)
        } else if (start != null) {
            val id = MonitorRepository.state.value.sessionId
            if (id != null) recorder?.thermalEvent(
                ThermalEventEntity(
                    sessionId = id, startedAt = start, endedAt = input.t, type = "IDLE_ANOMALY", startC = null,
                    peakC = anomalyPeakC, minC = null, dropC = null, durationSec = (input.t - start) / 1000.0,
                    coolRateCPerMin = null, avgSpeedKmh = null, avgRpm = null, avgLoadPct = null, loadRangePct = null,
                    context = DrivingContext.STATIONARY_IDLE.name, quality = null, fanEvidence = null,
                ),
                tagSamples = false, fanInferred = false,
            )
            anomalyStartedAt = null
            anomalyPeakC = null
        }
    }

    private suspend fun readDtc(c: Elm327Client) {
        val stored = c.command("03", 5000)
        val pending = c.command("07", 5000)
        val err = listOf(stored, pending).filterIsInstance<ElmResponse.Error>().firstOrNull { it.error != ElmError.NO_DATA }
        val report = DtcReport(
            readAt = System.currentTimeMillis(),
            stored = (stored as? ElmResponse.Ok)?.let { DtcDecoder.parse(it.lines, 0x03, c.isCan) }.orEmpty(),
            pending = (pending as? ElmResponse.Ok)?.let { DtcDecoder.parse(it.lines, 0x07, c.isCan) }.orEmpty(),
            error = err?.let { describe(it.error) },
        )
        MonitorRepository.update { it.copy(dtc = report, dtcInProgress = false) }
    }

    /** Cada segundo: edad del dato, estados de perdida, alertas, overlay, notificacion y registro. */
    private suspend fun tickerLoop() {
        while (coroutineContext.isActive) {
            val now = System.currentTimeMillis()
            engine.tick(now)
            intel.tick(now)?.let(::onRecoveryClosed)
            publish(now)
            persistCorrelations(now)
            checkGuided()
            if (now - lastSampleAt >= 2000) { lastSampleAt = now; recordSample(now) }
            if (offDetector?.isOff(now) == true) {
                val min = VehicleOffDetector.TIMEOUT_MS / 60_000
                scope.launch { stopMonitoring(reason = "Vehículo apagado: $min min sin motor en marcha") }
                return
            }
            delay(1000)
        }
    }

    private fun publish(now: Long) {
        val insight = intel.insight
        // La anomalia en ralenti solo cuenta con dato fresco; la perdida de datos la cubre MONITORING_LOST.
        val status = engine.status.let { it.copy(idleAnomaly = !it.isStale && insight.idle.anomaly) }
        val decision = policy.evaluate(status, now)
        val state = MonitorRepository.state.value
        notifier.handle(decision, state.simulated, settings)

        if (decision.level > lastAlertLevel || (decision.reason != lastReason && decision.level >= AlertLevel.WARNING)) {
            val type = when (decision.reason) {
                AlertReason.CRITICAL_TEMP -> "CRITICAL"
                AlertReason.WARNING_TEMP -> "WARNING"
                AlertReason.IDLE_ANOMALY -> "IDLE_ANOMALY"
                AlertReason.RAPID_RISE -> "RAPID_RISE"
                AlertReason.MONITORING_LOST -> "MONITORING_LOST"
                else -> null
            }
            if (type != null) event(type, decision.message, status.currentC)
        }
        lastAlertLevel = decision.level
        lastReason = decision.reason

        MonitorRepository.update { s ->
            val chart = if (status.currentC != null && status.lastValidAt == now) {
                (s.chart + ChartPoint(
                    now, status.currentC, status.smoothedC ?: status.currentC, s.telemetry.fresh(Metric.SPEED, now),
                    loadPct = s.telemetry.fresh(Metric.ENGINE_LOAD, now), rpm = s.telemetry.fresh(Metric.RPM, now),
                    idle = insight.idle.idle, recovering = insight.recovering, alert = decision.level >= AlertLevel.WARNING,
                ))
                    .dropWhile { now - it.t > CHART_WINDOW_MS }
            } else s.chart
            s.copy(
                thermal = status, alert = decision, chart = chart, now = now, tripKm = trip.km,
                electrical = electrical.row(now), electricalAlert = electrical.alert,
                // Sin dato fresco no hay prediccion que mostrar.
                insight = if (status.isStale) insight.copy(prediction = null) else insight,
            )
        }
        val fresh = MonitorRepository.state.value
        overlay.update(fresh)
        val key = Notifications.contentKey(fresh)
        if (key != lastNotificationKey) {
            lastNotificationKey = key
            getSystemService(NotificationManager::class.java).notify(Notifications.ONGOING_ID, Notifications.ongoing(this, fresh))
        }
    }

    /** Tras grabar la fila del cambio de A/C: dispara la rafaga (punto 3). */
    private fun onAcMarked(m: Mark) {
        transitions.onManual(m.at)?.let { if (activeBurst == null) burstRequested = it }
    }

    // ================= Rafaga =================

    private suspend fun startBurst(c: Elm327Client, ev: TransitionEvent) {
        // Temporizado adaptativo agresivo solo durante la rafaga; ATST queda en el valor del adaptador (un tope fijo
        // corto en un clon lento da NO DATA y le quitaria lecturas al refrigerante).
        val atat = (c.command("ATAT2", 1000) as? ElmResponse.Ok)?.let { "OK" } ?: "no soportado"
        val pre = burstHistory.filter { it.atMs >= ev.atMs - 5_000 }.toMutableList()
        val b = ActiveBurst(ev, BurstPlan(System.currentTimeMillis()), pre, BurstRateMeter(), atat)
        activeBurst = b
        event("BURST_START", "Ráfaga #${ev.id}: ${ev.type.label} (${ev.before ?: "?"} → ${ev.after ?: "?"} %). ATAT2: $atat")
        publishBurst(b, active = true)
    }

    private suspend fun finishBurst(c: Elm327Client, b: ActiveBurst) {
        activeBurst = null
        runCatching { c.command("ATAT1", 1000) }
        val stats = BurstStatsCalc.compute(b.event.atMs, b.samples)
        val sid = MonitorRepository.state.value.sessionId
        val name = BurstCsv.fileName(b.event)
        val file = sid?.let { writeSessionFile(it, name, BurstCsv.text(b.samples)) }
        val rate = b.meter.total()
        event("BURST", "Ráfaga #${b.event.id} (${b.event.type.label}): " +
            "excitación ${fmt(stats.genFcDeltaPct, "%+.1f %%")}, carga ${fmt(stats.loadDeltaPct, "%+.1f %%")}, " +
            "caída ECU ${fmt(stats.ecuVoltDropV, "%.3f V")}, caída alternador ${fmt(stats.genVoltDropV, "%.3f V")}, " +
            "RPM ${fmt(stats.rpmDelta, "%+.0f")}. Tasa ${fmt(rate, "%.1f")} muestras/s (" +
            b.meter.perCommand().entries.joinToString { "${it.key} ${"%.2f".format(java.util.Locale.US, it.value)}" } + "). ATAT2: ${b.atat}. Archivo $name")
        publishBurst(b, active = false, stats = stats, file = file?.name)
        guided?.takeIf { it.phase.active && b.event.type.name == "SUBE" && guidedRec.firstUpStats == null }?.let { guidedRec = guidedRec.copy(firstUpStats = stats) }
    }

    private fun publishBurst(b: ActiveBurst, active: Boolean, stats: com.thermoguard.obd.core.burst.BurstStats? = null, file: String? = null) {
        MonitorRepository.update {
            it.copy(burst = BurstInfo(b.event.id.toLong(), b.event.type.label, b.event.atMs, active, b.meter.total(), b.meter.perCommand(),
                stats ?: it.burst?.stats?.takeIf { _ -> it.burst.eventId == b.event.id.toLong() }, b.atat, file))
        }
    }

    /** Archivos de la sesion (rafagas, acustica, informe de la prueba): files/route/session_<id>/. */
    private suspend fun writeSessionFile(sessionId: Long, name: String, text: String): File? = withContext(Dispatchers.IO) {
        runCatching {
            File(sessionDir(this@MonitoringService, sessionId).apply { mkdirs() }, name).apply { writeText(text) }
        }.getOrNull()
    }

    private fun fmt(v: Double?, pattern: String) = v?.let { String.format(java.util.Locale.US, pattern, it) } ?: "sin dato"

    // ================= Prueba guiada =================

    private fun startGuided() {
        val s = MonitorRepository.state.value
        if (!s.running) return
        val now = System.currentTimeMillis()
        val g = GuidedFanTest()
        g.onSample(now, engine.status.currentC.takeIf { !engine.status.isStale }, s.telemetry.fresh(Metric.SPEED, now), s.telemetry.fresh(Metric.RPM, now))
        val failures = g.start(now)
        if (failures.isEmpty()) {
            guided = g
            guidedRec = GuidedRecord(startedAt = now)
            stopAlarm()
            event("GUIDED_TEST", "Prueba guiada iniciada a ${engine.status.currentC?.roundToInt()} °C")
        } else guided = null
        MonitorRepository.update { it.copy(guided = GuidedInfo(g.phase, g.remainingMs(now), failures, startedAt = now.takeIf { failures.isEmpty() })) }
    }

    private fun onGuidedDemand(ts: Long, pct: Double) {
        val r = guidedRec
        guidedRec = r.copy(maxDemand = maxOf(r.maxDemand ?: 0.0, pct), firstDemandAt = r.firstDemandAt ?: ts.takeIf { pct > 0 })
        // Con demanda en la fase con A/C: captura activa a los 5 s, si hay base y permiso.
        if (pct > 0 && r.activeCaptureStarted.not() && acousticBaseline != null) {
            guidedRec = guidedRec.copy(activeCaptureStarted = true)
            scope.launch { delay(5_000); captureAcoustic(manual = false) }
        }
    }

    /** Fases, aborto y fin, en cada ECT y cada segundo. */
    private fun checkGuided() {
        val g = guided ?: return
        val now = System.currentTimeMillis()
        val before = MonitorRepository.state.value.guided.phase
        g.tick(now)
        if (g.phase != before) {
            event("GUIDED_TEST", "Fase: ${g.phase.label}")
            when (g.phase) {
                FanTestPhase.ABORTED -> g.abort?.let { a ->
                    startAlarm()
                    event("GUIDED_TEST", "ABORTADA: ${a.reason.label} (ECT ${a.ectC?.roundToInt() ?: "--"} °C). ${a.instruction}", a.ectC)
                    runCatching {
                        getSystemService(NotificationManager::class.java).notify(Notifications.GUIDED_ID, Notifications.guidedAbort(this, a.reason.label, a.instruction))
                    }
                    finishGuided(now)
                }
                FanTestPhase.DONE -> finishGuided(now)
                else -> {}
            }
        }
        // Base acustica a los 40 s de la fase sin A/C (deja 10 s de captura antes de pedir el A/C).
        if (g.phase == FanTestPhase.BASELINE_AC_OFF && !guidedRec.baselineCaptureStarted && (g.remainingMs(now) ?: 0) <= 20_000) {
            guidedRec = guidedRec.copy(baselineCaptureStarted = true)
            scope.launch { captureAcoustic(manual = false, forceBaseline = true) }
        }
        publishGuided()
    }

    private fun publishGuided() {
        val g = guided
        val now = System.currentTimeMillis()
        MonitorRepository.update { s ->
            s.copy(guided = if (g == null) s.guided else s.guided.copy(phase = g.phase, remainingMs = g.remainingMs(now), abort = g.abort, failures = emptyList()))
        }
    }

    private fun finishGuided(now: Long) {
        val r = guidedRec
        val slopes = StationarySlope.session(r.samples, StationarySlope.WINDOW_30S)
        val acOn = r.acOnAt
        val inPhase = r.samples.filter { acOn != null && it.t >= acOn && it.ectC != null }
        val input = FanTestInput(
            maxDemandAcPct = r.maxDemand,
            secondsToFirstDemand = if (acOn != null && r.firstDemandAt != null) (r.firstDemandAt - acOn) / 1000.0 else null,
            excitationDeltaPct = r.firstUpStats?.genFcDeltaPct,
            voltageDropV = r.firstUpStats?.ecuVoltDropV,
            acousticPeakDb = r.acousticPeakDb,
            slopeZeroDemandCPerMin = slopes.zeroDemand.medianCPerMin,
            slopeWithDemandCPerMin = slopes.activeDemand.medianCPerMin,
            ectStartC = r.ectStartC,
            ectTrendCPerMin = inPhase.takeIf { it.size >= 3 }?.let { StationarySlope.leastSquares(it.map { p -> p.t to p.ectC!! }) },
        )
        val verdict = FanVerdictEngine.evaluate(input)
        val report = buildString {
            appendLine("Prueba guiada del ventilador con A/C")
            appendLine("Fase final: ${guided?.phase?.label}")
            guided?.abort?.let { appendLine("Aborto: ${it.reason.label} a ${it.ectC} °C. ${it.instruction}") }
            appendLine("Veredicto: ${verdict.text}")
            appendLine("Regla: ${verdict.rule}")
            if (verdict.missing.isNotEmpty()) appendLine("Faltan: ${verdict.missing.joinToString()}")
            appendLine("Valores crudos:")
            verdict.used.forEach { (k, v) -> appendLine("  $k = ${v ?: "sin dato"}") }
            appendLine("Ventanas de pendiente en parado (30 s): ${slopes.windows.size}")
            slopes.windows.forEach { w -> appendLine("  ${w.startMs}: ${"%.2f".format(java.util.Locale.US, w.slopeCPerMin)} °C/min, ECT media ${"%.1f".format(java.util.Locale.US, w.meanEctC)}, grupo ${w.fanGroup}") }
        }
        val sid = MonitorRepository.state.value.sessionId
        if (sid != null) scope.launch { writeSessionFile(sid, "guided_${now}.txt", report) }
        event("GUIDED_TEST", "Veredicto: ${verdict.text} Valores: " + verdict.used.entries.joinToString { "${it.key}=${it.value ?: "sin dato"}" })
        MonitorRepository.update { it.copy(guided = it.guided.copy(verdict = verdict)) }
    }

    private fun startAlarm() {
        stopAlarm()
        alarmTone = runCatching { android.media.ToneGenerator(android.media.AudioManager.STREAM_ALARM, 100) }.getOrNull()
        alarmTone?.startTone(android.media.ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 8_000)
    }

    private fun stopAlarm() {
        alarmTone?.let { runCatching { it.stopTone(); it.release() } }
        alarmTone = null
    }

    // ================= Acustica =================

    /**
     * Captura de 10 s. Con demanda 0 (o [forceBaseline]) queda como base; con demanda > 0 se compara con la base.
     * Sin dato de demanda no se clasifica: se informa y no se usa.
     */
    private suspend fun captureAcoustic(manual: Boolean, forceBaseline: Boolean = false) {
        if (acousticJob?.isActive == true) return
        if (!AcousticCapture.granted(this)) {
            MonitorRepository.update { it.copy(acoustic = it.acoustic.copy(message = "Falta el permiso del micrófono: concédelo en Prueba de ruta")) }
            return
        }
        acousticJob = scope.launch {
            MonitorRepository.update { it.copy(acoustic = it.acoustic.copy(capturing = true, message = "Capturando 10 s…")) }
            val startAt = System.currentTimeMillis()
            val demand = MonitorRepository.state.value.experimental.let { e -> e.fanPct?.takeIf { e.fanAt?.let { at -> startAt - at <= 10_000 } == true } }
            val spec = AcousticCapture.capture(this@MonitoringService)
            val sid = MonitorRepository.state.value.sessionId
            if (spec == null) {
                MonitorRepository.update { it.copy(acoustic = it.acoustic.copy(capturing = false, message = "No se pudo abrir el micrófono")) }
                return@launch
            }
            val n = ++fileSeq
            sid?.let { writeSessionFile(it, "acoustic_${n}.txt", spec.serialize()) }
            val blades = prefs.fanBlades().takeIf { it > 0 }
            val msg: String
            var info = MonitorRepository.state.value.acoustic.copy(capturing = false)
            when {
                forceBaseline || demand == 0.0 -> {
                    acousticBaseline = spec
                    msg = "Base guardada (demanda ${demand?.roundToInt() ?: "?"} %), ${spec.peaks.size} picos"
                    info = info.copy(baselineAt = startAt)
                }
                demand == null -> msg = "Sin dato de demanda del ventilador: captura no clasificada"
                acousticBaseline == null -> msg = "Falta una captura base con demanda 0"
                else -> {
                    val sig = FanAcoustics.compare(acousticBaseline!!, spec, blades = blades)
                    msg = if (sig == null) "Sin pico nuevo con demanda ${demand.roundToInt()} % (umbral 6 dB)"
                    else "Pico nuevo ${sig.hz.roundToInt()} Hz, +${"%.1f".format(java.util.Locale.US, sig.dbOverBaselineFloor)} dB" +
                        (sig.rpm?.let { " (${it.roundToInt()} rpm con $blades aspas)" } ?: "")
                    info = info.copy(lastPeakDb = sig?.dbOverBaselineFloor ?: 0.0, lastPeakHz = sig?.hz, lastRpm = sig?.rpm)
                    if (guided?.phase?.active == true || guided?.phase == FanTestPhase.DONE) guidedRec = guidedRec.copy(acousticPeakDb = sig?.dbOverBaselineFloor ?: 0.0)
                }
            }
            event("ACOUSTIC", (if (manual) "Captura manual: " else "Captura de la prueba: ") + msg + ". Archivo acoustic_$n.txt")
            MonitorRepository.update { it.copy(acoustic = info.copy(message = msg)) }
        }
    }

    // ================= Fotos de diagnostico (0101, DTC 03/07/0A y freeze frame) =================

    /** Al primer enlace de la sesion y al detener: se encola y se lee un comando por vuelta, tras el ECT. */
    private fun endOrStartDiagPending(): Boolean = diagQueue.isNotEmpty()

    private fun queueDiag(label: String) {
        diagLabel = label
        diagResults.clear()
        diagQueue.clear()
        diagQueue.addAll(listOf("0101", "03", "07", "0A"))
    }

    private suspend fun diagStep(c: Elm327Client) {
        // Solo justo despues de un ECT fresco: el refrigerante nunca espera mas de una consulta.
        if (lastEctOkAt?.let { System.currentTimeMillis() - it < 800 } != true) return
        val cmd = diagQueue.removeFirst()
        val r = c.command(cmd, 2000)
        diagResults += cmd to r
        if (cmd == "03") {
            val stored = DtcReader.read(0x03, r)
            if (stored.codes.isNotEmpty()) diagQueue.addAll(FreezeFrame.REQUESTS)
        }
        if (diagQueue.isEmpty()) finishDiag()
    }

    private fun finishDiag() {
        val text = buildString {
            for ((cmd, r) in diagResults) {
                val raw = (r as? ElmResponse.Ok)?.lines?.joinToString(" ") ?: (r as ElmResponse.Error).error.name
                append(cmd).append(": ")
                when (cmd) {
                    "0101" -> MilStatus.fromResponse(r).firstOrNull()?.let { append("MIL ${if (it.milOn) "encendida" else "apagada"}, ${it.dtcCount} DTC") } ?: append("sin respuesta")
                    "03", "07", "0A" -> DtcReader.read(cmd.toInt(16), r).let { append(it.status.name).append(" ").append(it.codes.joinToString().ifEmpty { "sin códigos" }) }
                    else -> if (cmd == "020200") append("DTC del freeze frame ${FreezeFrame.decodeDtc(r) ?: "ninguno"}")
                        else FreezeFrame.PIDS.find { FreezeFrame.request(it.pid) == cmd }?.let { p -> append("${p.label} ${FreezeFrame.decode(p, r) ?: "sin dato"} ${p.unit}") }
                }
                append(" [").append(raw).append("]\n")
            }
        }
        event(if (diagLabel == "FIN") "DTC_END" else "DTC_START", text.trim())
        diagDone?.complete(Unit)
    }

    /** Fila periodica, o la propia de una marca ([mark], con su hora). El estado manual vigente va en todas. */
    private fun recordSample(now: Long, mark: Mark? = null) {
        val s = MonitorRepository.state.value
        val id = s.sessionId ?: return
        val t = s.telemetry
        val status = s.thermal
        recorder?.sample(
            SampleEntity(
                sessionId = id,
                timestamp = now,
                coolantC = if (!status.isStale) status.currentC else null,
                rpm = t.fresh(Metric.RPM, now),
                speedKmh = t.fresh(Metric.SPEED, now),
                engineLoadPct = t.fresh(Metric.ENGINE_LOAD, now),
                voltageV = null, // lo pone withElectrical, siempre con su fuente
                trendCPerMin = status.trendCPerMin,
                atfC = t.fresh(Metric.ATF_TEMP, now, 15_000),
                idleTotalSec = status.secondsIdleEngineOn,
                idleStreakSec = status.idleStreakSec,
                distanceKm = null, // v10: la del GPS (la pone withRoute); la de OBD va en distanceObdKm
                drivingContext = s.insight.context.name.takeIf { !status.isStale },
                engineRunning = t.fresh(Metric.RPM, now)?.let { it >= 300 },
                trend30 = s.insight.trend30.takeIf { !status.isStale },
                trend60 = s.insight.trend60.takeIf { !status.isStale },
                predicted60 = s.insight.prediction?.in60sC,
                thermalAnomaly = s.insight.idle.anomaly.takeIf { !status.isStale },
                thermalState = status.state.name,
                dataQuality = when {
                    status.lastValidAt == null -> "NO_DATA"
                    status.isStale -> "STALE"
                    else -> "GOOD"
                },
                ectAgeMs = status.lastValidAt?.let { now - it }?.takeIf { !status.isStale },
                iatC = t.fresh(Metric.INTAKE_TEMP, now, SLOW_PID_MAX_AGE_MS),
                mafGs = t.fresh(Metric.MAF, now, SLOW_PID_MAX_AGE_MS),
                mapKpa = t.fresh(Metric.MAP, now, SLOW_PID_MAX_AGE_MS),
                timingDeg = t.fresh(Metric.TIMING_ADVANCE, now, SLOW_PID_MAX_AGE_MS),
                stftPct = t.fresh(Metric.STFT1, now, SLOW_PID_MAX_AGE_MS),
                ltftPct = t.fresh(Metric.LTFT1, now, SLOW_PID_MAX_AGE_MS),
                runTimeS = t.fresh(Metric.RUN_TIME, now, SLOW_PID_MAX_AGE_MS),
                ambientC = t.fresh(Metric.AMBIENT_TEMP, now, SLOW_PID_MAX_AGE_MS),
                baroKpa = t.fresh(Metric.BARO, now, SLOW_PID_MAX_AGE_MS),
                oilC = t.fresh(Metric.OIL_TEMP, now, SLOW_PID_MAX_AGE_MS),
                distanceObdKm = trip.km,
                burstEventId = activeBurst?.event?.id?.toLong(),
            ).withElectrical(electrical.row(now)).withExperimental(s.experimental, now, correlation.activeId(now))
                .withRoute(s.route, mark).withSensors(s.sensors, now)
        )
    }

    private fun event(type: String, message: String, coolantC: Double? = null, at: Long = System.currentTimeMillis()) {
        val id = MonitorRepository.state.value.sessionId ?: return
        recorder?.event(id, at, type, message, coolantC)
    }

    private fun setPhase(p: ConnectionPhase, detail: String) {
        MonitorRepository.update { it.copy(phase = p, phaseDetail = detail, nextRetryAt = null) }
    }

    private fun describe(e: ElmError?): String = when (e) {
        ElmError.NO_DATA -> "NO DATA: la ECU no respondio (¿contacto apagado?)"
        ElmError.UNABLE_TO_CONNECT -> "UNABLE TO CONNECT: no se encontro protocolo (¿contacto apagado?)"
        ElmError.CAN_ERROR -> "CAN ERROR: problema en el bus CAN"
        ElmError.BUS_ERROR -> "Error de bus OBD"
        ElmError.STOPPED -> "STOPPED: comando interrumpido"
        ElmError.UNKNOWN_COMMAND -> "Comando no reconocido por el adaptador"
        ElmError.BUFFER_FULL -> "Buffer del adaptador lleno"
        ElmError.TIMEOUT -> "Sin respuesta del adaptador (timeout)"
        ElmError.GENERIC_ERROR -> "Error del adaptador"
        null -> ""
    }

    /** Muestra u oculta el overlay segun preferencia y permiso; si falta el permiso se informa. */
    private fun syncOverlay() {
        val running = MonitorRepository.state.value.running
        // Con la app al frente el overlay sobra y tapa la propia interfaz.
        val appVisible = MonitorRepository.state.value.appVisible
        // Con la app al frente: sumar ubicacion y microfono al servicio, y reabrir el GPS si el permiso llego despues.
        if (running && appVisible) {
            goForeground()
            sensors?.ensureGps()
        }
        if (settings.overlayEnabled && running && appVisible) {
            overlay.hide()
            MonitorRepository.update { it.copy(overlayVisible = false, overlayPermissionMissing = !Settings.canDrawOverlays(this)) }
        } else if (settings.overlayEnabled && running) {
            if (Settings.canDrawOverlays(this)) {
                overlay.show(settings)
                MonitorRepository.update { it.copy(overlayVisible = true, overlayPermissionMissing = false) }
            } else {
                overlay.hide()
                MonitorRepository.update { it.copy(overlayVisible = false, overlayPermissionMissing = true) }
            }
        } else {
            overlay.hide()
            MonitorRepository.update { it.copy(overlayVisible = false, overlayPermissionMissing = false) }
        }
    }

    /** [reason] != null: parada automatica, se registra en la sesion y se avisa con una notificacion. */
    private suspend fun stopMonitoring(stopService: Boolean = true, reason: String? = null) {
        MazdaLabRepository.update { it.suspend("monitoreo detenido") }
        // Foto final de DTC si la ECU sigue contestando (hasta 15 s; el sondeo sigue mientras tanto).
        if (client != null && MonitorRepository.state.value.ecuOnline && monitorJob?.isActive == true) {
            val done = CompletableDeferred<Unit>()
            diagDone = done
            queueDiag("FIN")
            withTimeoutOrNull(15_000) { done.await() }
            diagDone = null
            diagQueue.clear()
        }
        sensors?.stop()
        sensors = null
        acousticJob?.cancel()
        stopAlarm()
        monitorJob?.cancelAndJoin()
        tickerJob?.cancelAndJoin()
        monitorJob = null
        tickerJob = null
        offDetector = null
        persistCorrelations(System.currentTimeMillis(), all = true)
        if (reason != null) {
            event("AUTO_STOP", reason)
            getSystemService(NotificationManager::class.java).notify(Notifications.AUTO_STOP_ID, Notifications.autoStopped(this, reason))
        }
        val s = MonitorRepository.state.value
        val rec = recorder
        recorder = null
        if (rec != null && s.sessionId != null) {
            val km = s.sensors.gpsDistanceKm?.takeIf { it > 0 } ?: trip.km
            withContext(NonCancellable + Dispatchers.IO) { rec.finish(s.sessionId, System.currentTimeMillis(), engine.status, km) }
        }
        notifier.stopAll()
        overlay.hide()
        releaseWakeLock()
        MonitorRepository.update { MonitorState(dtc = it.dtc, appVisible = it.appVisible, autoStopReason = reason) }
        if (stopService) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java)
        // Solo mientras se monitoriza; se libera al detener. Tope de 12 h por seguridad.
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ThermoGuard:monitor").apply {
            setReferenceCounted(false)
            acquire(12 * 60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    override fun onDestroy() {
        voice.release()
        sensors?.stop()
        stopAlarm()
        notifier.stopAll()
        notifier.release()
        overlay.hide()
        releaseWakeLock()
        val s = MonitorRepository.state.value
        recorder?.let { rec ->
            s.sessionId?.let { id ->
                // Cierre rapido de la sesion si el sistema destruye el servicio.
                CoroutineScope(Dispatchers.IO).launch { rec.finish(id, System.currentTimeMillis(), engine.status, trip.km) }
            }
        }
        MonitorRepository.update { MonitorState(dtc = it.dtc, appVisible = it.appVisible) }
        scope.cancel()
        super.onDestroy()
    }

    /** Lo que la prueba guiada acumula para el veredicto. */
    private data class GuidedRecord(
        val startedAt: Long? = null,
        val acOnAt: Long? = null,
        val ectStartC: Double? = null,
        val maxDemand: Double? = null,
        val firstDemandAt: Long? = null,
        val firstUpStats: com.thermoguard.obd.core.burst.BurstStats? = null,
        val acousticPeakDb: Double? = null,
        val baselineCaptureStarted: Boolean = false,
        val activeCaptureStarted: Boolean = false,
        val samples: MutableList<StationarySample> = mutableListOf(),
    )

    companion object {
        const val ACTION_START_REAL = "com.thermoguard.obd.START_REAL"
        const val ACTION_START_SIM = "com.thermoguard.obd.START_SIM"
        const val ACTION_STOP = "com.thermoguard.obd.STOP"
        const val ACTION_ACK = "com.thermoguard.obd.ACK"
        const val ACTION_READ_DTC = "com.thermoguard.obd.READ_DTC"
        const val ACTION_SYNC_OVERLAY = "com.thermoguard.obd.SYNC_OVERLAY"
        /** Reintento manual (desde el laboratorio) de FAN_DUTY y AC_STATE en el sondeo del tablero. */
        const val ACTION_RETRY_EXPERIMENTAL = "com.thermoguard.obd.RETRY_EXPERIMENTAL"
        /** Tras la llegada: seguir grabando con motor apagado y contacto puesto hasta que el usuario cierre. */
        const val ACTION_KEEP_RECORDING = "com.thermoguard.obd.KEEP_RECORDING"
        const val ACTION_DISMISS_ARRIVAL = "com.thermoguard.obd.DISMISS_ARRIVAL"
        const val ACTION_MARK = "com.thermoguard.obd.MARK"
        const val ACTION_UNDO_MARK = "com.thermoguard.obd.UNDO_MARK"
        const val ACTION_GUIDED_START = "com.thermoguard.obd.GUIDED_START"
        const val ACTION_GUIDED_AC_ON = "com.thermoguard.obd.GUIDED_AC_ON"
        const val ACTION_GUIDED_CANCEL = "com.thermoguard.obd.GUIDED_CANCEL"
        const val ACTION_ACOUSTIC_CAPTURE = "com.thermoguard.obd.ACOUSTIC_CAPTURE"
        const val ACTION_CALIBRATE_PITCH = "com.thermoguard.obd.CALIBRATE_PITCH"
        const val EXTRA_MARK_TYPE = "mark_type"
        const val EXTRA_MARK_VALUE = "mark_value"
        const val EXTRA_MARK_NOTE = "mark_note"
        const val EXTRA_ADDRESS = "address"
        const val EXTRA_NAME = "name"
        const val EXTRA_SCENARIO = "scenario"
        private const val CHART_WINDOW_MS = 5 * 60 * 1000L
        private const val MAX_CONSECUTIVE_TIMEOUTS = 5
        /** Sin refrigerante valido durante este tiempo, la ECU entera se considera callada. */
        private const val ECU_SILENT_MS = 3000L
        private const val ENGINE_RUNNING_RPM = 300.0
        /** PIDs secundarios a 10 s (hasta 40 s si el adaptador se satura): una fila los usa mientras no pasen de esta edad. */
        private const val SLOW_PID_MAX_AGE_MS = 45_000L
        private val VOLTAGE_METRICS = setOf(Metric.ECU_VOLTAGE, Metric.ADAPTER_VOLTAGE)
        /** Comando de la rafaga y la metrica del sondeo que lo lee (mismo camino de decodificacion y validacion). */
        private val BURST_METRICS = mapOf(
            BurstPlan.FAN to Metric.FAN_DUTY, BurstPlan.GEN_FC to Metric.GEN_FC, BurstPlan.GEN_V to Metric.GEN_V,
            BurstPlan.ECU_V to Metric.ECU_VOLTAGE, BurstPlan.RPM to Metric.RPM, BurstPlan.LOAD to Metric.ENGINE_LOAD, BurstPlan.ECT to Metric.COOLANT,
        )
        private val BURST_COMMANDS = BURST_METRICS.entries.associate { (k, v) -> v to k }

        /** Carpeta de los archivos de la sesion (rafagas, acustica, prueba guiada). */
        fun sessionDir(context: Context, sessionId: Long) = File(context.filesDir, "route/session_$sessionId")

        fun startReal(context: Context, address: String, name: String?) =
            ContextCompat.startForegroundService(context, Intent(context, MonitoringService::class.java)
                .setAction(ACTION_START_REAL).putExtra(EXTRA_ADDRESS, address).putExtra(EXTRA_NAME, name))

        fun startSimulation(context: Context, scenario: SimScenario) =
            ContextCompat.startForegroundService(context, Intent(context, MonitoringService::class.java)
                .setAction(ACTION_START_SIM).putExtra(EXTRA_SCENARIO, scenario.name))

        /** Marca desde la pantalla completa; el hub llama directo a [mark] (vive en el servicio). */
        fun sendMark(context: Context, type: MarkType, value: String? = null, note: String? = null) {
            if (!MonitorRepository.state.value.running) return
            ContextCompat.startForegroundService(context, Intent(context, MonitoringService::class.java).setAction(ACTION_MARK)
                .putExtra(EXTRA_MARK_TYPE, type.csv).putExtra(EXTRA_MARK_VALUE, value).putExtra(EXTRA_MARK_NOTE, note))
        }

        /** Acciones sobre un servicio ya en marcha. No arrancan monitorizacion por si solas. */
        fun send(context: Context, action: String) {
            if (!MonitorRepository.state.value.running) return
            ContextCompat.startForegroundService(context, Intent(context, MonitoringService::class.java).setAction(action))
        }
    }
}
