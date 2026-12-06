package com.thermoguard.obd.core.electrical

import com.thermoguard.obd.core.thermal.DrivingContext
import java.util.Locale
import kotlin.math.abs

/** Fuente del voltaje. Son sensores distintos: nunca se mezclan sin decir cual es. */
enum class VoltageSource(val csv: String, val label: String) {
    ECU("ECU_0142", "ECU 0142"),
    ATRV("ATRV", "adaptador ATRV"),
}

enum class EngineState(val label: String) {
    OFF("Motor apagado"),
    /** Arrancador girando o motor recien encendido: la caida de voltaje es normal. */
    CRANKING("Arranque"),
    RUNNING("Motor encendido"),
    UNKNOWN("Sin datos de motor"),
}

enum class ElectricalCategory(val label: String) {
    SUSPECTED_ANOMALY("Anomalía eléctrica sospechada"),
    SENSOR_DISCREPANCY("Discrepancia entre sensores"),
    COMMUNICATION_ERROR("Error de comunicación"),
}

enum class ElectricalSeverity { INFO, ADVISORY, WARNING, CRITICAL }

/**
 * Estado de una fila del CSV (`voltage_flag`). El orden es la prioridad: si hay varias condiciones
 * a la vez (una por fuente, la discrepancia y la comunicacion), la fila muestra la primera.
 */
enum class ElectricalFlag(val label: String) {
    OVERVOLTAGE_CRITICAL("Sobretensión confirmada y repetida"),
    OVERVOLTAGE("Sobretensión confirmada por ambas fuentes"),
    LOW_VOLTAGE("Voltaje bajo sostenido"),
    OVERVOLTAGE_UNCORROBORATED("Sobretensión no corroborada"),
    HIGH_INTERMITTENT("Picos altos repetidos"),
    HIGH_ISOLATED("Pico alto aislado, sin confirmar"),
    IDLE_VOLTAGE_DROP("Caída de voltaje en ralentí"),
    SENSOR_DISCREPANCY("Fuentes en desacuerdo"),
    SENSOR_OFFSET("Desfase sistemático ATRV/ECU"),
    LOW_ISOLATED("Lectura baja aislada"),
    COMM_ERROR("Error de comunicación"),
    OK("Normal"),
    NO_DATA("Sin lectura reciente"),
}

enum class ElectricalEventType(val category: ElectricalCategory, val flag: ElectricalFlag, val label: String) {
    HIGH_VOLTAGE_ISOLATED(ElectricalCategory.SUSPECTED_ANOMALY, ElectricalFlag.HIGH_ISOLATED, "Lectura sobre el umbral, sin confirmar"),
    HIGH_VOLTAGE_INTERMITTENT(ElectricalCategory.SUSPECTED_ANOMALY, ElectricalFlag.HIGH_INTERMITTENT, "Picos altos repetidos"),
    OVERVOLTAGE_CONFIRMED(ElectricalCategory.SUSPECTED_ANOMALY, ElectricalFlag.OVERVOLTAGE, "Sobretensión confirmada por ambas fuentes"),
    OVERVOLTAGE_CRITICAL(ElectricalCategory.SUSPECTED_ANOMALY, ElectricalFlag.OVERVOLTAGE_CRITICAL, "Sobretensión confirmada y repetida"),
    OVERVOLTAGE_UNCORROBORATED(ElectricalCategory.SUSPECTED_ANOMALY, ElectricalFlag.OVERVOLTAGE_UNCORROBORATED, "Sobretensión no corroborada"),
    LOW_VOLTAGE_SUSTAINED(ElectricalCategory.SUSPECTED_ANOMALY, ElectricalFlag.LOW_VOLTAGE, "Voltaje bajo sostenido"),
    /** Observacion, no anomalia: la causa (ventilador, A/C, otra carga) no se puede leer. */
    IDLE_VOLTAGE_DROP(ElectricalCategory.SUSPECTED_ANOMALY, ElectricalFlag.IDLE_VOLTAGE_DROP, "Caída de voltaje en ralentí"),
    SENSOR_DISCREPANCY(ElectricalCategory.SENSOR_DISCREPANCY, ElectricalFlag.SENSOR_DISCREPANCY, "Discrepancia entre ECU y ATRV"),
    SYSTEMATIC_OFFSET(ElectricalCategory.SENSOR_DISCREPANCY, ElectricalFlag.SENSOR_OFFSET, "Desfase sistemático entre ATRV y ECU"),
    COMMUNICATION_ERROR(ElectricalCategory.COMMUNICATION_ERROR, ElectricalFlag.COMM_ERROR, "Lecturas de voltaje fallidas"),
}

/** Umbrales preventivos, no especificaciones de Mazda. Valores iniciales configurables, como ThermalIntelConfig. */
data class ElectricalConfig(
    /** Una lectura por encima alerta (aviso preventivo, sin confirmar). */
    val warnAboveV: Double = 15.0,
    /** Lecturas independientes seguidas desde este valor escalan a critico. */
    val escalateFromV: Double = 15.5,
    /** Lecturas independientes seguidas sobre [warnAboveV] para confirmar la sobretension. */
    val confirmReadings: Int = 2,
    val escalateReadings: Int = 3,
    /** Con el motor encendido el alternador deberia dar mas de esto. */
    val lowRunningV: Double = 12.5,
    /** Con el motor apagado: bateria baja. */
    val lowOffV: Double = 11.5,
    val maxDiscrepancyV: Double = 0.5,
    /** Pares independientes seguidos con diferencia mayor a [maxDiscrepancyV]. */
    val discrepancyPairs: Int = 3,
    /** Dos lecturas de fuentes distintas se comparan solo si las separa a lo sumo esto. */
    val pairWindowMs: Long = 3_000,
    val intermittentSpikes: Int = 3,
    val intermittentWindowMs: Long = 10 * 60_000L,
    /** Fallos seguidos de una fuente para registrar un error de comunicacion. */
    val commErrorStreak: Int = 3,
    val runningRpm: Double = 300.0,
    /** Tras arrancar, el alternador tarda en estabilizar: la caida no cuenta como anomalia. */
    val crankSettleMs: Long = 10_000,
    /** Mas viejo que esto, el valor no se usa en la fila del CSV. */
    val staleMs: Long = 15_000,
    /** Pares independientes ATRV/ECU para reconocer un desfase sistematico (5 s por par). */
    val offsetMinPairs: Int = 6,
    val offsetWindowPairs: Int = 20,
    /** Dispersion maxima (MAD) de las diferencias para llamarlas desfase estable y no ruido. */
    val offsetMaxMadV: Double = 0.15,
    /** Una lectura ATRV "sigue a la ECU" si se aparta de ECU + desfase a lo sumo esto. */
    val offsetToleranceV: Double = 0.4,
    /** Ralenti: motor encendido, detenido o avanzando a paso de trafico (hasta esta velocidad). */
    val idleMaxKmh: Double = 5.0,
    /** Caida respecto de la mediana reciente en ralenti. */
    val idleDropV: Double = 0.3,
    val idleBaselineMs: Long = 90_000,
    val idleBaselineReadings: Int = 4,
)

/** Una adquisicion independiente: cada consulta al ELM327 produce una sola, con su id. */
data class VoltageReading(
    val sampleId: Long,
    val source: VoltageSource,
    /** Respuesta original del adaptador (sin saltos de linea). */
    val raw: String,
    /** null = error de comunicacion o respuesta invalida; nunca se inventa. */
    val valueV: Double?,
    val acquiredAt: Long,
    val error: String? = null,
)

/** Contexto del vehiculo al momento de la lectura (null = sin dato fresco). */
data class VehicleSnapshot(
    val rpm: Double? = null,
    val speedKmh: Double? = null,
    val coolantC: Double? = null,
    val drivingContext: DrivingContext? = null,
)

/** Evento inmutable: el mismo objeto va a Room, a la alerta y su id a las filas del CSV. */
data class ElectricalEvent(
    val id: Long,
    val at: Long,
    val type: ElectricalEventType,
    val severity: ElectricalSeverity,
    val source: VoltageSource?,
    val sampleId: Long?,
    val raw: String?,
    val valueV: Double?,
    /** Lectura de la otra fuente mas cercana en el tiempo (dentro de pairWindowMs). */
    val otherV: Double?,
    /** ECU menos ATRV. */
    val deltaV: Double?,
    val engineState: EngineState,
    val vehicle: VehicleSnapshot,
    /** Lecturas independientes que sustentan el evento. */
    val independentCount: Int,
    val message: String,
) {
    val category get() = type.category
}

/** Columnas electricas de una fila del CSV en el instante [at]. */
data class ElectricalRow(
    val atrvRaw: String?,
    val atrvV: Double?,
    val atrvAt: Long?,
    val ecuV: Double?,
    val ecuAt: Long?,
    val deltaV: Double?,
    /** Valor de `voltage_v`: ECU si esta fresca, si no ATRV; [source] dice cual. */
    val voltageV: Double?,
    val source: VoltageSource?,
    val ageMs: Long?,
    val sampleId: Long?,
    val flag: ElectricalFlag,
    val eventId: Long?,
)

data class ElectricalUpdate(val reading: VoltageReading, val events: List<ElectricalEvent>)

/**
 * Valida, compara y clasifica el voltaje de ambas fuentes. Determinista y sin Android: cada lectura
 * del ELM327 entra una sola vez por [onReading]; las filas del CSV (cada 2 s) solo la consultan con
 * [row], asi una lectura repetida en varias filas nunca cuenta dos veces.
 */
class ElectricalMonitoringEngine(val config: ElectricalConfig = ElectricalConfig()) {

    private class SourceState {
        var last: VoltageReading? = null
        var lastValid: VoltageReading? = null
        var high = 0
        var escalate = 0
        var low = 0
        var commErrors = 0
        val spikes = ArrayDeque<Long>()
        val idle = ArrayDeque<Pair<Long, Double>>()
        var drop = 0
        var flag = ElectricalFlag.NO_DATA
    }

    private val sources = VoltageSource.entries.associateWith { SourceState() }
    private var nextSampleId = 1L
    private var nextEventId = 1L
    private var discrepancyStreak = 0
    private var lastPair: Pair<Long, Long>? = null
    private var lastDelta: Double? = null
    /** ATRV menos ECU de los ultimos pares independientes. */
    private val pairDeltas = ArrayDeque<Double>()
    private var reportedOffset: Double? = null
    private val idleDrops = ArrayDeque<ElectricalEvent>()

    /**
     * Desfase sistematico ATRV menos ECU, o null si no hay uno estable. Solo clasifica: ningun valor se
     * corrige con el, porque sin un multimetro no se sabe cual de las dos fuentes esta bien.
     */
    var offset: Double? = null
        private set

    private var runningSince: Long? = null
    private var seenOff = false
    var engineState = EngineState.UNKNOWN
        private set

    /** Alerta vigente: el ultimo evento cuya condicion sigue activa. */
    var alert: ElectricalEvent? = null
        private set

    fun last(source: VoltageSource): VoltageReading? = sources.getValue(source).last

    /** Estado del motor con RPM; sin RPM, el contexto de ThermalIntelligence decide si esta apagado. */
    fun updateEngine(rpm: Double?, context: DrivingContext?, t: Long): EngineState {
        engineState = when {
            rpm == null -> if (context == DrivingContext.ENGINE_OFF) off() else EngineState.UNKNOWN
            rpm <= 0.0 -> off()
            rpm < config.runningRpm -> if (seenOff || engineState == EngineState.CRANKING) EngineState.CRANKING else off()
            else -> {
                // Sin haberlo visto apagado (se conecto con el motor en marcha) no hubo arranque que esperar.
                if (runningSince == null) runningSince = if (seenOff || engineState == EngineState.CRANKING) t else t - config.crankSettleMs
                if (t - runningSince!! < config.crankSettleMs) EngineState.CRANKING else EngineState.RUNNING
            }
        }
        return engineState
    }

    private fun off(): EngineState { seenOff = true; runningSince = null; return EngineState.OFF }

    fun onReading(
        source: VoltageSource,
        raw: String,
        valueV: Double?,
        acquiredAt: Long,
        vehicle: VehicleSnapshot = VehicleSnapshot(),
        error: String? = null,
    ): ElectricalUpdate {
        updateEngine(vehicle.rpm, vehicle.drivingContext, acquiredAt)
        val r = VoltageReading(nextSampleId++, source, raw.replace(Regex("[\\r\\n]+"), " ").trim(), valueV, acquiredAt, error)
        val s = sources.getValue(source)
        s.last = r
        val events = mutableListOf<ElectricalEvent>()
        val other = sources.getValue(otherOf(source)).lastValid?.takeIf { abs(it.acquiredAt - acquiredAt) <= config.pairWindowMs }
        fun emit(type: ElectricalEventType, severity: ElectricalSeverity, count: Int, message: String) {
            val delta = other?.valueV?.let { o -> r.valueV?.let { v -> if (source == VoltageSource.ECU) v - o else o - v } }
            events += ElectricalEvent(nextEventId++, acquiredAt, type, severity, source, r.sampleId, r.raw, r.valueV, other?.valueV,
                delta, engineState, vehicle, count, message)
        }

        if (valueV == null) {
            // Un fallo no es evidencia de anomalia: no cuenta ni reinicia las lecturas seguidas.
            s.commErrors++
            if (s.commErrors >= config.commErrorStreak) s.flag = ElectricalFlag.COMM_ERROR
            if (s.commErrors == config.commErrorStreak) {
                emit(ElectricalEventType.COMMUNICATION_ERROR, ElectricalSeverity.INFO, s.commErrors,
                    "${s.commErrors} lecturas seguidas de ${source.label} fallidas (${error ?: "respuesta inválida"}): " +
                        "error de comunicación, no anomalía eléctrica. Última respuesta: \"${r.raw}\"")
            }
        } else {
            s.commErrors = 0
            s.lastValid = r
            // Primero el par: si con esta lectura se reconoce el desfase, ya la clasifica.
            compare(source, r, other, ::emit)
            classify(s, r, other, ::emit)
            idleDrop(s, r, vehicle, ::emit)
        }

        events.filter { it.type == ElectricalEventType.IDLE_VOLTAGE_DROP }.forEach {
            idleDrops.addLast(it)
            if (idleDrops.size > 100) idleDrops.removeFirst()
        }
        val flags = currentFlags()
        alert?.let { if (it.type.flag !in flags) alert = null }
        events.filter { it.severity >= ElectricalSeverity.ADVISORY }.forEach { e ->
            if (alert.let { it == null || e.severity >= it.severity }) alert = e
        }
        return ElectricalUpdate(r, events)
    }

    private fun classify(
        s: SourceState,
        r: VoltageReading,
        other: VoltageReading?,
        emit: (ElectricalEventType, ElectricalSeverity, Int, String) -> Unit,
    ) {
        val v = r.valueV!!
        val t = r.acquiredAt
        val isAtrv = r.source == VoltageSource.ATRV
        val ecuV = if (isAtrv) other?.valueV else v
        val atrvV = if (isAtrv) v else other?.valueV
        val off = offset
        // Si falto la lectura de la ECU de este ciclo, el ATRV se compara con la ultima vigente.
        val ecuRef = ecuV ?: if (isAtrv) sources.getValue(VoltageSource.ECU).lastValid?.takeIf { t - it.acquiredAt <= config.staleMs }?.valueV else null
        // El ATRV se mueve junto con la ECU, con el desfase ya conocido: mide lo mismo que ella.
        val tracksOffset = off != null && ecuRef != null && atrvV != null && abs((atrvV - ecuRef) - off) <= config.offsetToleranceV
        while (s.spikes.isNotEmpty() && t - s.spikes.first() > config.intermittentWindowMs) s.spikes.removeFirst()
        if (isAtrv && tracksOffset && ecuRef!! <= config.warnAboveV) {
            // La ECU (fuente prioritaria) decide si hay sobretension o caida; el ATRV no suma lecturas propias.
            s.high = 0; s.escalate = 0; s.low = 0
            s.flag = ElectricalFlag.SENSOR_OFFSET
            return
        }
        // Con desfase conocido, el ATRV es alto solo si lo es aun descontando su desfase habitual. Es solo para
        // clasificar: el valor registrado no se corrige (eso exige validar con multimetro).
        val high = v > config.warnAboveV && (!isAtrv || off == null || v - off > config.warnAboveV)
        val lowLimit = when (engineState) {
            EngineState.RUNNING -> config.lowRunningV
            EngineState.CRANKING -> null
            else -> config.lowOffV
        }
        val low = lowLimit != null && v < lowLimit
        s.high = if (high) s.high + 1 else 0
        s.escalate = if (v >= config.escalateFromV) s.escalate + 1 else 0
        s.low = if (low) s.low + 1 else 0
        val ctx = context(r, other)
        // Corroborada: la otra fuente, en el mismo instante, tambien la ve. Con desfase conocido, el ATRV
        // corrobora a la ECU solo si subio con ella, no por marcar alto de por si.
        val corroborated = high && if (isAtrv) (if (off != null) tracksOffset else true) && (ecuV ?: 0.0) > config.warnAboveV
            else atrvV != null && (if (off != null) tracksOffset else atrvV > config.warnAboveV)
        val ecuEscalate = sources.getValue(VoltageSource.ECU).escalate
        val critical = corroborated && (ecuEscalate >= config.escalateReadings || (off == null && s.escalate >= config.escalateReadings))
        val previous = s.flag
        s.flag = when {
            critical -> ElectricalFlag.OVERVOLTAGE_CRITICAL
            corroborated -> ElectricalFlag.OVERVOLTAGE
            high && s.high >= config.confirmReadings -> ElectricalFlag.OVERVOLTAGE_UNCORROBORATED
            high -> { s.spikes.addLast(t); if (s.spikes.size >= config.intermittentSpikes) ElectricalFlag.HIGH_INTERMITTENT else ElectricalFlag.HIGH_ISOLATED }
            s.low >= config.confirmReadings -> ElectricalFlag.LOW_VOLTAGE
            low -> ElectricalFlag.LOW_ISOLATED
            s.spikes.size >= config.intermittentSpikes -> ElectricalFlag.HIGH_INTERMITTENT
            else -> ElectricalFlag.OK
        }
        val value = fmt(v) + " (${r.source.label}, muestra #${r.sampleId})"
        when (s.flag) {
            ElectricalFlag.OVERVOLTAGE_CRITICAL -> if (previous != s.flag) emit(ElectricalEventType.OVERVOLTAGE_CRITICAL, ElectricalSeverity.CRITICAL,
                maxOf(s.escalate, ecuEscalate),
                "Ambas fuentes sobre ${fmt(config.warnAboveV)} y lecturas independientes seguidas de ${fmt(config.escalateFromV)} o más: $value. " +
                    "Posible sobretensión real del sistema de carga.$ctx")
            ElectricalFlag.OVERVOLTAGE -> if (previous != s.flag && previous != ElectricalFlag.OVERVOLTAGE_CRITICAL) emit(
                ElectricalEventType.OVERVOLTAGE_CONFIRMED, ElectricalSeverity.WARNING, 2,
                "ECU y ATRV sobre ${fmt(config.warnAboveV)} a la vez: $value.$ctx")
            ElectricalFlag.OVERVOLTAGE_UNCORROBORATED -> if (previous != s.flag) {
                val otherSrc = otherOf(r.source)
                val ecuAvailable = sources.getValue(VoltageSource.ECU).lastValid?.let { t - it.acquiredAt <= config.staleMs } == true
                // La ECU es la fuente prioritaria: su lectura alta pesa mas que la del adaptador.
                val severity = if (r.source == VoltageSource.ECU || !ecuAvailable) ElectricalSeverity.WARNING else ElectricalSeverity.ADVISORY
                emit(ElectricalEventType.OVERVOLTAGE_UNCORROBORATED, severity, s.high,
                    "${s.high} lecturas independientes seguidas sobre ${fmt(config.warnAboveV)}: $value. " +
                        (if (other?.valueV != null) "${otherSrc.label} no lo confirma." else "Sin lectura de ${otherSrc.label} para contrastar.") +
                        "$ctx Verifique con un multímetro en la batería.")
            }
            ElectricalFlag.HIGH_INTERMITTENT, ElectricalFlag.HIGH_ISOLATED -> if (high) {
                // Cada pico se conserva como evidencia y alerta; el patron repetido se registra una vez.
                emit(ElectricalEventType.HIGH_VOLTAGE_ISOLATED, ElectricalSeverity.ADVISORY, 1,
                    "Lectura sobre ${fmt(config.warnAboveV)}: $value, sin confirmar por la lectura siguiente.$ctx")
                if (s.flag == ElectricalFlag.HIGH_INTERMITTENT && previous != ElectricalFlag.HIGH_INTERMITTENT) emit(
                    ElectricalEventType.HIGH_VOLTAGE_INTERMITTENT, ElectricalSeverity.ADVISORY, s.spikes.size,
                    "${s.spikes.size} picos aislados de ${r.source.label} en ${config.intermittentWindowMs / 60_000} min. Puede ser una falla " +
                        "intermitente del regulador o un módulo que contesta con otra escala: se conservan todos como evidencia.")
            }
            ElectricalFlag.LOW_VOLTAGE -> if (previous != s.flag) emit(ElectricalEventType.LOW_VOLTAGE_SUSTAINED,
                if (engineState == EngineState.RUNNING) ElectricalSeverity.WARNING else ElectricalSeverity.ADVISORY, s.low,
                "${s.low} lecturas independientes seguidas bajo ${fmt(lowLimit!!)} con ${engineState.label.lowercase()}: $value.$ctx " +
                    "No se atribuye al electroventilador: su orden de la PCM, si se lee, es experimental y sin validar.")
            else -> {}
        }
    }

    /**
     * Caida en ralenti de la fuente prioritaria (ECU; ATRV solo sin ECU) respecto de su mediana reciente.
     * Es una observacion para correlacionar con las recuperaciones termicas, no una anomalia ni una causa.
     */
    private fun idleDrop(
        s: SourceState,
        r: VoltageReading,
        vehicle: VehicleSnapshot,
        emit: (ElectricalEventType, ElectricalSeverity, Int, String) -> Unit,
    ) {
        val t = r.acquiredAt
        val v = r.valueV!!
        val primary = r.source == VoltageSource.ECU ||
            sources.getValue(VoltageSource.ECU).lastValid?.let { t - it.acquiredAt <= config.staleMs } != true
        val idle = engineState == EngineState.RUNNING && (vehicle.speedKmh ?: Double.MAX_VALUE) <= config.idleMaxKmh
        // Moverse un momento no borra la base: las lecturas viejas salen solas por la ventana de tiempo.
        if (!primary || !idle) { s.drop = 0; return }
        while (s.idle.isNotEmpty() && t - s.idle.first().first > config.idleBaselineMs) s.idle.removeFirst()
        val base = s.idle.takeIf { it.size >= config.idleBaselineReadings }?.let { q -> median(q.map { it.second }) }
        s.idle.addLast(t to v)
        s.drop = if (base != null && v <= base - config.idleDropV) s.drop + 1 else 0
        if (s.drop >= config.confirmReadings && s.flag == ElectricalFlag.OK) s.flag = ElectricalFlag.IDLE_VOLTAGE_DROP
        if (s.drop == config.confirmReadings) {
            lastIdleBaselineV = base
            emit(ElectricalEventType.IDLE_VOLTAGE_DROP, ElectricalSeverity.INFO, s.drop,
                "Caída de ${fmt(base!! - v)} en ralentí: ${fmt(v)} (${r.source.label}, muestra #${r.sampleId}) frente a ${fmt(base)} " +
                    "de mediana en los últimos ${config.idleBaselineMs / 1000} s. Puede ser el electroventilador, el aire acondicionado " +
                    "u otra carga: no se atribuye a ninguno.")
        }
    }

    /** Mediana en ralenti que uso la ultima IDLE_VOLTAGE_DROP (la linea base para saber cuando se recupera). */
    var lastIdleBaselineV: Double? = null
        private set

    /** Caidas de voltaje en ralenti registradas entre [from] y [to], para cruzarlas con las recuperaciones termicas. */
    fun idleDropsBetween(from: Long, to: Long): List<ElectricalEvent> = idleDrops.filter { it.at in from..to }

    private fun compare(
        source: VoltageSource,
        r: VoltageReading,
        other: VoltageReading?,
        emit: (ElectricalEventType, ElectricalSeverity, Int, String) -> Unit,
    ) {
        if (other?.valueV == null) return
        val ecu = if (source == VoltageSource.ECU) r else other
        val atrv = if (source == VoltageSource.ECU) other else r
        val prev = lastPair
        // Solo pares de dos muestras nuevas: una lectura reutilizada no se compara dos veces.
        if (prev != null && (ecu.sampleId <= prev.first || atrv.sampleId <= prev.second)) return
        lastPair = ecu.sampleId to atrv.sampleId
        val delta = ecu.valueV!! - atrv.valueV!!
        lastDelta = delta
        pairDeltas.addLast(-delta)
        while (pairDeltas.size > config.offsetWindowPairs) pairDeltas.removeFirst()
        if (pairDeltas.size >= config.offsetMinPairs) {
            val m = median(pairDeltas)
            val prevOff = offset
            offset = when {
                abs(m) > config.maxDiscrepancyV && median(pairDeltas.map { abs(it - m) }) <= config.offsetMaxMadV -> m
                // El ruido de la marcha minima sube la dispersion: el desfase ya establecido se conserva
                // mientras la mediana no se aparte de el.
                prevOff != null && abs(m - prevOff) <= config.offsetToleranceV -> prevOff
                else -> null
            }
        }
        val off = offset
        if (off != null && reportedOffset.let { it == null || abs(it - off) > config.offsetToleranceV }) {
            reportedOffset = off
            discrepancyStreak = 0
            emit(ElectricalEventType.SYSTEMATIC_OFFSET, ElectricalSeverity.INFO, pairDeltas.size,
                "El ATRV marca ${signed(off)} respecto de la ECU de forma estable (mediana de ${pairDeltas.size} pares independientes, " +
                    "dispersión ${fmt(median(pairDeltas.map { abs(it - off) }))}). Mientras siga así, la ECU 0142 decide las alertas de " +
                    "sobretensión y caída. No se corrige ningún valor: verifique con un multímetro en la batería cuál de las dos fuentes acierta.")
        }
        // Con desfase conocido, solo cuenta como discrepancia apartarse de el.
        val disagrees = if (off != null) abs(-delta - off) > config.offsetToleranceV else abs(delta) > config.maxDiscrepancyV
        discrepancyStreak = if (disagrees) discrepancyStreak + 1 else 0
        if (discrepancyStreak == config.discrepancyPairs) {
            emit(ElectricalEventType.SENSOR_DISCREPANCY, ElectricalSeverity.ADVISORY, discrepancyStreak,
                "$discrepancyStreak pares independientes con ECU y ATRV separados más de " +
                    (if (off != null) "${fmt(config.offsetToleranceV)} de su desfase habitual (${signed(off)})" else fmt(config.maxDiscrepancyV)) + ": " +
                    "ECU ${fmt(ecu.valueV)} (#${ecu.sampleId}), ATRV ${fmt(atrv.valueV)} (#${atrv.sampleId}), diferencia ${fmt(delta)}. " +
                    "Discrepancia entre sensores, no prueba de falla eléctrica.")
        }
    }

    private fun currentFlags(): Set<ElectricalFlag> = buildSet {
        sources.values.forEach { add(it.flag) }
        if (discrepancyStreak >= config.discrepancyPairs) add(ElectricalFlag.SENSOR_DISCREPANCY)
    }

    /** Columnas electricas de la fila del CSV en [now]. Lo viejo o ausente queda vacio. */
    fun row(now: Long): ElectricalRow {
        fun fresh(src: VoltageSource) = sources.getValue(src).last?.takeIf { now - it.acquiredAt <= config.staleMs }
        val atrv = fresh(VoltageSource.ATRV)
        val ecu = fresh(VoltageSource.ECU)
        val primary = ecu?.takeIf { it.valueV != null } ?: atrv?.takeIf { it.valueV != null }
        val delta = if (ecu?.valueV != null && atrv?.valueV != null && abs(ecu.acquiredAt - atrv.acquiredAt) <= config.pairWindowMs) ecu.valueV - atrv.valueV else null
        val flags = VoltageSource.entries.filter { fresh(it) != null }.map { sources.getValue(it).flag }.toMutableSet()
        if (delta != null && discrepancyStreak >= config.discrepancyPairs) flags += ElectricalFlag.SENSOR_DISCREPANCY
        return ElectricalRow(
            atrvRaw = atrv?.raw, atrvV = atrv?.valueV, atrvAt = atrv?.acquiredAt,
            ecuV = ecu?.valueV, ecuAt = ecu?.acquiredAt, deltaV = delta,
            voltageV = primary?.valueV, source = primary?.source, ageMs = primary?.let { now - it.acquiredAt }, sampleId = primary?.sampleId,
            flag = flags.minOrNull() ?: ElectricalFlag.NO_DATA,
            eventId = alert?.id,
        )
    }

    private fun context(r: VoltageReading, other: VoltageReading?): String = buildString {
        append(" ").append(engineState.label)
        if (engineState == EngineState.OFF && (r.valueV ?: 0.0) > config.warnAboveV) append(" (sin alternador girando: revisar también la medición)")
        other?.valueV?.let { append(", ${otherOf(r.source).label} ${fmt(it)} (#${other.sampleId})") }
    }

    companion object {
        fun otherOf(s: VoltageSource) = if (s == VoltageSource.ECU) VoltageSource.ATRV else VoltageSource.ECU
        fun fmt(v: Double) = String.format(Locale("es", "CO"), "%.2f V", v)
        fun signed(v: Double) = String.format(Locale("es", "CO"), "%+.2f V", v)
        private fun median(v: List<Double>) = v.sorted().let { if (it.size % 2 == 1) it[it.size / 2] else (it[it.size / 2 - 1] + it[it.size / 2]) / 2 }
    }
}
