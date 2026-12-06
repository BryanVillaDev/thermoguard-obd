package com.thermoguard.obd.core.obd.lab

import com.thermoguard.obd.core.obd.ElmResponse
import com.thermoguard.obd.core.obd.RawExchange

enum class LabMode(val label: String) {
    IDLE("En espera"),
    IDENTIFYING("Identificando la ECU"),
    DISCOVERING("Validando candidatos"),
    LIVE("Monitoreo en vivo"),
    GUIDED("Prueba guiada A/C y ventilador"),
}

/**
 * Pasos de identificacion. Los de [withHeaders] van por la consulta experimental (ATH1 y restauracion);
 * [requestHeader] fija una cabecera fisica (solo CAN de 11 bits).
 */
enum class IdStep(val label: String, val command: String, val withHeaders: Boolean, val requestHeader: String? = null) {
    ATI("Adaptador (ATI)", "ATI", false),
    ATDP("Protocolo (ATDP)", "ATDP", false),
    ATDPN("Protocolo, número (ATDPN)", "ATDPN", false),
    ADDRESSING("Direccionamiento CAN (ATH1 + 0100)", "0100", true),
    CALID("Calibración (0904)", "0904", true),
    CVN("CVN (0906)", "0906", true),
    ECU_NAME("Nombre de la ECU (090A)", "090A", true),
    /**
     * Comprobacion de direccionamiento: 221E1C (ya en la lista cerrada) con cabecera 7E0. Si contesta 7E9 (el TCM),
     * el adaptador no respeta ATSH y todo sale en funcional 7DF: un NO DATA puede ser un rechazo silencioso.
     */
    PHYSICAL_HEADER("Cabecera física (221E1C con 7E0)", "221E1C", true, "7E0"),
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
    /** Hora de adquisicion de cada lectura (coolant_temp_c, rpm...), para la evidencia. */
    val at: Map<String, Long> = emptyMap(),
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
    /** false = 221E1C con 7E0 lo contesto 7E9; true = no contesto el TCM; null = sin comprobar o no concluyente. */
    val physicalAddressingHonored: Boolean? = null,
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
    AC_ON("A/C encendido (observado)"),
    AC_OFF("A/C apagado (observado)"),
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
    /** Pruebas guiadas de la sesion del laboratorio; la ultima esta en curso si [mode] es GUIDED. */
    val guidedTests: List<GuidedTest> = emptyList(),
    /** Eventos que ocurrieron juntos (detector de correlacion del servicio), para el JSON. */
    val correlations: List<com.thermoguard.obd.core.correlation.CorrelationGroup> = emptyList(),
) {
    val active get() = mode != LabMode.IDLE
    val guided: GuidedTest? get() = guidedTests.lastOrNull()?.takeIf { mode == LabMode.GUIDED }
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

    /** Solo candidatos que ya respondieron positivamente (y que no sean solo de descubrimiento, como 221104). */
    fun startLive(keys: Set<String>, block: String?): LabState {
        if (block != null) return copy(message = block)
        val ok = keys.filter { candidates[it]?.result?.status?.responded == true && MazdaLabCatalog.byKey[it]?.pollable == true }.toSet()
        if (ok.isEmpty()) return copy(message = "Elija candidatos que hayan respondido positivamente")
        return copy(mode = LabMode.LIVE, message = null, live = ok, liveCursor = 0, pending = emptyList())
    }

    fun stop(reason: String? = null, now: Long = System.currentTimeMillis()): LabState = copy(
        mode = LabMode.IDLE, pending = emptyList(), message = reason,
        guidedTests = if (mode == LabMode.GUIDED) guidedTests.dropLast(1) + guidedTests.last().finish(reason ?: "Terminada", now) else guidedTests,
    )

    /** Suspension inmediata (movimiento, comunicacion, temperatura). Sin efecto si no esta corriendo. */
    fun suspend(reason: String, now: Long = System.currentTimeMillis()): LabState = if (!active) this else stop("Suspendido: $reason", now)

    /** Antes de cada tarea: [block] de LabSafety.blockReason; si hay motivo, se suspende. */
    fun gate(block: String?, now: Long = System.currentTimeMillis()): LabState = if (block == null) this else suspend(block, now)

    /**
     * Prueba guiada "Validacion A/C y ventilador". [block]: LabSafety.blockReason (detenido, ECU, temperatura).
     * Ademas exige motor en marcha y las dos casillas que la app no puede leer. Solo consulta candidatos que ya
     * respondieron (en el laboratorio o, [dashboardPositives], en el sondeo del tablero de esta conexion).
     */
    fun startGuided(block: String?, parkConfirmed: Boolean, brakeConfirmed: Boolean, base: BaseSample, now: Long,
                    dashboardPositives: Set<String> = emptySet()): LabState {
        GuidedTests.blockReason(block, base.rpm, parkConfirmed, brakeConfirmed)?.let { return copy(message = it) }
        val keys = GuidedTests.SIGNAL_KEYS.filter { k ->
            MazdaLabCatalog.byKey.getValue(k).pollable && (candidates[k]?.result?.status?.responded == true || k in dashboardPositives)
        }
        if (keys.isEmpty()) return copy(message = "Ningún candidato de la prueba respondió todavía: valide candidatos primero")
        val test = GuidedTest(now, GuidedPreconditions(parkConfirmed, brakeConfirmed, base.speedKmh, base.rpm), keys)
        return copy(mode = LabMode.GUIDED, message = null, pending = emptyList(), total = 0, done = 0, guidedTests = guidedTests + test, lastTaskAt = 0)
    }

    /** El usuario marca la fase (el climatizador lo maneja el, con sus manos). Cierra la anterior. */
    fun guidedPhase(phase: AcPhase, now: Long): LabState =
        guided?.let { copy(guidedTests = guidedTests.dropLast(1) + it.startPhase(phase, now)) } ?: this

    fun guidedClosePhase(now: Long): LabState =
        guided?.let { copy(guidedTests = guidedTests.dropLast(1) + it.closePhase(now)) } ?: this

    fun take(now: Long): Pair<LabState, LabTask?> {
        if (!active) return this to null
        val gap = when {
            mode == LabMode.GUIDED -> GuidedTests.QUERY_GAP_MS
            mode == LabMode.LIVE && pending.isEmpty() -> LIVE_GAP_MS
            else -> STEP_GAP_MS
        }
        if (now - lastTaskAt < gap) return this to null
        if (mode == LabMode.GUIDED) {
            val g = guided ?: return stop("Sin prueba guiada", now) to null
            val key = g.keys[g.cursor % g.keys.size]
            return copy(lastTaskAt = now, guidedTests = guidedTests.dropLast(1) + g.copy(cursor = g.cursor + 1)) to LabTask.Query(key)
        }
        var s = this
        while (s.pending.isNotEmpty()) {
            val head = s.pending.first()
            val skip = when (head) {
                is LabTask.Query -> s.skipReason(MazdaLabCatalog.byKey.getValue(head.key))
                is LabTask.Identify -> s.identifySkipReason(head.step)
            }
            if (skip == null) return s.copy(pending = s.pending.drop(1), lastTaskAt = now) to head
            s = when (head) {
                is LabTask.Query -> s.copy(pending = s.pending.drop(1), done = s.done + 1,
                    candidates = s.candidates + (head.key to CandidateState(LabResult(ValidationStatus.NOT_TESTED, "No consultado: $skip"), now, "")))
                is LabTask.Identify -> s.onIdentifySkipped(head.step, skip, now)
            }
        }
        if (s.mode == LabMode.LIVE && s.live.isNotEmpty()) {
            val keys = s.live.sorted()
            return s.copy(liveCursor = s.liveCursor + 1, lastTaskAt = now) to LabTask.Query(keys[s.liveCursor % keys.size])
        }
        val summary = if (s.mode == LabMode.DISCOVERING) "Validación terminada: ${s.positives} con respuesta positiva. Ninguno está validado."
        else "Identificación terminada"
        return s.stop(summary) to null
    }

    /** La comprobacion de cabecera fisica solo tiene sentido en CAN de 11 bits y con el TCM ya visto responder. */
    fun identifySkipReason(step: IdStep): String? {
        if (step != IdStep.PHYSICAL_HEADER) return null
        val id = identification ?: return "sin identificación de la ECU"
        if (!id.is11BitCan) return "solo en CAN de 11 bits"
        if (!id.verified(LabEcu.TCM)) return "el TCM (7E9) no respondió: no hay con qué comparar"
        return null
    }

    private fun onIdentifySkipped(step: IdStep, reason: String, now: Long): LabState {
        val id = identification ?: Identification()
        val entry = IdEntry(step, now, "", "No aplica: $reason", false)
        return copy(pending = pending.drop(1), done = done + 1, identification = id.copy(entries = id.entries.filter { it.step != step } + entry))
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
        val decoded: String = if (step == IdStep.PHYSICAL_HEADER) {
            IdDecoder.physicalHeader(x.response, ctx).also { (honored, _) -> id = id.copy(physicalAddressingHonored = honored) }.second
        } else if (lines == null) (x.response as ElmResponse.Error).error.name else when (step) {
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
            IdStep.PHYSICAL_HEADER -> error("se decodifica arriba")
        }
        val entry = IdEntry(step, x.at, x.raw, decoded, lines != null)
        id = id.copy(entries = id.entries.filter { it.step != step } + entry)
        val row = EvidenceRow(x.at, "ID_${step.name}", x.command, if (step.withHeaders) step.requestHeader ?: "7DF" else null, null, x.raw, null, null, decoded, emptyMap(), base)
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
        val point = if (mode == LabMode.LIVE || mode == LabMode.GUIDED) listOf(LabPoint(x.at, base, decoded)) else emptyList()
        val g = guided
        val tests = if (g == null) guidedTests else guidedTests.dropLast(1) + g.copy(samples = (g.samples + attempts.map { (ex, res) ->
            GuidedSample(ex.at, g.current?.phase, key, c.command, ex.raw, res.payload?.hex(), res.status,
                if (res.status == ValidationStatus.CANDIDATE_DECODED) res.values else emptyMap(), base)
        }).takeLast(GuidedTests.MAX_SAMPLES))
        return copy(
            candidates = candidates + (key to CandidateState(r, x.at, x.raw, receptions)),
            evidence = (evidence + rows).takeLast(MAX_EVIDENCE),
            points = (points + point).takeLast(MAX_POINTS),
            done = if (mode == LabMode.LIVE || mode == LabMode.GUIDED) done else done + 1,
            guidedTests = tests,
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

    /**
     * 221E1C enviado con cabecera 7E0: si contesta 7E9 (TCM) el adaptador no respeta ATSH. Sin respuesta del TCM
     * solo se concluye que la respeta si el TCM ya contesto 1E1C en otra consulta (ATF en 7E1).
     */
    fun physicalHeader(response: ElmResponse, ctx: IdContext): Pair<Boolean?, String> {
        val lines = (response as? ElmResponse.Ok)?.lines
        if (lines == null) {
            val err = (response as ElmResponse.Error).error
            if (err != com.thermoguard.obd.core.obd.ElmError.NO_DATA) return null to "${err.name}: no concluyente"
            return if (ctx.atfHeader == LabEcu.TCM.requestHeader) true to "NO DATA y el TCM sí contesta 1E1C con 7E1: la cabecera física se respeta"
            else null to "NO DATA: no concluyente (no se sabe si el TCM contesta 1E1C)"
        }
        val messages = IsoTp.frames(lines, ctx.is29BitCan)?.let { IsoTp.reassemble(it).messages }.orEmpty()
        val from = messages.map { it.header }.distinct()
        return when {
            LabEcu.TCM.responseHeader in from -> false to "Contestó ${from.joinToString()} a una consulta con cabecera 7E0: el adaptador no respeta la cabecera física"
            from.isNotEmpty() -> true to "Contestó solo ${from.joinToString()}: la cabecera física se respeta"
            else -> null to "Respuesta sin tramas reconocibles: no concluyente"
        }
    }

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
