package com.thermoguard.obd.core.obd.lab

import com.thermoguard.obd.core.obd.ElmResponse
import com.thermoguard.obd.core.obd.RawExchange

enum class LabMode(val label: String) {
    IDLE("En espera"),
    IDENTIFYING("Identificando la ECU"),
    DISCOVERING("Validando candidatos"),
    LIVE("Monitoreo en vivo"),
}

/** Pasos de identificacion. Los de [withHeaders] van por la consulta experimental (ATH1 y restauracion). */
enum class IdStep(val label: String, val command: String, val withHeaders: Boolean) {
    ATI("Adaptador (ATI)", "ATI", false),
    ATDP("Protocolo (ATDP)", "ATDP", false),
    ATDPN("Protocolo, número (ATDPN)", "ATDPN", false),
    ADDRESSING("Direccionamiento CAN (ATH1 + 0100)", "0100", true),
    CALID("Calibración (0904)", "0904", true),
    CVN("CVN (0906)", "0906", true),
    ECU_NAME("Nombre de la ECU (090A)", "090A", true),
}

sealed interface LabTask {
    data class Identify(val step: IdStep) : LabTask
    data class Query(val key: String) : LabTask
}

/** Datos del sondeo normal en el momento de cada consulta o marcador. Null = no habia dato fresco. */
data class BaseSample(
    val coolantC: Double? = null,
    val rpm: Double? = null,
    val speedKmh: Double? = null,
    val loadPct: Double? = null,
    val ecuV: Double? = null,
    val atrvV: Double? = null,
)

/** Contexto del cliente ELM al identificar: protocolo, PIDs soportados y cabecera donde ya respondio el ATF. */
data class IdContext(val is11BitCan: Boolean, val is29BitCan: Boolean, val supportedPids: Set<Int>?, val atfHeader: String?)

data class IdEntry(val step: IdStep, val at: Long, val raw: String, val decoded: String, val ok: Boolean)

data class Identification(
    val entries: List<IdEntry> = emptyList(),
    val adapter: String? = null,
    val protocol: String? = null,
    val protocolNumber: String? = null,
    /** IDs CAN que contestaron 0100 con ATH1 (7E8, 7E9...). */
    val responders: List<String> = emptyList(),
    val calibration: Map<String, String> = emptyMap(),
    val cvn: Map<String, String> = emptyMap(),
    val ecuName: Map<String, String> = emptyMap(),
    val is11BitCan: Boolean = false,
    val is29BitCan: Boolean = false,
    val supportedPids: Set<Int>? = null,
    val atfHeader: String? = null,
) {
    val addressingDone get() = entries.any { it.step == IdStep.ADDRESSING }

    /** Cabeceras fisicas solo en CAN de 11 bits y solo hacia un modulo que se vio responder. */
    fun verified(ecu: LabEcu) = is11BitCan && (ecu.responseHeader in responders || (ecu == LabEcu.TCM && atfHeader == "7E1"))
}

/** Una fila de evidencia por intercambio. [raw] es la respuesta original completa hasta el prompt. */
data class EvidenceRow(
    val at: Long,
    val key: String,
    val command: String,
    val requestHeader: String?,
    val responseHeader: String?,
    val raw: String,
    val payloadHex: String?,
    val status: ValidationStatus?,
    val detail: String,
    val values: Map<String, Double?>,
    val base: BaseSample,
    val attempt: Int = 1,
)

data class CandidateState(val result: LabResult, val at: Long, val raw: String, val receptions: List<Long> = emptyList()) {
    /** Lecturas positivas por segundo en las ultimas recepciones; null con menos de dos. */
    val frequencyHz: Double? get() =
        if (receptions.size < 2) null else (receptions.size - 1) * 1000.0 / (receptions.last() - receptions.first()).coerceAtLeast(1)
}

enum class MarkerType(val label: String) {
    FAN_ON("Electroventilador encendido (observado)"),
    FAN_OFF("Electroventilador apagado (observado)"),
    AC_ON("A/C encendido"),
    AC_OFF("A/C apagado"),
    MULTIMETER("Medición de multímetro"),
    MECHANIC_NOTE("Observación del mecánico"),
}

/** Marcador manual. [candidates]: ultimo valor de cada senal experimental ("PCM_03B9.FAN_DUTY") de los 10 s previos. */
data class LabMarker(
    val at: Long,
    val type: MarkerType,
    val value: Double?,
    val text: String?,
    val base: BaseSample,
    val candidates: Map<String, Double>,
)

data class ManualValidation(val note: String, val at: Long)

/** Punto del monitoreo en vivo; [values] por "candidato.senal" (TFT existe en el TCM y en la PCM). */
data class LabPoint(val t: Long, val base: BaseSample, val values: Map<String, Double>)

/**
 * Estado del laboratorio, inmutable. La UI y el servicio lo cambian con estas funciones puras dentro de
 * MutableStateFlow.update. El servicio pide una tarea con [take] solo despues de leer el refrigerante.
 */
data class LabState(
    val mode: LabMode = LabMode.IDLE,
    val message: String? = null,
    val identification: Identification? = null,
    val pending: List<LabTask> = emptyList(),
    val total: Int = 0,
    val done: Int = 0,
    val live: Set<String> = emptySet(),
    val liveCursor: Int = 0,
    val lastTaskAt: Long = 0,
    val candidates: Map<String, CandidateState> = emptyMap(),
    val evidence: List<EvidenceRow> = emptyList(),
    val markers: List<LabMarker> = emptyList(),
    val validations: Map<String, ManualValidation> = emptyMap(),
    val points: List<LabPoint> = emptyList(),
) {
    val active get() = mode != LabMode.IDLE
    val positives get() = candidates.count { it.value.result.status.responded }

    /** VEHICLE_VALIDATED solo existe si el usuario lo marco; lo demas es la ultima respuesta. */
    fun status(key: String): ValidationStatus =
        if (key in validations) ValidationStatus.VEHICLE_VALIDATED else candidates[key]?.result?.status ?: ValidationStatus.NOT_TESTED

    fun requestIdentify(block: String?): LabState =
        if (block != null) copy(message = block)
        else copy(mode = LabMode.IDENTIFYING, message = null, identification = null,
            pending = IdStep.entries.map { LabTask.Identify(it) }, total = IdStep.entries.size, done = 0)

    /** Identifica primero si hace falta: el direccionamiento real decide a que cabeceras se pregunta. */
    fun requestDiscovery(block: String?): LabState {
        if (block != null) return copy(message = block)
        val ids = if (identification?.addressingDone == true) emptyList() else IdStep.entries.map { LabTask.Identify(it) }
        val tasks = ids + MazdaLabCatalog.candidates.map { LabTask.Query(it.key) }
        return copy(mode = LabMode.DISCOVERING, message = null, pending = tasks, total = tasks.size, done = 0,
            identification = if (ids.isEmpty()) identification else null)
    }

    /** Solo candidatos que ya respondieron positivamente. */
    fun startLive(keys: Set<String>, block: String?): LabState {
        if (block != null) return copy(message = block)
        val ok = keys.filter { candidates[it]?.result?.status?.responded == true }.toSet()
        if (ok.isEmpty()) return copy(message = "Elija candidatos que hayan respondido positivamente")
        return copy(mode = LabMode.LIVE, message = null, live = ok, liveCursor = 0, pending = emptyList())
    }

    fun stop(reason: String? = null): LabState = copy(mode = LabMode.IDLE, pending = emptyList(), message = reason)

    /** Suspension inmediata (movimiento, comunicacion, temperatura). Sin efecto si no esta corriendo. */
    fun suspend(reason: String): LabState = if (!active) this else stop("Suspendido: $reason")

    /** Antes de cada tarea: [block] de LabSafety.blockReason; si hay motivo, se suspende. */
    fun gate(block: String?): LabState = if (block == null) this else suspend(block)

    fun take(now: Long): Pair<LabState, LabTask?> {
        if (!active) return this to null
        val gap = if (mode == LabMode.LIVE && pending.isEmpty()) LIVE_GAP_MS else STEP_GAP_MS
        if (now - lastTaskAt < gap) return this to null
        var s = this
        while (s.pending.isNotEmpty()) {
            val head = s.pending.first()
            val skip = (head as? LabTask.Query)?.let { s.skipReason(MazdaLabCatalog.byKey.getValue(it.key)) }
            if (skip == null) return s.copy(pending = s.pending.drop(1), lastTaskAt = now) to head
            head as LabTask.Query
            s = s.copy(pending = s.pending.drop(1), done = s.done + 1,
                candidates = s.candidates + (head.key to CandidateState(LabResult(ValidationStatus.NOT_TESTED, "No consultado: $skip"), now, "")))
        }
        if (s.mode == LabMode.LIVE && s.live.isNotEmpty()) {
            val keys = s.live.sorted()
            return s.copy(liveCursor = s.liveCursor + 1, lastTaskAt = now) to LabTask.Query(keys[s.liveCursor % keys.size])
        }
        val summary = if (s.mode == LabMode.DISCOVERING) "Validación terminada: ${s.positives} con respuesta positiva. Ninguno está validado."
        else "Identificación terminada"
        return s.stop(summary) to null
    }

    fun skipReason(c: LabCandidate): String? {
        val id = identification ?: return "sin identificación de la ECU"
        if (!id.is11BitCan) return "solo se usan cabeceras físicas en CAN de 11 bits"
        if (!id.verified(c.ecu)) return "${c.ecu.label} (${c.ecu.responseHeader}) no respondió en la identificación"
        c.requiresSupportedPid?.let { pid ->
            if (id.supportedPids?.contains(pid) != true) return "01%02X no aparece en los bitmaps de soporte".format(pid)
        }
        return null
    }

    fun onIdentify(step: IdStep, x: RawExchange, base: BaseSample, ctx: IdContext): LabState {
        val prev = identification ?: Identification()
        val lines = (x.response as? ElmResponse.Ok)?.lines
        var id = prev.copy(is11BitCan = ctx.is11BitCan, is29BitCan = ctx.is29BitCan, supportedPids = ctx.supportedPids, atfHeader = ctx.atfHeader)
        val decoded: String = if (lines == null) (x.response as ElmResponse.Error).error.name else when (step) {
            IdStep.ATI -> lines.joinToString(" ").also { id = id.copy(adapter = it) }
            IdStep.ATDP -> lines.joinToString(" ").also { id = id.copy(protocol = it) }
            IdStep.ATDPN -> lines.joinToString(" ").also { id = id.copy(protocolNumber = it.removePrefix("A")) }
            IdStep.ADDRESSING -> {
                val r = IdDecoder.responders(lines, ctx.is29BitCan)
                id = id.copy(responders = r)
                (if (r.isEmpty()) "Ningún ID respondió 41 00" else "Responden ${r.joinToString()}") +
                    " · CAN ${if (ctx.is29BitCan) "29" else if (ctx.is11BitCan) "11" else "?"} bits"
            }
            IdStep.CALID -> IdDecoder.mode09(lines, 0x04, ctx.is29BitCan) { IdDecoder.ascii(it, 16) }.also { id = id.copy(calibration = it) }.render()
            IdStep.CVN -> IdDecoder.mode09(lines, 0x06, ctx.is29BitCan) { IdDecoder.cvn(it) }.also { id = id.copy(cvn = it) }.render()
            IdStep.ECU_NAME -> IdDecoder.mode09(lines, 0x0A, ctx.is29BitCan) { IdDecoder.ascii(it, 20) }.also { id = id.copy(ecuName = it) }.render()
        }
        val entry = IdEntry(step, x.at, x.raw, decoded, lines != null)
        id = id.copy(entries = id.entries.filter { it.step != step } + entry)
        val row = EvidenceRow(x.at, "ID_${step.name}", x.command, if (step.withHeaders) "7DF" else null, null, x.raw, null, null, decoded, emptyMap(), base)
        return copy(identification = id, done = done + 1, evidence = (evidence + row).takeLast(MAX_EVIDENCE))
    }

    /** [attempts]: una o dos (un reintento como maximo) respuestas a la misma consulta. */
    fun onQuery(key: String, attempts: List<Pair<RawExchange, LabResult>>, base: BaseSample): LabState {
        val c = MazdaLabCatalog.byKey.getValue(key)
        val rows = attempts.mapIndexed { i, (x, r) ->
            EvidenceRow(x.at, key, c.command, c.ecu.requestHeader, r.responseHeader, x.raw, r.payload?.hex(), r.status, r.detail,
                if (r.status == ValidationStatus.CANDIDATE_DECODED) r.values else emptyMap(), base, i + 1)
        }
        val (x, r) = attempts.last()
        val prev = candidates[key]
        val receptions = (prev?.receptions.orEmpty() + if (r.status.responded) listOf(x.at) else emptyList()).takeLast(10)
        val decoded = if (r.status != ValidationStatus.CANDIDATE_DECODED) emptyMap()
        else r.values.mapNotNull { (id, v) -> v?.let { "$key.$id" to it } }.toMap()
        val point = if (mode == LabMode.LIVE) listOf(LabPoint(x.at, base, decoded)) else emptyList()
        return copy(
            candidates = candidates + (key to CandidateState(r, x.at, x.raw, receptions)),
            evidence = (evidence + rows).takeLast(MAX_EVIDENCE),
            points = (points + point).takeLast(MAX_POINTS),
            done = if (mode == LabMode.LIVE) done else done + 1,
        )
    }

    /** Solo estacionado. El multimetro exige numero y la observacion, texto. */
    fun addMarker(type: MarkerType, value: Double?, text: String?, base: BaseSample, now: Long): LabState {
        LabSafety.parkedReason(base.speedKmh)?.let { return copy(message = "Marcador no guardado: $it") }
        if (type == MarkerType.MULTIMETER && value == null) return copy(message = "Escriba el valor medido")
        if (type == MarkerType.MECHANIC_NOTE && text.isNullOrBlank()) return copy(message = "Escriba la observación")
        val recent = candidates.filterValues { now - it.at <= 10_000 && it.result.status == ValidationStatus.CANDIDATE_DECODED }
            .flatMap { (key, s) -> s.result.values.mapNotNull { (id, v) -> v?.let { "$key.$id" to it } } }.toMap()
        return copy(message = null, markers = markers + LabMarker(now, type, value, text?.trim()?.ifEmpty { null }, base, recent))
    }

    /** Marca manual con nota (multimetro, FORScan...). Solo sobre un candidato que respondio. */
    fun markValidated(key: String, note: String, now: Long): LabState {
        if (note.isBlank()) return copy(message = "La validación manual necesita una nota (con qué se contrastó)")
        if (candidates[key]?.result?.status?.responded != true) return copy(message = "Solo se puede validar un candidato que respondió")
        return copy(message = null, validations = validations + (key to ManualValidation(note.trim(), now)))
    }

    fun clearValidation(key: String): LabState = copy(validations = validations - key)

    companion object {
        /** Entre pasos de identificacion o descubrimiento. */
        const val STEP_GAP_MS = 1_000L
        /** En vivo: un candidato cada 2 s como maximo. */
        const val LIVE_GAP_MS = 2_000L
        const val MAX_EVIDENCE = 5_000
        const val MAX_POINTS = 900
    }
}

private fun Map<String, String>.render() = if (isEmpty()) "Sin respuesta decodificable" else entries.joinToString(" · ") { "${it.key}: ${it.value}" }

object IdDecoder {

    /** IDs CAN que contestaron 41 00. */
    fun responders(lines: List<String>, is29Bit: Boolean): List<String> {
        val frames = IsoTp.frames(lines, is29Bit) ?: return emptyList()
        return IsoTp.reassemble(frames).messages.filter { it.data.take(2) == listOf(0x41, 0x00) }.map { it.header }.distinct().sorted()
    }

    /** Respuesta de modo 09 por emisor: 49 PID, en CAN un byte con el numero de elementos y luego los datos. */
    fun mode09(lines: List<String>, pid: Int, is29Bit: Boolean, render: (List<Int>) -> String): Map<String, String> {
        val frames = IsoTp.frames(lines, is29Bit) ?: return emptyMap()
        return IsoTp.reassemble(frames).messages.filter { it.data.size > 3 && it.data[0] == 0x49 && it.data[1] == pid }
            .associate { it.header to render(it.data.drop(3)) }
    }

    fun ascii(bytes: List<Int>, chunk: Int): String =
        bytes.chunked(chunk).map { c -> c.filter { it in 0x20..0x7E }.map { it.toChar() }.joinToString("").trim() }.filter { it.isNotEmpty() }.joinToString(", ")

    fun cvn(bytes: List<Int>): String = bytes.chunked(4).filter { it.size == 4 }.joinToString(", ") { g -> g.joinToString("") { "%02X".format(it) } }
}
